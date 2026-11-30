package com.encrynx.app.mesh;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Phase 1: mesh group chats and the battery policy. */
public class Phase1MeshTest {

    private static final String ME = "AAAAAAAAAAAAAAAA";
    private static final String BOB = "BBBBBBBBBBBBBBBB";
    private static final String CAT = "CCCCCCCCCCCCCCCC";
    private static final String EVE = "EEEEEEEEEEEEEEEE";

    // ------------------------------------------------------------------ groups

    @Test
    public void groupIdsAreWellFormedAndUnique() {
        String a = MeshGroups.newGroupId();
        String b = MeshGroups.newGroupId();
        assertTrue(MeshGroups.isValidGroupId(a));
        assertEquals(16, a.length());
        assertFalse(a.equals(b));
        assertFalse(MeshGroups.isValidGroupId(ME)); // a device ID is never a group ID
    }

    @Test
    public void groupPayloadRoundTrips() {
        MeshPayloads.GroupChat g = new MeshPayloads.GroupChat(MeshGroups.newGroupId(), "Trek team",
                Arrays.asList(ME, BOB, CAT), "msg-1", "Meet at the gate");
        MeshPayloads.GroupChat back = MeshPayloads.parseGroupChat(MeshPayloads.groupChat(g));
        assertEquals(g.groupId, back.groupId);
        assertEquals("Trek team", back.groupName);
        assertEquals(g.members, back.members);
        assertEquals("msg-1", back.messageId);
        assertEquals("Meet at the gate", back.text);
    }

    @Test
    public void membersListPutsCreatorFirstWithoutDuplicates() {
        List<String> m = MeshGroups.members(ME, Arrays.asList(BOB, BOB, ME, CAT));
        assertEquals(Arrays.asList(ME, BOB, CAT), m);
    }

    @Test
    public void groupSizeIsLimited() {
        try {
            MeshGroups.members(ME, Collections.<String>emptyList());
            fail("a group needs someone else");
        } catch (IllegalArgumentException expected) {
        }
        List<String> many = Arrays.asList("1111111111111111", "2222222222222222", "3333333333333333",
                "4444444444444444", "5555555555555555", "6666666666666666", "7777777777777777", "8888888888888888");
        try {
            MeshGroups.members(ME, many);
            fail("more than the maximum");
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void onlyMembersCanPostAndOnlyMembersAccept() {
        String id = MeshGroups.newGroupId();
        MeshPayloads.GroupChat g = new MeshPayloads.GroupChat(id, "G", Arrays.asList(ME, BOB), "m", "hi");
        assertNull(MeshGroups.rejectReason(g, BOB, ME, null));
        assertNotNull("outsider cannot post", MeshGroups.rejectReason(g, EVE, ME, null));
        assertNotNull("phone not in the group", MeshGroups.rejectReason(g, BOB, CAT, null));
    }

    @Test
    public void storedMembersWinOverWhatAMessageClaims() {
        String id = MeshGroups.newGroupId();
        // Eve, a member of nothing, claims a member list that includes herself.
        MeshPayloads.GroupChat forged = new MeshPayloads.GroupChat(id, "G", Arrays.asList(ME, BOB, EVE), "m", "hi");
        assertNull(MeshGroups.rejectReason(forged, EVE, ME, null));
        assertNotNull(MeshGroups.rejectReason(forged, EVE, ME, Arrays.asList(ME, BOB)));
    }

    @Test
    public void groupCopiesCannotBeReplayedAsDirectMessages() {
        MeshPacket header = MeshPacket.create(MeshPacket.TYPE_GROUP, BOB, ME, MeshPacket.newPacketId(), 1000L, new byte[0]);
        assertFalse(Arrays.equals(MeshCrypto.groupAad(header), MeshCrypto.dmAad(header)));
    }

    @Test
    public void groupPacketTypeDecodes() {
        MeshPacket p = MeshPacket.create(MeshPacket.TYPE_GROUP, BOB, ME, MeshPacket.newPacketId(),
                System.currentTimeMillis(), new byte[]{1, 2, 3}).withSignature(new byte[64]);
        assertEquals(MeshPacket.TYPE_GROUP, MeshPacket.decode(p.encode()).type);
    }

    // ------------------------------------------------------------------ battery

    @Test
    public void openAppRunsAtFullSpeed() {
        MeshPowerPolicy.Plan p = MeshPowerPolicy.plan(true, 1_000_000, 0);
        assertEquals(MeshPowerPolicy.Level.ACTIVE, p.level);
        assertEquals(MeshPowerPolicy.ScanMode.BALANCED, p.scanMode);
        assertFalse(p.dutyCycleScan);
        assertEquals(MeshPowerPolicy.ANNOUNCE_ACTIVE_MS, p.announceIntervalMs);
    }

    @Test
    public void backgroundStaysResponsiveRightAfterActivity() {
        long now = 1_000_000;
        MeshPowerPolicy.Plan p = MeshPowerPolicy.plan(false, now, now - 30_000);
        assertEquals(MeshPowerPolicy.Level.BACKGROUND_BUSY, p.level);
        assertEquals(MeshPowerPolicy.ScanMode.LOW_POWER, p.scanMode);
        assertFalse(p.dutyCycleScan);
    }

    @Test
    public void idleBackgroundSavesBattery() {
        long now = 10_000_000;
        MeshPowerPolicy.Plan p = MeshPowerPolicy.plan(false, now, now - MeshPowerPolicy.BUSY_WINDOW_MS - 1);
        assertEquals(MeshPowerPolicy.Level.BACKGROUND_IDLE, p.level);
        assertTrue(p.dutyCycleScan);
        assertEquals(MeshPowerPolicy.ANNOUNCE_IDLE_MS, p.announceIntervalMs);
        // Scanner is on for a third of each cycle.
        assertTrue(MeshPowerPolicy.scanOnInCycle(0, 0));
        assertTrue(MeshPowerPolicy.scanOnInCycle(MeshPowerPolicy.SCAN_ON_MS - 1, 0));
        assertFalse(MeshPowerPolicy.scanOnInCycle(MeshPowerPolicy.SCAN_ON_MS, 0));
        assertTrue(MeshPowerPolicy.scanOnInCycle(MeshPowerPolicy.SCAN_ON_MS + MeshPowerPolicy.SCAN_OFF_MS, 0));
    }

    @Test
    public void noAnnouncementsWithoutLinks() {
        assertFalse(MeshPowerPolicy.shouldAnnounce(0));
        assertTrue(MeshPowerPolicy.shouldAnnounce(1));
    }
}
