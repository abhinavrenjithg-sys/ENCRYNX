package com.encrynx.app.mesh;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.encrynx.app.security.Codec;
import com.encrynx.app.security.IdentityCrypto;

import org.junit.Test;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.Signature;
import java.util.Collections;
import java.util.List;

/** JVM tests for the mesh layer: packet format, signatures across relays, fragmentation, routing, DM crypto. */
public class MeshCoreTest {

    private static final String A = "AAAA111122223333";
    private static final String B = "BBBB444455556666";
    private static final String C = "CCCC777788889999";

    private static MeshPacket packet(byte type, String from, String to, byte[] payload, long ts) {
        return MeshPacket.create(type, from, to, MeshPacket.newPacketId(), ts, payload);
    }

    private static byte[] sign(KeyPair kp, byte[] data) throws Exception {
        Signature s = Signature.getInstance(IdentityCrypto.SIGNATURE_ALGORITHM);
        s.initSign(kp.getPrivate());
        s.update(data);
        return s.sign();
    }

    // ------------------------------------------------------------------ packet format

    @Test
    public void packetRoundTrips() {
        MeshPacket p = packet(MeshPacket.TYPE_PUBLIC, A, MeshPacket.BROADCAST_ID, Codec.utf8("hi"), 123456789L)
                .withSignature(new byte[]{1, 2, 3});
        MeshPacket q = MeshPacket.decode(p.encode());
        assertEquals(p.type, q.type);
        assertEquals(MeshPacket.MAX_TTL, q.ttl);
        assertEquals(p.timestamp, q.timestamp);
        assertArrayEquals(p.packetId, q.packetId);
        assertEquals(A, q.senderId);
        assertTrue(q.isBroadcast());
        assertArrayEquals(p.payload, q.payload);
        assertArrayEquals(p.signature, q.signature);
        assertEquals(1, q.hops());
    }

    @Test
    public void malformedPacketsAreRejected() {
        byte[] good = packet(MeshPacket.TYPE_PUBLIC, A, B, new byte[10], 1).encode();
        for (int cut : new int[]{0, 5, 20, good.length - 1}) {
            try {
                MeshPacket.decode(java.util.Arrays.copyOf(good, cut));
                fail("accepted truncated packet of " + cut + " bytes");
            } catch (IllegalArgumentException expected) {
            }
        }
        byte[] badVersion = good.clone();
        badVersion[0] = 9;
        try {
            MeshPacket.decode(badVersion);
            fail("accepted bad version");
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void relayKeepsSignatureValidButTamperingBreaksIt() throws Exception {
        KeyPair id = MeshCrypto.generateStaticKey();
        byte[] spki = id.getPublic().getEncoded();
        String sender = IdentityCrypto.deviceIdFor(spki);
        MeshPacket p = packet(MeshPacket.TYPE_PUBLIC, sender, MeshPacket.BROADCAST_ID, Codec.utf8("hello mesh"),
                System.currentTimeMillis());
        p = p.withSignature(sign(id, p.signingBytes()));

        MeshPacket relayed = MeshPacket.decode(p.withTtl(p.ttl - 3).encode());
        assertEquals(4, relayed.hops());
        assertTrue("TTL change must not break signature",
                IdentityCrypto.verify(spki, relayed.signingBytes(), relayed.signature));

        MeshPacket tampered = new MeshPacket(relayed.type, relayed.ttl, relayed.timestamp, relayed.packetId,
                relayed.senderId, relayed.recipientId, Codec.utf8("hello mesH"), relayed.signature);
        assertFalse(IdentityCrypto.verify(spki, tampered.signingBytes(), tampered.signature));

        MeshPacket redirected = new MeshPacket(relayed.type, relayed.ttl, relayed.timestamp, relayed.packetId,
                relayed.senderId, C, relayed.payload, relayed.signature);
        assertFalse(IdentityCrypto.verify(spki, redirected.signingBytes(), redirected.signature));
    }

    // ------------------------------------------------------------------ fragmentation

    @Test
    public void fragmentsReassembleOutOfOrderAtMinimumMtu() {
        byte[] data = new byte[700];
        for (int i = 0; i < data.length; i++) data[i] = (byte) i;
        int chunk = 23 - 3 - Fragmenter.HEADER; // default BLE MTU
        List<byte[]> chunks = Fragmenter.split(data, 42, chunk);
        assertEquals((700 + chunk - 1) / chunk, chunks.size());
        Collections.reverse(chunks);
        Fragmenter.Reassembler r = new Fragmenter.Reassembler();
        byte[] out = null;
        for (int i = 0; i < chunks.size(); i++) {
            out = r.accept(chunks.get(i), 0);
            if (i < chunks.size() - 1) assertNull(out);
        }
        assertArrayEquals(data, out);
    }

    @Test
    public void duplicateChunksAreHarmless() {
        byte[] data = Codec.utf8("duplicate chunk test payload");
        List<byte[]> chunks = Fragmenter.split(data, 7, 8);
        Fragmenter.Reassembler r = new Fragmenter.Reassembler();
        r.accept(chunks.get(0), 0);
        r.accept(chunks.get(0), 0);
        byte[] out = null;
        for (int i = 1; i < chunks.size(); i++) out = r.accept(chunks.get(i), 0);
        assertArrayEquals(data, out);
    }

    @Test
    public void staleFragmentsExpire() {
        List<byte[]> chunks = Fragmenter.split(new byte[40], 1, 10);
        Fragmenter.Reassembler r = new Fragmenter.Reassembler();
        r.accept(chunks.get(0), 0);
        r.accept(chunks.get(1), 0);
        // 31 s later the partial packet has been dropped, so the remaining chunks never complete it.
        assertNull(r.accept(chunks.get(2), 31_000));
        assertNull(r.accept(chunks.get(3), 31_000));
    }

    // ------------------------------------------------------------------ routing

    @Test
    public void routerSuppressesDuplicatesAndOwnPackets() {
        MeshRouter router = new MeshRouter();
        long now = 1_000_000_000L;
        MeshPacket p = packet(MeshPacket.TYPE_PUBLIC, B, MeshPacket.BROADCAST_ID, new byte[0], now);
        assertEquals(MeshRouter.Verdict.ACCEPT, router.inspect(p, A, now));
        router.markSeen(p.packetId, now);
        assertEquals(MeshRouter.Verdict.DUPLICATE, router.inspect(p, A, now + 1000));
        assertEquals(MeshRouter.Verdict.DUPLICATE, router.inspect(p.withTtl(2), A, now + 1000));
        MeshPacket mine = packet(MeshPacket.TYPE_PUBLIC, A, MeshPacket.BROADCAST_ID, new byte[0], now);
        assertEquals(MeshRouter.Verdict.OWN, router.inspect(mine, A, now));
    }

    @Test
    public void routerRejectsReplaysOutsideFreshnessWindow() {
        MeshRouter router = new MeshRouter();
        long now = 2_000_000_000L;
        MeshPacket old = packet(MeshPacket.TYPE_PUBLIC, B, MeshPacket.BROADCAST_ID, new byte[0],
                now - MeshRouter.MAX_AGE_MS - 1);
        assertEquals(MeshRouter.Verdict.STALE, router.inspect(old, A, now));
        MeshPacket future = packet(MeshPacket.TYPE_PUBLIC, B, MeshPacket.BROADCAST_ID, new byte[0],
                now + MeshRouter.MAX_FUTURE_MS + 1);
        assertEquals(MeshRouter.Verdict.FUTURE, router.inspect(future, A, now));
        // A replay inside the window is still caught as a duplicate (retention > window).
        MeshPacket p = packet(MeshPacket.TYPE_PUBLIC, B, MeshPacket.BROADCAST_ID, new byte[0], now);
        router.markSeen(p.packetId, now);
        assertEquals(MeshRouter.Verdict.DUPLICATE, router.inspect(p, A, now + MeshRouter.MAX_AGE_MS - 1));
        assertTrue(MeshRouter.RETENTION_MS > MeshRouter.MAX_AGE_MS);
    }

    @Test
    public void relayRulesRespectTtlAndRecipient() {
        MeshPacket toC = packet(MeshPacket.TYPE_DM, A, C, new byte[0], 0);
        assertTrue(MeshRouter.shouldRelay(toC, B));          // B relays A -> C
        assertFalse(MeshRouter.shouldRelay(toC, C));         // C is the destination
        assertFalse(MeshRouter.shouldRelay(toC.withTtl(1), B)); // hop limit reached
        MeshPacket pub = packet(MeshPacket.TYPE_PUBLIC, A, MeshPacket.BROADCAST_ID, new byte[0], 0);
        assertTrue(MeshRouter.shouldRelay(pub, B));
    }

    // ------------------------------------------------------------------ DM crypto

    @Test
    public void directMessageEncryptsEndToEnd() throws Exception {
        KeyPair bobMesh = MeshCrypto.generateStaticKey();
        MeshPacket header = packet(MeshPacket.TYPE_DM, A, B, new byte[0], 99);
        byte[] aad = MeshCrypto.dmAad(header);
        byte[] blob = MeshCrypto.seal(bobMesh.getPublic().getEncoded(), Codec.utf8("meet at gate 3"), aad);
        assertFalse(Codec.fromUtf8(blob).contains("gate"));
        byte[] pt = MeshCrypto.open(bobMesh.getPrivate(), bobMesh.getPublic().getEncoded(), blob, aad);
        assertEquals("meet at gate 3", Codec.fromUtf8(pt));
    }

    @Test
    public void relayOrWrongRecipientCannotDecrypt() throws Exception {
        KeyPair bobMesh = MeshCrypto.generateStaticKey();
        KeyPair relayMesh = MeshCrypto.generateStaticKey();
        MeshPacket header = packet(MeshPacket.TYPE_DM, A, B, new byte[0], 99);
        byte[] blob = MeshCrypto.seal(bobMesh.getPublic().getEncoded(), Codec.utf8("secret"),
                MeshCrypto.dmAad(header));
        try {
            MeshCrypto.open(relayMesh.getPrivate(), relayMesh.getPublic().getEncoded(), blob, MeshCrypto.dmAad(header));
            fail("relay decrypted a DM");
        } catch (GeneralSecurityException expected) {
        }
    }

    @Test
    public void ciphertextCannotBeMovedToAnotherPacket() throws Exception {
        KeyPair bobMesh = MeshCrypto.generateStaticKey();
        MeshPacket original = packet(MeshPacket.TYPE_DM, A, B, new byte[0], 99);
        MeshPacket other = packet(MeshPacket.TYPE_DM, C, B, new byte[0], 99);
        byte[] blob = MeshCrypto.seal(bobMesh.getPublic().getEncoded(), Codec.utf8("x"), MeshCrypto.dmAad(original));
        try {
            MeshCrypto.open(bobMesh.getPrivate(), bobMesh.getPublic().getEncoded(), blob, MeshCrypto.dmAad(other));
            fail("ciphertext accepted under a different header");
        } catch (GeneralSecurityException expected) {
        }
    }

    @Test
    public void payloadsRoundTrip() {
        MeshPayloads.Announce a = MeshPayloads.parseAnnounce(MeshPayloads.announce(
                new MeshPayloads.Announce("Pixel 8", new byte[]{1, 2}, new byte[]{3})));
        assertEquals("Pixel 8", a.name);
        assertArrayEquals(new byte[]{1, 2}, a.identityKey);
        MeshPayloads.Chat c = MeshPayloads.parseChat(MeshPayloads.chat(new MeshPayloads.Chat("id-1", "नमस्ते 👋")));
        assertEquals("नमस्ते 👋", c.text);
        MeshPayloads.Ack k = MeshPayloads.parseAck(MeshPayloads.ack(new MeshPayloads.Ack("id-1", "READ")));
        assertEquals("READ", k.state);
        try {
            MeshPayloads.parseChat(new byte[]{0, 5, 1});
            fail("accepted malformed payload");
        } catch (IllegalArgumentException expected) {
        }
    }
}
