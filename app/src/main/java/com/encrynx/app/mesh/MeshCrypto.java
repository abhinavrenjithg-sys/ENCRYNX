package com.encrynx.app.mesh;

import com.encrynx.app.security.Codec;
import com.encrynx.app.security.Hkdf;
import com.encrynx.app.security.IdentityCrypto;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * End-to-end encryption for mesh direct messages, so relaying phones carry only ciphertext.
 *
 * <p>Each phone publishes a static EC P-256 "mesh key" in its signed ANNOUNCE. To send, the origin
 * generates a fresh ephemeral key, runs ECDH with the recipient's mesh key, derives an AES-256 key
 * with HKDF-SHA256 (salt bound to both public keys) and encrypts with AES-256-GCM. The packet
 * header is bound as associated data. The packet is additionally signed by the origin's identity
 * key, which provides sender authentication.</p>
 *
 * <p>Blob: u8 ephemeral key length | ephemeral SPKI | 12-byte nonce | ciphertext+tag. Pure Java.</p>
 */
public final class MeshCrypto {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final byte[] INFO = Codec.utf8("ENCRYNX mesh dm v1");

    private MeshCrypto() {
    }

    public static KeyPair generateStaticKey() throws GeneralSecurityException {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
        return kpg.generateKeyPair();
    }

    public static byte[] seal(byte[] recipientMeshKey, byte[] plaintext, byte[] aad) throws GeneralSecurityException {
        KeyPair eph = generateStaticKey();
        byte[] ephPub = eph.getPublic().getEncoded();
        byte[] key = deriveKey(eph.getPrivate(), recipientMeshKey, ephPub, recipientMeshKey);
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        c.updateAAD(aad);
        byte[] ct = c.doFinal(plaintext);
        Arrays.fill(key, (byte) 0);
        if (ephPub.length > 255) {
            throw new GeneralSecurityException("Unexpected key size");
        }
        byte[] out = new byte[1 + ephPub.length + nonce.length + ct.length];
        out[0] = (byte) ephPub.length;
        System.arraycopy(ephPub, 0, out, 1, ephPub.length);
        System.arraycopy(nonce, 0, out, 1 + ephPub.length, nonce.length);
        System.arraycopy(ct, 0, out, 1 + ephPub.length + nonce.length, ct.length);
        return out;
    }

    public static byte[] open(PrivateKey myMeshPrivate, byte[] myMeshPublic, byte[] blob, byte[] aad)
            throws GeneralSecurityException {
        if (blob.length < 1) {
            throw new GeneralSecurityException("Empty ciphertext");
        }
        int ephLen = blob[0] & 0xFF;
        if (blob.length < 1 + ephLen + 12 + 16) {
            throw new GeneralSecurityException("Truncated ciphertext");
        }
        byte[] ephPub = Arrays.copyOfRange(blob, 1, 1 + ephLen);
        byte[] nonce = Arrays.copyOfRange(blob, 1 + ephLen, 1 + ephLen + 12);
        byte[] ct = Arrays.copyOfRange(blob, 1 + ephLen + 12, blob.length);
        byte[] key = deriveKey(myMeshPrivate, ephPub, ephPub, myMeshPublic);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        c.updateAAD(aad);
        try {
            return c.doFinal(ct);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    private static byte[] deriveKey(PrivateKey priv, byte[] peerPublic, byte[] ephPub, byte[] recipientPub)
            throws GeneralSecurityException {
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(priv);
        ka.doPhase(IdentityCrypto.decodeEcPublicKey(peerPublic), true);
        byte[] shared = ka.generateSecret();
        byte[] prk = Hkdf.extract(Codec.sha256Framed(ephPub, recipientPub), shared);
        Arrays.fill(shared, (byte) 0);
        byte[] key = Hkdf.expand32(prk, INFO);
        Arrays.fill(prk, (byte) 0);
        return key;
    }

    /** Associated data for a DM: binds ciphertext to its sender, recipient, packet id and time. */
    public static byte[] dmAad(MeshPacket header) {
        return Codec.sha256Framed(Codec.utf8("ENCRYNX-MESH-DM-v1"), Codec.utf8(header.senderId),
                Codec.utf8(header.recipientId), header.packetId, Codec.utf8(Long.toString(header.timestamp)));
    }

    /**
     * Associated data for one member's copy of a group message. A different label from
     * {@link #dmAad} so a group copy can never be replayed as a direct message (or the reverse).
     */
    public static byte[] groupAad(MeshPacket header) {
        return Codec.sha256Framed(Codec.utf8("ENCRYNX-MESH-GROUP-v1"), Codec.utf8(header.senderId),
                Codec.utf8(header.recipientId), header.packetId, Codec.utf8(Long.toString(header.timestamp)));
    }
}
