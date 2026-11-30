package com.encrynx.app.bluetooth;

import com.encrynx.app.security.Codec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Splits a photo or voice note into chunks that fit inside one encrypted RFCOMM frame, and
 * reassembles them on the other phone. Pure Java so it can be unit-tested.
 *
 * <p>Every chunk travels inside the existing SEC envelope, so each one is already encrypted,
 * authenticated and replay-checked by {@code SecureSession}. On top of that the sender announces
 * the total size and SHA-256 of the whole file in MEDIA_START, and the receiver only accepts the
 * file if the reassembled bytes match.</p>
 */
public final class MediaTransfer {

    public static final String KIND_IMAGE = "IMAGE";
    public static final String KIND_VOICE = "VOICE";

    /**
     * Raw bytes per chunk. Base64 inside the inner JSON, then AES-GCM, then Base64 again in the
     * envelope gives about 1.8x growth, which keeps every frame well under FrameIO's 64 KB cap.
     */
    public static final int CHUNK_BYTES = 24 * 1024;
    /** Largest file accepted, after compression (photos are resized before sending). */
    public static final int MAX_FILE_BYTES = 1024 * 1024;
    public static final int MAX_CHUNKS = (MAX_FILE_BYTES + CHUNK_BYTES - 1) / CHUNK_BYTES;
    /** Longest voice note, in milliseconds. */
    public static final long MAX_VOICE_MS = 60_000;

    private MediaTransfer() {
    }

    public static boolean isValidKind(String kind) {
        return KIND_IMAGE.equals(kind) || KIND_VOICE.equals(kind);
    }

    public static int chunkCount(int size) {
        return size == 0 ? 0 : (size + CHUNK_BYTES - 1) / CHUNK_BYTES;
    }

    public static List<byte[]> split(byte[] data) {
        if (data.length == 0 || data.length > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("File size out of range: " + data.length);
        }
        List<byte[]> out = new ArrayList<>();
        for (int off = 0; off < data.length; off += CHUNK_BYTES) {
            out.add(Arrays.copyOfRange(data, off, Math.min(data.length, off + CHUNK_BYTES)));
        }
        return out;
    }

    /** Receiving side of one transfer. */
    public static final class Incoming {
        public final String messageId;
        public final String kind;
        public final String mime;
        public final int size;
        public final long durationMs;
        public final String createdAt;
        private final byte[] expectedSha256;
        private final byte[][] chunks;
        private int received;

        /** @throws IllegalArgumentException if the announced metadata is not acceptable */
        public Incoming(String messageId, String kind, String mime, int size, int chunkCount, byte[] sha256,
                        long durationMs, String createdAt) {
            if (messageId == null || messageId.isEmpty() || messageId.length() > 64) {
                throw new IllegalArgumentException("Bad message id");
            }
            if (!isValidKind(kind)) {
                throw new IllegalArgumentException("Unknown media kind");
            }
            if (!allowedMime(kind, mime)) {
                throw new IllegalArgumentException("Unsupported media type");
            }
            if (size <= 0 || size > MAX_FILE_BYTES) {
                throw new IllegalArgumentException("File size out of range");
            }
            if (chunkCount != chunkCount(size)) {
                throw new IllegalArgumentException("Chunk count does not match size");
            }
            if (sha256 == null || sha256.length != 32) {
                throw new IllegalArgumentException("Missing file hash");
            }
            if (KIND_VOICE.equals(kind) && (durationMs <= 0 || durationMs > MAX_VOICE_MS + 2_000)) {
                throw new IllegalArgumentException("Voice note length out of range");
            }
            this.messageId = messageId;
            this.kind = kind;
            this.mime = mime;
            this.size = size;
            this.durationMs = KIND_VOICE.equals(kind) ? durationMs : 0;
            this.createdAt = createdAt;
            this.expectedSha256 = sha256.clone();
            this.chunks = new byte[chunkCount][];
        }

        /**
         * Adds one chunk. Duplicates are ignored.
         *
         * @return true once every chunk has arrived
         * @throws IllegalArgumentException for an out-of-range index or a chunk of the wrong length
         */
        public boolean accept(int index, byte[] data) {
            if (index < 0 || index >= chunks.length) {
                throw new IllegalArgumentException("Chunk index out of range");
            }
            int expected = index < chunks.length - 1 ? CHUNK_BYTES : size - CHUNK_BYTES * (chunks.length - 1);
            if (data.length != expected) {
                throw new IllegalArgumentException("Chunk has the wrong length");
            }
            if (chunks[index] == null) {
                chunks[index] = data.clone();
                received++;
            }
            return isComplete();
        }

        public boolean isComplete() {
            return received == chunks.length;
        }

        public int receivedChunks() {
            return received;
        }

        public int totalChunks() {
            return chunks.length;
        }

        /**
         * @return the whole file
         * @throws IllegalStateException if chunks are missing or the SHA-256 does not match
         */
        public byte[] assemble() {
            if (!isComplete()) {
                throw new IllegalStateException("Transfer is incomplete");
            }
            byte[] out = new byte[size];
            int off = 0;
            for (byte[] c : chunks) {
                System.arraycopy(c, 0, out, off, c.length);
                off += c.length;
            }
            if (!Arrays.equals(Codec.sha256(out), expectedSha256)) {
                throw new IllegalStateException("File hash does not match");
            }
            return out;
        }
    }

    public static boolean allowedMime(String kind, String mime) {
        if (KIND_IMAGE.equals(kind)) {
            return "image/jpeg".equals(mime);
        }
        if (KIND_VOICE.equals(kind)) {
            return "audio/mp4".equals(mime);
        }
        return false;
    }

    /** Text shown in the chat list and stored (encrypted) as the message text. */
    public static String label(String kind, long durationMs) {
        if (KIND_VOICE.equals(kind)) {
            long s = Math.max(1, Math.round(durationMs / 1000.0));
            return "Voice note · " + (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
        }
        return "Photo";
    }
}
