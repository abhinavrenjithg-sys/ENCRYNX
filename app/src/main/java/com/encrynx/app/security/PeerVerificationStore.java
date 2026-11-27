package com.encrynx.app.security;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Remembers which peers the user has verified by comparing fingerprints in person.
 * The stored value is the fingerprint that was verified, so a changed key is never shown as verified.
 */
public final class PeerVerificationStore {

    private final SharedPreferences prefs;

    public PeerVerificationStore(Context context) {
        prefs = context.getSharedPreferences("encrynx_verified_peers", Context.MODE_PRIVATE);
    }

    public boolean isVerified(String deviceId, byte[] publicKey) {
        if (deviceId == null || publicKey == null) {
            return false;
        }
        String stored = prefs.getString(deviceId, null);
        return stored != null && stored.equals(IdentityCrypto.fingerprint(publicKey));
    }

    public void setVerified(String deviceId, byte[] publicKey, boolean verified) {
        SharedPreferences.Editor e = prefs.edit();
        if (verified) {
            e.putString(deviceId, IdentityCrypto.fingerprint(publicKey));
        } else {
            e.remove(deviceId);
        }
        e.apply();
    }
}
