package com.encrynx.app.mesh;

import com.encrynx.app.security.Codec;
import com.encrynx.app.security.Hkdf;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Code rooms (Phase 1): anyone nearby who types the same 4-digit code joins the same room.
 * Pure Java so it can be unit-tested.
 *
 * <p>Room messages travel over the mesh as signed broadcast packets. The text is encrypted with
 * AES-256-GCM under a key derived from the code, and each packet carries a short tag (also derived
 * from the code) so phones can tell which room it belongs to without trying every key.</p>
 *
 * <p><b>Honest limit:</b> a 4-digit code has only 10,000 possibilities. The encryption keeps
 * casual listeners out, but someone who tries every code can read a room. Rooms are for quick,
 * open group chats (a class, an event); use a direct or group chat for anything private.</p>
 */
public final class MeshRooms {

    public static final String ROOM_PREFIX = com.encrynx.app.data.Models.ROOM_PREFIX;
    public static final int TAG_BYTES = 8;
    private static final int NONCE_BYTES = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    private MeshRooms() {
    }

    public static boolean isValidCode(String code) {
        return code != null && code.matches("[0-9]{4}");
    }

    /** A random code from 1000 to 9999 (no leading zero, so it reads naturally). */
    public static String newCode() {
        return Integer.toString(1000 + RANDOM.nextInt(9000));
    }

    /** Conversation ID used to store a room's messages, e.g. "ROOM4821". */
    public static String conversationId(String code) {
        return ROOM_PREFIX + code;
    }

    public static boolean isRoomId(String id) {
        return com.encrynx.app.data.Models.isRoomId(id);
    }

    public static String codeOf(String conversationId) {
        return conversationId.substring(ROOM_PREFIX.length());
    }

    /** Short public label that says which room a packet is for (not secret). */
    public static byte[] tag(String code) {
        return Arrays.copyOf(Codec.sha256(Codec.utf8("ENCRYNX-ROOM-TAG-v1|" + code)), TAG_BYTES);
    }

    private static byte[] key(String code) throws GeneralSecurityException {
        byte[] prk = Hkdf.extract(Codec.utf8("ENCRYNX-ROOM-SALT-v1"), Codec.utf8(code));
        return Hkdf.expand32(prk, Codec.utf8("ENCRYNX-ROOM-KEY-v1"));
    }

    /** Payload of a ROOM packet: tag || nonce || AES-GCM(chat). */
    public static byte[] seal(String code, byte[] chat, byte[] aad) throws GeneralSecurityException {
        byte[] nonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key(code), "AES"), new GCMParameterSpec(128, nonce));
        c.updateAAD(aad);
        byte[] ct = c.doFinal(chat);
        byte[] out = new byte[TAG_BYTES + NONCE_BYTES + ct.length];
        System.arraycopy(tag(code), 0, out, 0, TAG_BYTES);
        System.arraycopy(nonce, 0, out, TAG_BYTES, NONCE_BYTES);
        System.arraycopy(ct, 0, out, TAG_BYTES + NONCE_BYTES, ct.length);
        return out;
    }

    /** @return the room tag at the start of a ROOM payload, or null if it is too short */
    public static byte[] tagOf(byte[] payload) {
        return payload.length < TAG_BYTES + NONCE_BYTES + 16 ? null : Arrays.copyOf(payload, TAG_BYTES);
    }

    public static byte[] open(String code, byte[] payload, byte[] aad) throws GeneralSecurityException {
        if (tagOf(payload) == null || !Arrays.equals(tagOf(payload), tag(code))) {
            throw new GeneralSecurityException("Not for this room");
        }
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key(code), "AES"),
                new GCMParameterSpec(128, payload, TAG_BYTES, NONCE_BYTES));
        c.updateAAD(aad);
        return c.doFinal(payload, TAG_BYTES + NONCE_BYTES, payload.length - TAG_BYTES - NONCE_BYTES);
    }

    /** Associated data: binds the ciphertext to its sender, packet ID and time. */
    public static byte[] aad(MeshPacket header) {
        return Codec.sha256Framed(Codec.utf8("ENCRYNX-MESH-ROOM-v1"), Codec.utf8(header.senderId),
                header.packetId, Codec.utf8(Long.toString(header.timestamp)));
    }
}
