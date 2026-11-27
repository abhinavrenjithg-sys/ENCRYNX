package com.encrynx.app.security;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * At-rest protection for message text stored in SQLite. Uses an AES-256-GCM key that lives in the
 * Android Keystore, so the Message table holds only ciphertext + nonce (as the report requires).
 */
public final class LocalVault {

    /** Ciphertext plus the IV/nonce chosen by the Keystore. */
    public static final class Sealed {
        public final byte[] ciphertext;
        public final byte[] nonce;

        Sealed(byte[] ciphertext, byte[] nonce) {
            this.ciphertext = ciphertext;
            this.nonce = nonce;
        }
    }

    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "encrynx_storage_v1";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    private SecretKey cachedKey;

    private synchronized SecretKey key() throws GeneralSecurityException {
        if (cachedKey != null) {
            return cachedKey;
        }
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE);
            ks.load(null);
            if (ks.containsAlias(ALIAS)) {
                cachedKey = (SecretKey) ks.getKey(ALIAS, null);
            } else {
                KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
                kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build());
                cachedKey = kg.generateKey();
            }
            return cachedKey;
        } catch (IOException e) {
            throw new GeneralSecurityException("Keystore unavailable", e);
        }
    }

    /** @param associatedData bound to the ciphertext (the message ID), so rows cannot be swapped. */
    public Sealed seal(byte[] plaintext, byte[] associatedData) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance(TRANSFORMATION);
        c.init(Cipher.ENCRYPT_MODE, key()); // Keystore generates a random IV
        c.updateAAD(associatedData);
        byte[] ct = c.doFinal(plaintext);
        return new Sealed(ct, c.getIV());
    }

    public byte[] open(byte[] ciphertext, byte[] nonce, byte[] associatedData) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance(TRANSFORMATION);
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, nonce));
        c.updateAAD(associatedData);
        return c.doFinal(ciphertext);
    }
}
