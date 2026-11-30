package com.encrynx.app.data;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/**
 * SQLite schema from Section 7.3 of the progress report (Device, Message, MessageStatus,
 * SecurityLog, LedgerEntry).
 *
 * One adjustment, as Section 7 allows: LedgerEntry gains a {@code subject_digest} column holding the
 * SHA-256 digest of the event it records (never plaintext). Without it the chain's links could be
 * checked but each entry's own hash could not be recomputed during verification.
 *
 * Version 2 (BLE mesh) adds Message.transport ('DIRECT' = Bluetooth Classic, 'MESH' = BLE mesh)
 * and Message.hop_count (hops travelled by a received mesh message).
 *
 * Version 3 (Phase 1) adds Message.media_kind / Message.media_duration_ms for encrypted photos and
 * voice notes (the file itself is stored encrypted outside the database, see MediaVault), and the
 * ChatGroup table for mesh group chats. A group also has a row in Device so group messages can keep
 * the receiver foreign key.
 */
public final class EncrynxDatabase extends SQLiteOpenHelper {

    private static final String NAME = "encrynx.db";
    private static final int VERSION = 3;

    private static final String GROUP_TABLE = "CREATE TABLE ChatGroup ("
            + " group_id TEXT PRIMARY KEY,"
            + " group_name TEXT NOT NULL,"
            + " members TEXT NOT NULL,"
            + " created_by TEXT NOT NULL,"
            + " created_at TEXT NOT NULL,"
            + " FOREIGN KEY (group_id) REFERENCES Device(device_id)"
            + ")";

    private static final String[] SCHEMA = {
            "CREATE TABLE Device ("
                    + " device_id TEXT PRIMARY KEY,"
                    + " device_name TEXT NOT NULL,"
                    + " public_key BLOB,"
                    + " created_at TEXT NOT NULL,"
                    + " last_seen TEXT"
                    + ")",

            "CREATE TABLE Message ("
                    + " message_id TEXT PRIMARY KEY,"
                    + " sender_device_id TEXT NOT NULL,"
                    + " receiver_device_id TEXT NOT NULL,"
                    + " ciphertext BLOB NOT NULL,"
                    + " nonce BLOB,"
                    + " created_at TEXT NOT NULL,"
                    + " sequence_no INTEGER NOT NULL,"
                    + " transport TEXT NOT NULL DEFAULT 'DIRECT',"
                    + " hop_count INTEGER,"
                    + " media_kind TEXT,"
                    + " media_duration_ms INTEGER,"
                    + " FOREIGN KEY (sender_device_id) REFERENCES Device(device_id),"
                    + " FOREIGN KEY (receiver_device_id) REFERENCES Device(device_id)"
                    + ")",

            "CREATE TABLE MessageStatus ("
                    + " status_id TEXT PRIMARY KEY,"
                    + " message_id TEXT NOT NULL UNIQUE,"
                    + " delivery_state TEXT NOT NULL,"
                    + " read_at TEXT,"
                    + " updated_at TEXT NOT NULL,"
                    + " FOREIGN KEY (message_id) REFERENCES Message(message_id)"
                    + ")",

            "CREATE TABLE SecurityLog ("
                    + " event_id TEXT PRIMARY KEY,"
                    + " device_id TEXT,"
                    + " event_type TEXT NOT NULL,"
                    + " event_time TEXT NOT NULL,"
                    + " result TEXT NOT NULL,"
                    + " event_metadata TEXT,"
                    + " FOREIGN KEY (device_id) REFERENCES Device(device_id)"
                    + ")",

            "CREATE TABLE LedgerEntry ("
                    + " ledger_entry_id TEXT PRIMARY KEY,"
                    + " previous_entry_id TEXT,"
                    + " event_type TEXT NOT NULL,"
                    + " event_hash BLOB NOT NULL,"
                    + " previous_hash BLOB,"
                    + " subject_digest BLOB,"
                    + " created_at TEXT NOT NULL,"
                    + " FOREIGN KEY (previous_entry_id) REFERENCES LedgerEntry(ledger_entry_id)"
                    + ")",

            GROUP_TABLE,

            // Indexes for the app's actual query patterns (Section 7.4).
            "CREATE INDEX idx_message_sender ON Message(sender_device_id)",
            "CREATE INDEX idx_message_receiver ON Message(receiver_device_id)",
            "CREATE INDEX idx_message_created ON Message(created_at)",
            "CREATE INDEX idx_status_state ON MessageStatus(delivery_state)",
            "CREATE INDEX idx_securitylog_time ON SecurityLog(event_time)",
    };

    public EncrynxDatabase(Context context) {
        super(context, NAME, null, VERSION);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        // PRAGMA foreign_keys = ON for every connection.
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        for (String sql : SCHEMA) {
            db.execSQL(sql);
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE Message ADD COLUMN transport TEXT NOT NULL DEFAULT 'DIRECT'");
            db.execSQL("ALTER TABLE Message ADD COLUMN hop_count INTEGER");
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE Message ADD COLUMN media_kind TEXT");
            db.execSQL("ALTER TABLE Message ADD COLUMN media_duration_ms INTEGER");
            db.execSQL(GROUP_TABLE);
        }
    }
}
