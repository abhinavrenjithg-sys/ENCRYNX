package com.encrynx.app.security;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Per-connection message security.
 *
 * <ul>
 *   <li>Key agreement: fresh ephemeral ECDH P-256 key pair per connection. Each side signs its
 *       ephemeral key with its long-term Keystore identity key (verified by the caller).</li>
 *   <li>Key derivation: HKDF-SHA256 with a salt bound to both ephemeral keys; separate keys for each
 *       direction.</li>
 *   <li>Confidentiality + integrity: AES-256-GCM with a random 96-bit nonce per frame. The
 *       associated data binds sender ID, receiver ID and sequence number.</li>
 *   <li>Freshness / replay protection: strictly increasing sequence numbers per direction. A frame
 *       whose sequence number is not greater than the last accepted one is rejected.</li>
 * </ul>
 *
 * Only established JCA primitives are used; no custom cryptographic algorithms.
 * Pure Java, so it is covered by JVM unit tests.
 */
public final class SecureSession {

    /** Thrown when a frame is authentic but stale (replayed or reordered). */
    public static final class ReplayException extends GeneralSecurityException {
        public ReplayException(String message) {
            super(message);
        }
    }

    /** One sealed frame. */
    public static final class Sealed {
        public final long seq;
        public final byte[] nonce;
        public final byte[] ciphertext;

        Sealed(long seq, byte[] nonce, byte[] ciphertext) {
            this.seq = seq;
            this.nonce = nonce;
            this.ciphertext = ciphertext;
        }
    }

    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String AEAD = "AES/GCM/NoPadding";

    private final SecureRandom random = new SecureRandom();
    private final KeyPair ephemeral;

    private SecretKey sendKey;
    private SecretKey receiveKey;
    private String localId;
    private String peerId;
    private long sendSeq;
    private long lastReceivedSeq;

    public SecureSession() throws GeneralSecurityException {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"), random);
        ephemeral = kpg.generateKeyPair();
    }

    /** X.509 (SPKI) encoding of this connection's ephemeral public key. */
    public byte[] ephemeralPublicKey() {
        return ephemeral.getPublic().getEncoded();
    }

    public synchronized boolean isEstablished() {
        return sendKey != null;
    }

    /**
     * Derives the session keys. Call only after the peer's handshake signature has been verified.
     */
    public synchronized void establish(String localDeviceId, String peerDeviceId, byte[] peerEphemeralKey)
            throws GeneralSecurityException {
        if (localDeviceId.equals(peerDeviceId)) {
            throw new GeneralSecurityException("Peer presented this device's own identity");
        }
        byte[] myEphemeral = ephemeralPublicKey();
        if (Arrays.equals(myEphemeral, peerEphemeralKey)) {
            throw new GeneralSecurityException("Peer reflected our ephemeral key");
        }
        PublicKey peerPublic = IdentityCrypto.decodeEcPublicKey(peerEphemeralKey);

        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(ephemeral.getPrivate());
        ka.doPhase(peerPublic, true);
        byte[] shared = ka.generateSecret();

        boolean localIsLow = localDeviceId.compareTo(peerDeviceId) < 0;
        String lowId = localIsLow ? localDeviceId : peerDeviceId;
        String highId = localIsLow ? peerDeviceId : localDeviceId;
        byte[] lowEph = localIsLow ? myEphemeral : peerEphemeralKey;
        byte[] highEph = localIsLow ? peerEphemeralKey : myEphemeral;

        byte[] salt = Codec.sha256Framed(lowEph, highEph);
        byte[] prk = Hkdf.extract(salt, shared);
        byte[] lowToHigh = Hkdf.expand32(prk, Codec.utf8("ENCRYNX v1 msg " + lowId + ">" + highId));
        byte[] highToLow = Hkdf.expand32(prk, Codec.utf8("ENCRYNX v1 msg " + highId + ">" + lowId));
        Arrays.fill(shared, (byte) 0);
        Arrays.fill(prk, (byte) 0);

        sendKey = new SecretKeySpec(localIsLow ? lowToHigh : highToLow, "AES");
        receiveKey = new SecretKeySpec(localIsLow ? highToLow : lowToHigh, "AES");
        Arrays.fill(lowToHigh, (byte) 0);
        Arrays.fill(highToLow, (byte) 0);

        this.localId = localDeviceId;
        this.peerId = peerDeviceId;
        this.sendSeq = 0;
        this.lastReceivedSeq = 0;
    }

    /** Encrypts and authenticates one outgoing frame, assigning the next sequence number. */
    public synchronized Sealed seal(byte[] plaintext) throws GeneralSecurityException {
        requireEstablished();
        long seq = ++sendSeq;
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        Cipher c = Cipher.getInstance(AEAD);
        c.init(Cipher.ENCRYPT_MODE, sendKey, new GCMParameterSpec(TAG_BITS, nonce));
        c.updateAAD(associatedData(localId, peerId, seq));
        return new Sealed(seq, nonce, c.doFinal(plaintext));
    }

    /**
     * Verifies freshness and authenticity, then decrypts one incoming frame.
     *
     * @throws ReplayException          if the sequence number is not fresh
     * @throws GeneralSecurityException if the authentication tag does not verify (tampered / wrong key)
     */
    public synchronized byte[] open(long seq, byte[] nonce, byte[] ciphertext) throws GeneralSecurityException {
        requireEstablished();
        if (seq <= lastReceivedSeq) {
            throw new ReplayException("Sequence " + seq + " is not newer than " + lastReceivedSeq);
        }
        if (nonce == null || nonce.length != NONCE_BYTES) {
            throw new GeneralSecurityException("Invalid nonce");
        }
        Cipher c = Cipher.getInstance(AEAD);
        c.init(Cipher.DECRYPT_MODE, receiveKey, new GCMParameterSpec(TAG_BITS, nonce));
        c.updateAAD(associatedData(peerId, localId, seq));
        byte[] plaintext = c.doFinal(ciphertext); // throws AEADBadTagException if tampered
        // Only advance the window after the frame proved authentic, so forged frames cannot block real ones.
        lastReceivedSeq = seq;
        return plaintext;
    }

    private void requireEstablished() throws GeneralSecurityException {
        if (sendKey == null) {
            throw new GeneralSecurityException("Secure session not established");
        }
    }

    private static byte[] associatedData(String from, String to, long seq) {
        return Codec.utf8("ENCRYNX|v1|" + from + "|" + to + "|" + seq);
    }
}
