package com.encrynx.app.security;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.spec.ECGenParameterSpec;

/**
 * Long-term device identity: an EC P-256 signing key generated inside the Android Keystore.
 * The private key never leaves the Keystore (hardware-backed where the phone supports it) and is
 * never written to SQLite.
 */
public final class IdentityManager {

    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "encrynx_identity_v1";

    private final byte[] publicKey;
    private final String deviceId;
    private final String deviceName;

    public IdentityManager(String deviceName) {
        this.deviceName = deviceName;
        try {
            KeyStore ks = loadKeyStore();
            if (!ks.containsAlias(ALIAS)) {
                generate();
            }
            Certificate cert = ks.getCertificate(ALIAS);
            publicKey = cert.getPublicKey().getEncoded();
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException("Android Keystore is unavailable on this device", e);
        }
        deviceId = IdentityCrypto.deviceIdFor(publicKey);
    }

    private static KeyStore loadKeyStore() throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance(KEYSTORE);
        ks.load(null);
        return ks;
    }

    private static void generate() throws GeneralSecurityException {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE);
        kpg.initialize(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build());
        kpg.generateKeyPair();
    }

    /** Signs data with the Keystore-held identity key (SHA256withECDSA). */
    public byte[] sign(byte[] data) throws GeneralSecurityException {
        try {
            PrivateKey key = (PrivateKey) loadKeyStore().getKey(ALIAS, null);
            Signature s = Signature.getInstance(IdentityCrypto.SIGNATURE_ALGORITHM);
            s.initSign(key);
            s.update(data);
            return s.sign();
        } catch (IOException e) {
            throw new GeneralSecurityException("Keystore unavailable", e);
        }
    }

    public byte[] publicKey() {
        return publicKey.clone();
    }

    public String deviceId() {
        return deviceId;
    }

    public String deviceName() {
        return deviceName;
    }

    public String fingerprint() {
        return IdentityCrypto.fingerprint(publicKey);
    }
}
