package com.encrynx.app.mesh;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Routing rules for the controlled-flood mesh. Pure Java.
 *
 * <ul>
 *   <li>Duplicate suppression: every packet ID is remembered for {@link #RETENTION_MS}, so each
 *       packet is processed and relayed at most once per phone (this also stops loops).</li>
 *   <li>Freshness: packets older than {@link #MAX_AGE_MS} or too far in the future are rejected.
 *       Retention is longer than the freshness window, so a captured packet replayed later is
 *       either remembered (duplicate) or stale.</li>
 *   <li>TTL: a packet is relayed only while ttl &gt; 1 and only if it is not addressed to this phone.</li>
 * </ul>
 */
public final class MeshRouter {

    public enum Verdict { ACCEPT, DUPLICATE, STALE, FUTURE, OWN }

    public static final long MAX_AGE_MS = 15 * 60_000L;
    public static final long MAX_FUTURE_MS = 5 * 60_000L;
    public static final long RETENTION_MS = 20 * 60_000L;
    private static final int MAX_REMEMBERED = 4096;

    private final LinkedHashMap<String, Long> seen = new LinkedHashMap<>();

    public synchronized Verdict inspect(MeshPacket p, String localId, long now) {
        prune(now);
        if (localId.equals(p.senderId)) {
            return Verdict.OWN; // our own packet echoed back by a neighbour
        }
        if (seen.containsKey(p.packetIdHex())) {
            return Verdict.DUPLICATE;
        }
        if (now - p.timestamp > MAX_AGE_MS) {
            return Verdict.STALE;
        }
        if (p.timestamp - now > MAX_FUTURE_MS) {
            return Verdict.FUTURE;
        }
        return Verdict.ACCEPT;
    }

    /** Call only after the packet passed (or could not yet be given) signature verification. */
    public synchronized void markSeen(byte[] packetId, long now) {
        seen.put(com.encrynx.app.security.Codec.hex(packetId), now);
        if (seen.size() > MAX_REMEMBERED) {
            Iterator<String> it = seen.keySet().iterator();
            it.next();
            it.remove();
        }
    }

    public static boolean shouldRelay(MeshPacket p, String localId) {
        return p.ttl > 1 && !localId.equals(p.recipientId) && !localId.equals(p.senderId);
    }

    private void prune(long now) {
        Iterator<Map.Entry<String, Long>> it = seen.entrySet().iterator();
        while (it.hasNext()) {
            if (now - it.next().getValue() > RETENTION_MS) {
                it.remove();
            } else {
                break; // insertion-ordered: the rest are newer
            }
        }
    }
}
