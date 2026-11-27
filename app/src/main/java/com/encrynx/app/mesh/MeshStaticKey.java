package com.encrynx.app.mesh;

import android.content.Context;
import android.content.SharedPreferences;

import com.encrynx.app.security.Codec;
import com.encrynx.app.security.LocalVault;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;

/**
 * This phone's static EC P-256 key for receiving end-to-end encrypted mesh DMs.
 *
 * Android Keystore supports ECDH only on Android 12+, and the app targets Android 8+, so the key
 * is generated in software and its private part is stored sealed with the Keystore-backed
 * {@link LocalVault} AES-GCM key. It is never written in plaintext and never shown.
 */
public final class MeshStaticKey {

    private static final String PREFS = "encrynx_mesh_key";
    private static final byte[] AAD = Codec.utf8("ENCRYNX mesh static key v1");

    private final PrivateKey privateKey;
    private final byte[] publicKey;

    private MeshStaticKey(PrivateKey privateKey, byte[] publicKey) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
    }

    public static MeshStaticKey loadOrCreate(Context context, LocalVault vault) throws GeneralSecurityException {
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String ct = sp.getString("priv_ct", null);
        String iv = sp.getString("priv_iv", null);
        String pub = sp.getString("pub", null);
        if (ct != null && iv != null && pub != null) {
            byte[] pkcs8 = vault.open(Codec.unb64(ct), Codec.unb64(iv), AAD);
            PrivateKey priv = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
            java.util.Arrays.fill(pkcs8, (byte) 0);
            return new MeshStaticKey(priv, Codec.unb64(pub));
        }
        KeyPair kp = MeshCrypto.generateStaticKey();
        LocalVault.Sealed sealed = vault.seal(kp.getPrivate().getEncoded(), AAD);
        sp.edit()
                .putString("priv_ct", Codec.b64(sealed.ciphertext))
                .putString("priv_iv", Codec.b64(sealed.nonce))
                .putString("pub", Codec.b64(kp.getPublic().getEncoded()))
                .apply();
        return new MeshStaticKey(kp.getPrivate(), kp.getPublic().getEncoded());
    }

    public PrivateKey privateKey() {
        return privateKey;
    }

    public byte[] publicKey() {
        return publicKey.clone();
    }
}
