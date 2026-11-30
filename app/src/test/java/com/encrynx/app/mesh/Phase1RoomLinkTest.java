package com.encrynx.app.mesh;

import com.encrynx.app.data.Models;
import com.encrynx.app.security.InviteLink;

import org.junit.Test;

import java.security.GeneralSecurityException;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Phase 1: invite links and 4-digit code rooms. */
public class Phase1RoomLinkTest {

    private static final String CARD = "ENCRYNX1|0B7DB41F41D9320A|samsung SM-S911B|MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE|AAAA";

    // ------------------------------------------------------------------ invite links

    @Test
    public void bothLinkFormsRoundTrip() {
        assertEquals(CARD, InviteLink.extract(InviteLink.appLink(CARD)));
        assertEquals(CARD, InviteLink.extract(InviteLink.webLink(CARD)));
    }

    @Test
    public void linkIsFoundInsideAPastedMessage() {
        String msg = InviteLink.shareText("Abhinav's phone", CARD);
        assertTrue(msg.contains("https://encrynx.netlify.app/join#"));
        assertEquals(CARD, InviteLink.extract("Forwarded:\n" + msg + "\nthanks"));
    }

    @Test
    public void otherTextIsNotAnInvite() {
        for (String bad : new String[]{null, "", "hello", "https://example.com/join#abcdefghijklmnopqrstuvwxyz"}) {
            try {
                InviteLink.extract(bad);
                fail("should reject: " + bad);
            } catch (IllegalArgumentException expected) {
            }
        }
    }

    // ------------------------------------------------------------------ rooms

    @Test
    public void codesAreFourDigits() {
        for (int i = 0; i < 200; i++) {
            String c = MeshRooms.newCode();
            assertTrue(c, MeshRooms.isValidCode(c));
            assertFalse(c.startsWith("0"));
        }
        assertFalse(MeshRooms.isValidCode("123"));
        assertFalse(MeshRooms.isValidCode("12345"));
        assertFalse(MeshRooms.isValidCode("12a4"));
        assertEquals("ROOM4821", MeshRooms.conversationId("4821"));
        assertTrue(Models.isRoomId("ROOM4821"));
        assertFalse(Models.isRoomId("ROOM48"));
        assertFalse(Models.isGroupId("ROOM4821"));
    }

    private static MeshPacket header() {
        return MeshPacket.create(MeshPacket.TYPE_ROOM, "BBBBBBBBBBBBBBBB", MeshPacket.BROADCAST_ID,
                MeshPacket.newPacketId(), 1_000L, new byte[0]);
    }

    @Test
    public void sameCodeDecryptsAndTagsMatch() throws GeneralSecurityException {
        byte[] aad = MeshRooms.aad(header());
        byte[] msg = "see you at the gate".getBytes();
        byte[] sealed = MeshRooms.seal("4821", msg, aad);
        assertArrayEquals(MeshRooms.tag("4821"), MeshRooms.tagOf(sealed));
        assertArrayEquals(msg, MeshRooms.open("4821", sealed, aad));
        assertFalse(Arrays.equals(MeshRooms.tag("4821"), MeshRooms.tag("4822")));
    }

    @Test
    public void wrongCodeOrTamperingIsRejected() throws GeneralSecurityException {
        byte[] aad = MeshRooms.aad(header());
        byte[] sealed = MeshRooms.seal("4821", "hi".getBytes(), aad);
        try {
            MeshRooms.open("1234", sealed, aad);
            fail("wrong code");
        } catch (GeneralSecurityException expected) {
        }
        sealed[sealed.length - 1] ^= 1;
        try {
            MeshRooms.open("4821", sealed, aad);
            fail("tampered");
        } catch (GeneralSecurityException expected) {
        }
        assertNull(MeshRooms.tagOf(new byte[5]));
    }

    @Test
    public void roomPacketTypeDecodes() {
        MeshPacket p = header().withSignature(new byte[64]);
        assertEquals(MeshPacket.TYPE_ROOM, MeshPacket.decode(p.encode()).type);
    }
}
