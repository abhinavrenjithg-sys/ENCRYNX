package com.encrynx.app.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import com.encrynx.app.data.Models.ChatGroup;
import com.encrynx.app.data.Models.LedgerReport;
import static com.encrynx.app.data.Models.BROADCAST_ID;
import static com.encrynx.app.data.Models.GROUP_PREFIX;
import static com.encrynx.app.data.Models.TRANSPORT_DIRECT;
import com.encrynx.app.data.Models.MessageRecord;
import com.encrynx.app.data.Models.PeerDevice;
import com.encrynx.app.data.Models.SecurityEvent;
import com.encrynx.app.data.Models.State;
import com.encrynx.app.security.Codec;
import com.encrynx.app.security.LedgerHasher;
import com.encrynx.app.security.LocalVault;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Data-access layer. Every write that touches several tables (message + status + ledger,
 * security log + ledger) runs in one transaction so related records stay consistent (Section 7.4).
 * Methods are synchronized; SQLiteOpenHelper shares one connection.
 */
public final class EncrynxRepository {

    private static final String TAG = "EncrynxRepo";
    private static final String UNDECRYPTABLE = null;

    private final EncrynxDatabase helper;
    private final LocalVault vault;
    private final String localDeviceId;

    public EncrynxRepository(EncrynxDatabase helper, LocalVault vault, String localDeviceId) {
        this.helper = helper;
        this.vault = vault;
        this.localDeviceId = localDeviceId;
    }

    public String localDeviceId() {
        return localDeviceId;
    }

    // ------------------------------------------------------------------ Device

    public synchronized void upsertDevice(String deviceId, String name, byte[] publicKey) {
        SQLiteDatabase db = helper.getWritableDatabase();
        String now = Codec.nowIso();
        ContentValues cv = new ContentValues();
        cv.put("device_id", deviceId);
        cv.put("device_name", name);
        cv.put("public_key", publicKey);
        cv.put("created_at", now);
        cv.put("last_seen", now);
        long row = db.insertWithOnConflict("Device", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
        if (row == -1) {
            ContentValues upd = new ContentValues();
            upd.put("device_name", name);
            upd.put("last_seen", now);
            db.update("Device", upd, "device_id = ?", new String[]{deviceId});
        }
    }

    public synchronized PeerDevice getDevice(String deviceId) {
        try (Cursor c = helper.getReadableDatabase().rawQuery(
                "SELECT device_id, device_name, public_key, created_at, last_seen FROM Device WHERE device_id = ?",
                new String[]{deviceId})) {
            return c.moveToFirst() ? readDevice(c) : null;
        }
    }

    /** Known peers (every device except this one), most recently seen first. */
    public synchronized List<PeerDevice> listPeers() {
        List<PeerDevice> out = new ArrayList<>();
        try (Cursor c = helper.getReadableDatabase().rawQuery(
                "SELECT device_id, device_name, public_key, created_at, last_seen FROM Device"
                        + " WHERE device_id != ? AND device_id != ? AND device_id NOT LIKE ? AND device_id NOT LIKE ?"
                        + " ORDER BY last_seen DESC",
                new String[]{localDeviceId, BROADCAST_ID, GROUP_PREFIX + "%", Models.ROOM_PREFIX + "%"})) {
            while (c.moveToNext()) {
                out.add(readDevice(c));
            }
        }
        return out;
    }

    private static PeerDevice readDevice(Cursor c) {
        return new PeerDevice(c.getString(0), c.getString(1), c.getBlob(2), c.getString(3), c.getString(4));
    }

    // ------------------------------------------------------------------ Messages

    /** Saves an outgoing message (encrypted at rest) with status PENDING, before it is transmitted. */
    public synchronized boolean storeOutgoing(String messageId, String receiverId, String text, String createdAt) {
        return storeOutgoing(messageId, receiverId, text, createdAt, TRANSPORT_DIRECT);
    }

    public synchronized boolean storeOutgoing(String messageId, String receiverId, String text, String createdAt,
                                              String transport) {
        return storeOutgoing(messageId, receiverId, text, createdAt, transport, null, 0);
    }

    /** Outgoing photo or voice note: text is the label, the file itself is saved in MediaVault. */
    public synchronized boolean storeOutgoing(String messageId, String receiverId, String text, String createdAt,
                                              String transport, String mediaKind, long mediaDurationMs) {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            insertMessage(db, messageId, localDeviceId, receiverId, text, createdAt, 0, transport, null,
                    mediaKind, mediaDurationMs);
            insertStatus(db, messageId, State.PENDING);
            db.setTransactionSuccessful();
            return true;
        } catch (Exception e) {
            Log.e(TAG, "storeOutgoing failed", e);
            return false;
        } finally {
            db.endTransaction();
        }
    }

    /** Records that the message was written to the link with the given session sequence number. */
    public synchronized void markSent(String messageId, long seq, byte[] wireCiphertextDigest) {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues cv = new ContentValues();
            cv.put("sequence_no", seq);
            db.update("Message", cv, "message_id = ?", new String[]{messageId});
            setStatus(db, messageId, State.SENT, null);
            appendLedger(db, "MESSAGE_SENT",
                    Codec.sha256Framed(Codec.utf8(messageId), wireCiphertextDigest));
            db.setTransactionSuccessful();
        } catch (Exception e) {
            Log.e(TAG, "markSent failed", e);
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void markFailed(String messageId) {
        ContentValues cv = new ContentValues();
        cv.put("delivery_state", State.FAILED);
        cv.put("updated_at", Codec.nowIso());
        helper.getWritableDatabase().update("MessageStatus", cv,
                "message_id = ? AND delivery_state = ?", new String[]{messageId, State.PENDING});
    }

    public synchronized boolean messageExists(String messageId) {
        try (Cursor c = helper.getReadableDatabase().rawQuery(
                "SELECT 1 FROM Message WHERE message_id = ?", new String[]{messageId})) {
            return c.moveToFirst();
        }
    }

    /** Stores a message that has already passed authentication and freshness checks. */
    public synchronized boolean storeIncoming(String messageId, String senderId, String text, String createdAt,
                                              long seq, byte[] wireCiphertextDigest) {
        return storeIncoming(messageId, senderId, localDeviceId, text, createdAt, seq, wireCiphertextDigest,
                TRANSPORT_DIRECT, null);
    }

    /** General form: receiverId is this phone for DMs, or {@link Models#BROADCAST_ID} for the mesh public room. */
    public synchronized boolean storeIncoming(String messageId, String senderId, String receiverId, String text,
                                              String createdAt, long seq, byte[] wireCiphertextDigest,
                                              String transport, Integer hopCount) {
        return storeIncoming(messageId, senderId, receiverId, text, createdAt, seq, wireCiphertextDigest,
                transport, hopCount, null, 0);
    }

    /** Incoming message, optionally a photo or voice note (already saved in MediaVault). */
    public synchronized boolean storeIncoming(String messageId, String senderId, String receiverId, String text,
                                              String createdAt, long seq, byte[] wireCiphertextDigest,
                                              String transport, Integer hopCount, String mediaKind,
                                              long mediaDurationMs) {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            insertMessage(db, messageId, senderId, receiverId, text, createdAt, seq, transport, hopCount,
                    mediaKind, mediaDurationMs);
            insertStatus(db, messageId, State.RECEIVED);
            appendLedger(db, "MESSAGE_RECEIVED",
                    Codec.sha256Framed(Codec.utf8(messageId), wireCiphertextDigest));
            db.setTransactionSuccessful();
            return true;
        } catch (Exception e) {
            Log.e(TAG, "storeIncoming failed", e);
            return false;
        } finally {
            db.endTransaction();
        }
    }

    /**
     * Applies an authenticated acknowledgement from the peer. Only messages this device sent to that
     * peer are affected, and states only move forward (SENT -> DELIVERED -> READ).
     *
     * @return true if the status changed
     */
    public synchronized boolean applyAck(String messageId, String fromPeerId, String newState) {
        if (!State.DELIVERED.equals(newState) && !State.READ.equals(newState)) {
            return false;
        }
        SQLiteDatabase db = helper.getWritableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT s.delivery_state FROM Message m JOIN MessageStatus s ON s.message_id = m.message_id"
                        + " WHERE m.message_id = ? AND m.sender_device_id = ? AND m.receiver_device_id = ?",
                new String[]{messageId, localDeviceId, fromPeerId})) {
            if (!c.moveToFirst()) {
                return false;
            }
            String current = c.getString(0);
            if (State.FAILED.equals(current) || State.rank(newState) <= State.rank(current)) {
                return false;
            }
        }
        setStatus(db, messageId, newState, State.READ.equals(newState) ? Codec.nowIso() : null);
        return true;
    }

    /** Marks every unread incoming message from the peer as READ and returns their IDs. */
    public synchronized List<String> markIncomingRead(String peerId) {
        SQLiteDatabase db = helper.getWritableDatabase();
        List<String> ids = new ArrayList<>();
        boolean room = BROADCAST_ID.equals(peerId) || Models.isGroupId(peerId) || Models.isRoomId(peerId);
        String sql = "SELECT m.message_id FROM Message m JOIN MessageStatus s ON s.message_id = m.message_id"
                + (room
                ? " WHERE m.sender_device_id != ? AND m.receiver_device_id = ? AND s.delivery_state = ?"
                : " WHERE m.sender_device_id = ? AND m.receiver_device_id = ? AND s.delivery_state = ?");
        String[] args = room
                ? new String[]{localDeviceId, peerId, State.RECEIVED}
                : new String[]{peerId, localDeviceId, State.RECEIVED};
        try (Cursor c = db.rawQuery(sql, args)) {
            while (c.moveToNext()) {
                ids.add(c.getString(0));
            }
        }
        String now = Codec.nowIso();
        for (String id : ids) {
            setStatus(db, id, State.READ, now);
        }
        return ids;
    }

    public synchronized List<MessageRecord> getConversation(String peerId) {
        List<MessageRecord> out = new ArrayList<>();
        boolean room = BROADCAST_ID.equals(peerId) || Models.isGroupId(peerId) || Models.isRoomId(peerId);
        String sql = MESSAGE_SELECT + (room
                ? " WHERE m.receiver_device_id = ?"
                : " WHERE (m.sender_device_id = ? AND m.receiver_device_id = ?)"
                + " OR (m.sender_device_id = ? AND m.receiver_device_id = ?)") + " ORDER BY m.rowid ASC";
        String[] args = room ? new String[]{peerId} : new String[]{localDeviceId, peerId, peerId, localDeviceId};
        try (Cursor c = helper.getReadableDatabase().rawQuery(sql, args)) {
            while (c.moveToNext()) {
                out.add(readMessage(c));
            }
        }
        return out;
    }

    /**
     * Deletes messages from this phone only (the other device keeps its copy). The deletion
     * itself is recorded in the security ledger, without any message content.
     *
     * @return the ids that were deleted, so the caller can remove their photo or voice files
     */
    public synchronized List<String> deleteMessages(List<String> messageIds, String reason) {
        List<String> deleted = new ArrayList<>();
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            for (String id : messageIds) {
                db.delete("MessageStatus", "message_id = ?", new String[]{id});
                if (db.delete("Message", "message_id = ?", new String[]{id}) > 0) {
                    deleted.add(id);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        if (!deleted.isEmpty()) {
            logSecurityEvent(null, "MESSAGES_DELETED", "OK", reason + " count=" + deleted.size());
        }
        return deleted;
    }

    /** Deletes a whole conversation (direct chat, room or group) from this phone. */
    public synchronized List<String> deleteConversation(String peerId) {
        List<String> ids = new ArrayList<>();
        for (MessageRecord m : getConversation(peerId)) {
            ids.add(m.messageId);
        }
        return deleteMessages(ids, "conversation");
    }

    public synchronized MessageRecord getMessage(String messageId) {
        try (Cursor c = helper.getReadableDatabase().rawQuery(MESSAGE_SELECT + " WHERE m.message_id = ?",
                new String[]{messageId})) {
            return c.moveToFirst() ? readMessage(c) : null;
        }
    }

    private static final String MESSAGE_SELECT =
            "SELECT m.message_id, m.sender_device_id, m.receiver_device_id, m.ciphertext, m.nonce,"
                    + " m.created_at, m.sequence_no, s.delivery_state, s.read_at, s.updated_at,"
                    + " m.transport, m.hop_count, m.media_kind, m.media_duration_ms"
                    + " FROM Message m LEFT JOIN MessageStatus s ON s.message_id = m.message_id";

    private MessageRecord readMessage(Cursor c) {
        String id = c.getString(0);
        String text = UNDECRYPTABLE;
        try {
            text = Codec.fromUtf8(vault.open(c.getBlob(3), c.getBlob(4), Codec.utf8(id)));
        } catch (Exception e) {
            Log.w(TAG, "Could not decrypt stored message " + id, e);
        }
        String sender = c.getString(1);
        return new MessageRecord(id, sender, c.getString(2), text, c.getString(5), c.getLong(6),
                c.getString(7), c.getString(8), c.getString(9), localDeviceId.equals(sender),
                c.getString(10), c.isNull(11) ? 0 : c.getInt(11),
                c.isNull(12) ? null : c.getString(12), c.isNull(13) ? 0 : c.getLong(13));
    }

    private void insertMessage(SQLiteDatabase db, String messageId, String senderId, String receiverId,
                               String text, String createdAt, long seq, String transport, Integer hopCount,
                               String mediaKind, long mediaDurationMs)
            throws Exception {
        LocalVault.Sealed sealed = vault.seal(Codec.utf8(text), Codec.utf8(messageId));
        ContentValues cv = new ContentValues();
        cv.put("message_id", messageId);
        cv.put("sender_device_id", senderId);
        cv.put("receiver_device_id", receiverId);
        cv.put("ciphertext", sealed.ciphertext);
        cv.put("nonce", sealed.nonce);
        cv.put("created_at", createdAt);
        cv.put("sequence_no", seq);
        cv.put("transport", transport);
        if (hopCount != null) {
            cv.put("hop_count", hopCount);
        }
        if (mediaKind != null) {
            cv.put("media_kind", mediaKind);
            cv.put("media_duration_ms", mediaDurationMs);
        }
        db.insertOrThrow("Message", null, cv);
    }

    private static void insertStatus(SQLiteDatabase db, String messageId, String state) {
        ContentValues cv = new ContentValues();
        cv.put("status_id", UUID.randomUUID().toString());
        cv.put("message_id", messageId);
        cv.put("delivery_state", state);
        cv.put("updated_at", Codec.nowIso());
        db.insertOrThrow("MessageStatus", null, cv);
    }

    private static void setStatus(SQLiteDatabase db, String messageId, String state, String readAt) {
        ContentValues cv = new ContentValues();
        cv.put("delivery_state", state);
        cv.put("updated_at", Codec.nowIso());
        if (readAt != null) {
            cv.put("read_at", readAt);
        }
        db.update("MessageStatus", cv, "message_id = ?", new String[]{messageId});
    }

    // ------------------------------------------------------------------ Groups

    /**
     * Saves a group (created here, or learnt from the first verified message of a group this phone
     * belongs to). An existing group is never overwritten, so a later message cannot rename it or
     * change its members.
     *
     * @return true if the group exists after the call
     */
    public synchronized boolean saveGroup(ChatGroup g) {
        if (!Models.isGroupId(g.groupId) || g.members.isEmpty()) {
            return false;
        }
        if (getGroup(g.groupId) != null) {
            return true;
        }
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            String now = Codec.nowIso();
            ContentValues dev = new ContentValues();
            dev.put("device_id", g.groupId);
            dev.put("device_name", g.name);
            dev.put("created_at", now);
            dev.put("last_seen", now);
            db.insertWithOnConflict("Device", null, dev, SQLiteDatabase.CONFLICT_IGNORE);
            ContentValues cv = new ContentValues();
            cv.put("group_id", g.groupId);
            cv.put("group_name", g.name);
            cv.put("members", android.text.TextUtils.join(",", g.members));
            cv.put("created_by", g.createdBy);
            cv.put("created_at", now);
            db.insertOrThrow("ChatGroup", null, cv);
            db.setTransactionSuccessful();
            return true;
        } catch (Exception e) {
            Log.e(TAG, "saveGroup failed", e);
            return false;
        } finally {
            db.endTransaction();
        }
    }

    public synchronized ChatGroup getGroup(String groupId) {
        try (Cursor c = helper.getReadableDatabase().rawQuery(
                "SELECT group_id, group_name, members, created_by FROM ChatGroup WHERE group_id = ?",
                new String[]{groupId})) {
            return c.moveToFirst() ? readGroup(c) : null;
        }
    }

    public synchronized List<ChatGroup> listGroups() {
        List<ChatGroup> out = new ArrayList<>();
        try (Cursor c = helper.getReadableDatabase().rawQuery(
                "SELECT group_id, group_name, members, created_by FROM ChatGroup ORDER BY rowid DESC", null)) {
            while (c.moveToNext()) {
                out.add(readGroup(c));
            }
        }
        return out;
    }

    private static ChatGroup readGroup(Cursor c) {
        return new ChatGroup(c.getString(0), c.getString(1), Arrays.asList(c.getString(2).split(",")), c.getString(3));
    }

    // ------------------------------------------------------------------ Security log

    /** Records a security event (never secrets) and links it into the ledger. */
    public synchronized void logSecurityEvent(String deviceId, String type, String result, String metadata) {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            String eventId = UUID.randomUUID().toString();
            String time = Codec.nowIso();
            ContentValues cv = new ContentValues();
            cv.put("event_id", eventId);
            if (deviceId != null && getDevice(deviceId) != null) {
                cv.put("device_id", deviceId);
            }
            cv.put("event_type", type);
            cv.put("event_time", time);
            cv.put("result", result);
            cv.put("event_metadata", metadata);
            db.insertOrThrow("SecurityLog", null, cv);
            appendLedger(db, "SECURITY_" + type, Codec.sha256Framed(
                    Codec.utf8(eventId), Codec.utf8(type), Codec.utf8(result), Codec.utf8(time),
                    metadata == null ? null : Codec.utf8(metadata)));
            db.setTransactionSuccessful();
        } catch (Exception e) {
            Log.e(TAG, "logSecurityEvent failed", e);
        } finally {
            db.endTransaction();
        }
    }

    public synchronized List<SecurityEvent> recentSecurityEvents(int limit) {
        List<SecurityEvent> out = new ArrayList<>();
        try (Cursor c = helper.getReadableDatabase().rawQuery(
                "SELECT event_id, device_id, event_type, event_time, result, event_metadata FROM SecurityLog"
                        + " ORDER BY rowid DESC LIMIT " + Math.max(1, limit), null)) {
            while (c.moveToNext()) {
                out.add(new SecurityEvent(c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                        c.getString(4), c.getString(5)));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ Ledger

    private static void appendLedger(SQLiteDatabase db, String eventType, byte[] subjectDigest) {
        String previousId = null;
        byte[] previousHash = null;
        try (Cursor c = db.rawQuery(
                "SELECT ledger_entry_id, event_hash FROM LedgerEntry ORDER BY rowid DESC LIMIT 1", null)) {
            if (c.moveToFirst()) {
                previousId = c.getString(0);
                previousHash = c.getBlob(1);
            }
        }
        String id = UUID.randomUUID().toString();
        String createdAt = Codec.nowIso();
        ContentValues cv = new ContentValues();
        cv.put("ledger_entry_id", id);
        cv.put("previous_entry_id", previousId);
        cv.put("event_type", eventType);
        cv.put("event_hash", LedgerHasher.entryHash(previousHash, id, eventType, createdAt, subjectDigest));
        cv.put("previous_hash", previousHash);
        cv.put("subject_digest", subjectDigest);
        cv.put("created_at", createdAt);
        db.insertOrThrow("LedgerEntry", null, cv);
    }

    /** Walks the chain from the first entry and recomputes every hash and link. */
    public synchronized LedgerReport verifyLedger() {
        int count = 0;
        String expectedPrevId = null;
        byte[] expectedPrevHash = null;
        try (Cursor c = helper.getReadableDatabase().rawQuery(
                "SELECT ledger_entry_id, previous_entry_id, event_type, event_hash, previous_hash,"
                        + " subject_digest, created_at FROM LedgerEntry ORDER BY rowid ASC", null)) {
            while (c.moveToNext()) {
                count++;
                String id = c.getString(0);
                String prevId = c.getString(1);
                byte[] hash = c.getBlob(3);
                byte[] prevHash = c.getBlob(4);
                boolean linkOk = (expectedPrevId == null ? prevId == null : expectedPrevId.equals(prevId))
                        && Arrays.equals(expectedPrevHash, prevHash);
                if (!linkOk) {
                    return new LedgerReport(false, count, "Broken link at entry #" + count + " (" + c.getString(2) + ")");
                }
                byte[] recomputed = LedgerHasher.entryHash(prevHash, id, c.getString(2), c.getString(6), c.getBlob(5));
                if (!Arrays.equals(recomputed, hash)) {
                    return new LedgerReport(false, count, "Hash mismatch at entry #" + count + " (" + c.getString(2) + ")");
                }
                expectedPrevId = id;
                expectedPrevHash = hash;
            }
        }
        return new LedgerReport(true, count, null);
    }
}
