package com.encrynx.app.security;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * The identity a phone shows in its "Connect with QR code" screen. Pure Java.
 *
 * <p>Format: {@code ENCRYNX1|<deviceId>|<name b64url>|<identity key b64url>|<mesh key b64url>}</p>
 *
 * <p>Scanning a QR in person is an out-of-band key check: the scanner learns the peer's real
 * identity key directly, so it can mark the peer verified. A parsed QR is only accepted if the
 * device ID really is derived from the identity key in it.</p>
 */
public final class QrIdentity {

    private static final String PREFIX = "ENCRYNX1";

    public final String deviceId;
    public final String name;
    public final byte[] identityKey;
    public final byte[] meshKey;

    public QrIdentity(String deviceId, String name, byte[] identityKey, byte[] meshKey) {
        this.deviceId = deviceId;
        this.name = name;
        this.identityKey = identityKey;
        this.meshKey = meshKey;
    }

    public String encode() {
        Base64.Encoder e = Base64.getUrlEncoder().withoutPadding();
        String n = name.length() > 40 ? name.substring(0, 40) : name;
        return PREFIX + "|" + deviceId + "|" + e.encodeToString(n.getBytes(StandardCharsets.UTF_8))
                + "|" + e.encodeToString(identityKey) + "|" + e.encodeToString(meshKey);
    }

    /** @throws IllegalArgumentException if this is not a valid, self-consistent ENCRYNX QR code. */
    public static QrIdentity parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("Empty QR code");
        }
        String[] parts = text.trim().split("\\|", -1);
        if (parts.length != 5 || !PREFIX.equals(parts[0])) {
            throw new IllegalArgumentException("This is not an ENCRYNX QR code");
        }
        Base64.Decoder d = Base64.getUrlDecoder();
        String id = parts[1];
        String name = new String(d.decode(parts[2]), StandardCharsets.UTF_8).trim();
        byte[] ik = d.decode(parts[3]);
        byte[] mk = d.decode(parts[4]);
        if (ik.length == 0 || mk.length == 0 || !IdentityCrypto.deviceIdFor(ik).equals(id)) {
            throw new IllegalArgumentException("QR code identity does not match its key");
        }
        try {
            IdentityCrypto.decodeEcPublicKey(ik);
            IdentityCrypto.decodeEcPublicKey(mk);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalArgumentException("QR code contains an invalid key");
        }
        return new QrIdentity(id, name.isEmpty() ? "Unknown device" : name, ik, mk);
    }
}
