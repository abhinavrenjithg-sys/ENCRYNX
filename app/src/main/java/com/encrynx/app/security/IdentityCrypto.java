package com.encrynx.app.security;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Locale;

/**
 * Identity helpers that work on public keys only (no Keystore access), so they are unit-testable.
 * A device identity is an EC P-256 key pair; the device ID is derived from the public key.
 */
public final class IdentityCrypto {

    public static final String SIGNATURE_ALGORITHM = "SHA256withECDSA";
    private static final String HELLO_CONTEXT = "ENCRYNX-HELLO-v1";

    private IdentityCrypto() {
    }

    /** Device ID = first 64 bits of SHA-256(public key), upper-case hex. Binds the ID to the key. */
    public static String deviceIdFor(byte[] publicKeySpki) {
        return Codec.hex(Codec.sha256(publicKeySpki)).substring(0, 16).toUpperCase(Locale.US);
    }

    /**
     * Human-comparable fingerprint: first 160 bits of SHA-256(public key) in groups of four.
     * Users compare this on both phones to verify the peer (Security &amp; Identity screen).
     */
    public static String fingerprint(byte[] publicKeySpki) {
        String h = Codec.hex(Codec.sha256(publicKeySpki)).substring(0, 40).toUpperCase(Locale.US);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < h.length(); i += 4) {
            if (i > 0) {
                sb.append(i % 20 == 0 ? '\n' : ' ');
            }
            sb.append(h, i, i + 4);
        }
        return sb.toString();
    }

    /** The bytes a device signs during the handshake: context, its device ID and its fresh ephemeral key. */
    public static byte[] helloPayload(String deviceId, byte[] ephemeralPublicKey) {
        return Codec.sha256Framed(Codec.utf8(HELLO_CONTEXT), Codec.utf8(deviceId), ephemeralPublicKey);
    }

    public static PublicKey decodeEcPublicKey(byte[] spki) throws GeneralSecurityException {
        return KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(spki));
    }

    public static boolean verify(byte[] publicKeySpki, byte[] data, byte[] signature) {
        try {
            Signature s = Signature.getInstance(SIGNATURE_ALGORITHM);
            s.initVerify(decodeEcPublicKey(publicKeySpki));
            s.update(data);
            return s.verify(signature);
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }
}
