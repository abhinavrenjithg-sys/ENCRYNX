package com.encrynx.app.mesh;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Splits packets into chunks that fit one BLE write/notification (MTU - 3 bytes), and reassembles
 * them on the other side. Chunk header: u16 fragment id, u8 index, u8 count. Pure Java.
 */
public final class Fragmenter {

    public static final int HEADER = 4;
    public static final int MAX_CHUNKS = 255;

    private Fragmenter() {
    }

    public static List<byte[]> split(byte[] packet, int fragmentId, int chunkPayload) {
        if (chunkPayload < 1) {
            throw new IllegalArgumentException("chunk too small");
        }
        int count = (packet.length + chunkPayload - 1) / chunkPayload;
        if (count == 0) {
            count = 1;
        }
        if (count > MAX_CHUNKS) {
            throw new IllegalArgumentException("packet too large for this MTU");
        }
        List<byte[]> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int start = i * chunkPayload;
            int len = Math.min(chunkPayload, packet.length - start);
            byte[] c = new byte[HEADER + len];
            c[0] = (byte) (fragmentId >>> 8);
            c[1] = (byte) fragmentId;
            c[2] = (byte) i;
            c[3] = (byte) count;
            System.arraycopy(packet, start, c, HEADER, len);
            out.add(c);
        }
        return out;
    }

    /** One per BLE link. Not thread-safe; used only from the mesh thread. */
    public static final class Reassembler {
        private static final long TIMEOUT_MS = 30_000;
        private static final int MAX_PENDING = 16;

        private static final class Partial {
            final byte[][] parts;
            int received;
            final long started;

            Partial(int count, long now) {
                parts = new byte[count][];
                started = now;
            }
        }

        private final Map<Integer, Partial> pending = new HashMap<>();

        /** @return the complete packet when the last chunk arrives, otherwise null. */
        public byte[] accept(byte[] chunk, long now) {
            if (chunk == null || chunk.length < HEADER) {
                return null;
            }
            prune(now);
            int id = ((chunk[0] & 0xFF) << 8) | (chunk[1] & 0xFF);
            int index = chunk[2] & 0xFF;
            int count = chunk[3] & 0xFF;
            if (count == 0 || index >= count) {
                return null;
            }
            Partial p = pending.get(id);
            if (p == null || p.parts.length != count) {
                if (pending.size() >= MAX_PENDING) {
                    return null; // refuse to buffer unbounded partial packets
                }
                p = new Partial(count, now);
                pending.put(id, p);
            }
            if (p.parts[index] == null) {
                byte[] data = new byte[chunk.length - HEADER];
                System.arraycopy(chunk, HEADER, data, 0, data.length);
                p.parts[index] = data;
                p.received++;
            }
            if (p.received < count) {
                return null;
            }
            pending.remove(id);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (byte[] part : p.parts) {
                out.write(part, 0, part.length);
            }
            return out.toByteArray();
        }

        private void prune(long now) {
            Iterator<Partial> it = pending.values().iterator();
            while (it.hasNext()) {
                if (now - it.next().started > TIMEOUT_MS) {
                    it.remove();
                }
            }
        }
    }
}
