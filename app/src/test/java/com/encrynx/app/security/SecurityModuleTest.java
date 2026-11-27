package com.encrynx.app.security;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Before;
import org.junit.Test;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;

/**
 * JVM unit tests for the security layer (run with ./gradlew test).
 * Covers: identity binding, handshake signatures, session key agreement, confidentiality,
 * integrity (tamper detection), replay protection and the ledger hash chain.
 */
public class SecurityModuleTest {

    private static final String ID_A = "AAAA111122223333";
    private static final String ID_B = "BBBB444455556666";

    private SecureSession alice;
    private SecureSession bob;

    @Before
    public void handshake() throws Exception {
        alice = new SecureSession();
        bob = new SecureSession();
        alice.establish(ID_A, ID_B, bob.ephemeralPublicKey());
        bob.establish(ID_B, ID_A, alice.ephemeralPublicKey());
    }

    @Test
    public void messageRoundTripsBothDirections() throws Exception {
        SecureSession.Sealed s = alice.seal(Codec.utf8("hello bob"));
        assertEquals("hello bob", Codec.fromUtf8(bob.open(s.seq, s.nonce, s.ciphertext)));

        SecureSession.Sealed r = bob.seal(Codec.utf8("hi alice"));
        assertEquals("hi alice", Codec.fromUtf8(alice.open(r.seq, r.nonce, r.ciphertext)));
    }

    @Test
    public void ciphertextDoesNotContainPlaintext() throws Exception {
        SecureSession.Sealed s = alice.seal(Codec.utf8("secret meeting point"));
        assertFalse(Codec.fromUtf8(s.ciphertext).contains("secret"));
    }

    @Test
    public void sequenceNumbersIncrease() throws Exception {
        assertEquals(1, alice.seal(new byte[]{1}).seq);
        assertEquals(2, alice.seal(new byte[]{2}).seq);
        assertEquals(3, alice.seal(new byte[]{3}).seq);
    }

    @Test
    public void tamperedCiphertextIsRejected() throws Exception {
        SecureSession.Sealed s = alice.seal(Codec.utf8("transfer 10"));
        byte[] tampered = s.ciphertext.clone();
        tampered[0] ^= 0x01;
        try {
            bob.open(s.seq, s.nonce, tampered);
            fail("tampered frame accepted");
        } catch (SecureSession.ReplayException e) {
            fail("wrong failure type");
        } catch (GeneralSecurityException expected) {
            // AEADBadTagException
        }
        // The genuine frame is still accepted afterwards (forgery did not advance the window).
        assertEquals("transfer 10", Codec.fromUtf8(bob.open(s.seq, s.nonce, s.ciphertext)));
    }

    @Test
    public void alteredSequenceNumberIsRejected() throws Exception {
        SecureSession.Sealed s = alice.seal(Codec.utf8("x"));
        try {
            bob.open(s.seq + 5, s.nonce, s.ciphertext); // seq is bound in the associated data
            fail("altered sequence accepted");
        } catch (GeneralSecurityException expected) {
        }
    }

    @Test
    public void replayedFrameIsRejected() throws Exception {
        SecureSession.Sealed s = alice.seal(Codec.utf8("once"));
        bob.open(s.seq, s.nonce, s.ciphertext);
        try {
            bob.open(s.seq, s.nonce, s.ciphertext);
            fail("replay accepted");
        } catch (SecureSession.ReplayException expected) {
        }
    }

    @Test
    public void reorderedOlderFrameIsRejected() throws Exception {
        SecureSession.Sealed first = alice.seal(Codec.utf8("1"));
        SecureSession.Sealed second = alice.seal(Codec.utf8("2"));
        bob.open(second.seq, second.nonce, second.ciphertext);
        try {
            bob.open(first.seq, first.nonce, first.ciphertext);
            fail("stale frame accepted");
        } catch (SecureSession.ReplayException expected) {
        }
    }

    @Test
    public void reflectedFrameIsRejected() throws Exception {
        // A frame Alice sent must not be accepted by Alice as if it came from Bob.
        SecureSession.Sealed s = alice.seal(Codec.utf8("reflect me"));
        try {
            alice.open(s.seq, s.nonce, s.ciphertext);
            fail("reflection accepted");
        } catch (GeneralSecurityException expected) {
        }
    }

    @Test
    public void thirdPartySessionCannotDecrypt() throws Exception {
        SecureSession eve = new SecureSession();
        eve.establish(ID_B, ID_A, alice.ephemeralPublicKey()); // Eve pretends to be Bob, without Bob's key
        SecureSession.Sealed s = alice.seal(Codec.utf8("for bob only"));
        try {
            eve.open(s.seq, s.nonce, s.ciphertext);
            fail("eavesdropper decrypted");
        } catch (GeneralSecurityException expected) {
        }
    }

    @Test
    public void selfIdentityIsRefused() throws Exception {
        SecureSession s = new SecureSession();
        try {
            s.establish(ID_A, ID_A, new SecureSession().ephemeralPublicKey());
            fail("self session accepted");
        } catch (GeneralSecurityException expected) {
        }
    }

    @Test
    public void handshakeSignatureBindsEphemeralKey() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair identity = kpg.generateKeyPair();
        byte[] spki = identity.getPublic().getEncoded();
        String deviceId = IdentityCrypto.deviceIdFor(spki);
        byte[] eph = alice.ephemeralPublicKey();

        Signature sig = Signature.getInstance(IdentityCrypto.SIGNATURE_ALGORITHM);
        sig.initSign(identity.getPrivate());
        sig.update(IdentityCrypto.helloPayload(deviceId, eph));
        byte[] signature = sig.sign();

        assertTrue(IdentityCrypto.verify(spki, IdentityCrypto.helloPayload(deviceId, eph), signature));
        // A man-in-the-middle swapping in their own ephemeral key breaks the signature.
        assertFalse(IdentityCrypto.verify(spki, IdentityCrypto.helloPayload(deviceId, bob.ephemeralPublicKey()), signature));
        // Claiming a different device ID breaks it too.
        assertFalse(IdentityCrypto.verify(spki, IdentityCrypto.helloPayload("0000000000000000", eph), signature));
    }

    @Test
    public void deviceIdAndFingerprintAreDerivedFromKey() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        byte[] k1 = kpg.generateKeyPair().getPublic().getEncoded();
        byte[] k2 = kpg.generateKeyPair().getPublic().getEncoded();
        assertEquals(16, IdentityCrypto.deviceIdFor(k1).length());
        assertEquals(IdentityCrypto.deviceIdFor(k1), IdentityCrypto.deviceIdFor(k1.clone()));
        assertFalse(IdentityCrypto.deviceIdFor(k1).equals(IdentityCrypto.deviceIdFor(k2)));
        assertFalse(IdentityCrypto.fingerprint(k1).equals(IdentityCrypto.fingerprint(k2)));
    }

    @Test
    public void ledgerChainDetectsTampering() {
        byte[] d1 = Codec.sha256(Codec.utf8("event-1"));
        byte[] d2 = Codec.sha256(Codec.utf8("event-2"));
        byte[] h1 = LedgerHasher.entryHash(null, "e1", "MESSAGE_SENT", "2026-11-23T10:00:00.000Z", d1);
        byte[] h2 = LedgerHasher.entryHash(h1, "e2", "MESSAGE_RECEIVED", "2026-11-23T10:00:01.000Z", d2);

        assertArrayEquals(h2, LedgerHasher.entryHash(h1, "e2", "MESSAGE_RECEIVED", "2026-11-23T10:00:01.000Z", d2));
        // Changing anything in entry 1 changes its hash, which no longer matches entry 2's previous_hash.
        byte[] forged = LedgerHasher.entryHash(null, "e1", "MESSAGE_SENT", "2026-11-23T10:00:00.000Z",
                Codec.sha256(Codec.utf8("edited")));
        assertFalse(Arrays.equals(h1, forged));
        assertFalse(Arrays.equals(h2, LedgerHasher.entryHash(h1, "e2", "SECURITY_X", "2026-11-23T10:00:01.000Z", d2)));
    }

    @Test
    public void framedHashAvoidsConcatenationAmbiguity() {
        assertFalse(Arrays.equals(
                Codec.sha256Framed(Codec.utf8("ab"), Codec.utf8("c")),
                Codec.sha256Framed(Codec.utf8("a"), Codec.utf8("bc"))));
    }

    @Test
    public void isoTimestampsRoundTrip() {
        String now = Codec.nowIso();
        assertNotNull(Codec.parseIso(now));
        assertEquals(now, Codec.formatIso(Codec.parseIso(now)));
        assertEquals(null, Codec.parseIso("not a date"));
    }
}
