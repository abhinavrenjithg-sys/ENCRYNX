package com.encrynx.app.security;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;

public class QrIdentityTest {

    private static byte[] newKey() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        return kpg.generateKeyPair().getPublic().getEncoded();
    }

    @Test
    public void roundTrips() throws Exception {
        byte[] ik = newKey();
        byte[] mk = newKey();
        String id = IdentityCrypto.deviceIdFor(ik);
        QrIdentity q = QrIdentity.parse(new QrIdentity(id, "Abhinav's Pixel", ik, mk).encode());
        assertEquals(id, q.deviceId);
        assertEquals("Abhinav's Pixel", q.name);
        assertArrayEquals(ik, q.identityKey);
        assertArrayEquals(mk, q.meshKey);
    }

    @Test
    public void fitsInAQrCode() throws Exception {
        byte[] ik = newKey();
        String text = new QrIdentity(IdentityCrypto.deviceIdFor(ik), "A very long phone name for testing only",
                ik, newKey()).encode();
        // Comfortably below QR capacity (2953 bytes at level L, ~1273 at level H).
        org.junit.Assert.assertTrue(text.length() < 500);
    }

    @Test
    public void rejectsIdThatDoesNotMatchKey() throws Exception {
        byte[] ik = newKey();
        String forged = new QrIdentity("AAAABBBBCCCCDDDD", "Fake", ik, newKey()).encode();
        try {
            QrIdentity.parse(forged);
            fail("accepted forged identity");
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void rejectsOtherQrCodes() {
        for (String s : new String[]{null, "", "https://example.com", "ENCRYNX1|a|b", "ENCRYNX1|x|y|z|w"}) {
            try {
                QrIdentity.parse(s);
                fail("accepted " + s);
            } catch (IllegalArgumentException expected) {
            }
        }
    }
}
