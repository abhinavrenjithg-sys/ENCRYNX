package com.encrynx.app.mesh;

import com.encrynx.app.security.Codec;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * ENCRYNX mesh packet (binary, compact for BLE). Pure Java.
 *
 * <pre>
 * u8  version          (1)
 * u8  type             (ANNOUNCE / PUBLIC / DM / ACK)
 * u8  ttl              (hops remaining; 7 at origin, decremented by each relay)
 * u8  flags            (0, reserved)
 * i64 timestamp        (ms since epoch, set by origin)
 * 8B  packet id        (random, used for duplicate suppression)
 * 8B  sender id        (ENCRYNX device ID)
 * 8B  recipient id     (device ID, or FF..FF for broadcast)
 * u16 payload length + payload
 * u8  signature length + signature (ECDSA P-256 by the origin's Keystore identity key)
 * </pre>
 *
 * The signature covers every field except ttl and the signature itself, so relays can
 * decrement ttl without invalidating it, but cannot change anything else.
 */
public final class MeshPacket {

    public static final int VERSION = 1;
    public static final byte TYPE_ANNOUNCE = 1;
    public static final byte TYPE_PUBLIC = 2;
    public static final byte TYPE_DM = 3;
    public static final byte TYPE_ACK = 4;
    /** Phase 1: one member's copy of a group message (end-to-end encrypted to that member). */
    public static final byte TYPE_GROUP = 5;
    /** Phase 1: a message in a 4-digit code room (broadcast, encrypted with the room key). */
    public static final byte TYPE_ROOM = 6;

    public static final int MAX_TTL = 7;
    public static final int MAX_PAYLOAD = 8 * 1024;
    public static final String BROADCAST_ID = "FFFFFFFFFFFFFFFF";
    private static final int ID_BYTES = 8;
    private static final SecureRandom RANDOM = new SecureRandom();

    public final byte type;
    public final int ttl;
    public final long timestamp;
    public final byte[] packetId;
    public final String senderId;
    public final String recipientId;
    public final byte[] payload;
    public final byte[] signature;

    public MeshPacket(byte type, int ttl, long timestamp, byte[] packetId, String senderId, String recipientId,
                      byte[] payload, byte[] signature) {
        if (packetId.length != ID_BYTES) {
            throw new IllegalArgumentException("packet id must be 8 bytes");
        }
        if (payload.length > MAX_PAYLOAD) {
            throw new IllegalArgumentException("payload too large");
        }
        if (ttl < 0 || ttl > MAX_TTL) {
            throw new IllegalArgumentException("bad ttl");
        }
        this.type = type;
        this.ttl = ttl;
        this.timestamp = timestamp;
        this.packetId = packetId;
        this.senderId = normalizeId(senderId);
        this.recipientId = normalizeId(recipientId);
        this.payload = payload;
        this.signature = signature == null ? new byte[0] : signature;
    }

    public static byte[] newPacketId() {
        byte[] id = new byte[ID_BYTES];
        RANDOM.nextBytes(id);
        return id;
    }

    /** A new unsigned packet from the origin, with full TTL. */
    public static MeshPacket create(byte type, String senderId, String recipientId, byte[] packetId,
                                    long timestamp, byte[] payload) {
        return new MeshPacket(type, MAX_TTL, timestamp, packetId, senderId, recipientId, payload, null);
    }

    public MeshPacket withSignature(byte[] sig) {
        return new MeshPacket(type, ttl, timestamp, packetId, senderId, recipientId, payload, sig);
    }

    public MeshPacket withTtl(int newTtl) {
        return new MeshPacket(type, newTtl, timestamp, packetId, senderId, recipientId, payload, signature);
    }

    public boolean isBroadcast() {
        return BROADCAST_ID.equals(recipientId);
    }

    /** Hops travelled when received: 1 = direct neighbour. */
    public int hops() {
        return MAX_TTL + 1 - ttl;
    }

    public String packetIdHex() {
        return Codec.hex(packetId);
    }

    /** Bytes covered by the origin's signature (everything except ttl and signature). */
    public byte[] signingBytes() {
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(buf);
            out.write(Codec.utf8("ENCRYNX-MESH-v1"));
            out.writeByte(VERSION);
            out.writeByte(type);
            out.writeLong(timestamp);
            out.write(packetId);
            out.write(Codec.unhex(senderId));
            out.write(Codec.unhex(recipientId));
            out.writeShort(payload.length);
            out.write(payload);
            return buf.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public byte[] encode() {
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream(40 + payload.length + signature.length);
            DataOutputStream out = new DataOutputStream(buf);
            out.writeByte(VERSION);
            out.writeByte(type);
            out.writeByte(ttl);
            out.writeByte(0);
            out.writeLong(timestamp);
            out.write(packetId);
            out.write(Codec.unhex(senderId));
            out.write(Codec.unhex(recipientId));
            out.writeShort(payload.length);
            out.write(payload);
            out.writeByte(signature.length);
            out.write(signature);
            return buf.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** @throws IllegalArgumentException for any malformed or unsupported packet. */
    public static MeshPacket decode(byte[] bytes) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
            int version = in.readUnsignedByte();
            if (version != VERSION) {
                throw new IllegalArgumentException("Unsupported version " + version);
            }
            byte type = in.readByte();
            int ttl = in.readUnsignedByte();
            in.readUnsignedByte(); // flags
            long ts = in.readLong();
            byte[] id = readFully(in, ID_BYTES);
            String sender = Codec.hex(readFully(in, ID_BYTES));
            String recipient = Codec.hex(readFully(in, ID_BYTES));
            int len = in.readUnsignedShort();
            if (len > MAX_PAYLOAD) {
                throw new IllegalArgumentException("Payload too large");
            }
            byte[] payload = readFully(in, len);
            int sigLen = in.readUnsignedByte();
            byte[] sig = readFully(in, sigLen);
            if (in.available() != 0) {
                throw new IllegalArgumentException("Trailing bytes");
            }
            if (type < TYPE_ANNOUNCE || type > TYPE_ROOM) {
                throw new IllegalArgumentException("Unknown type " + type);
            }
            return new MeshPacket(type, ttl, ts, id, sender, recipient, payload, sig);
        } catch (IOException e) {
            throw new IllegalArgumentException("Truncated packet", e);
        }
    }

    private static byte[] readFully(DataInputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        in.readFully(b);
        return b;
    }

    private static String normalizeId(String id) {
        if (id == null || id.length() != ID_BYTES * 2) {
            throw new IllegalArgumentException("Device ID must be 16 hex characters");
        }
        Codec.unhex(id); // validates
        return id.toUpperCase(java.util.Locale.US);
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof MeshPacket)) return false;
        MeshPacket p = (MeshPacket) o;
        return Arrays.equals(encode(), p.encode());
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(packetId);
    }
}
