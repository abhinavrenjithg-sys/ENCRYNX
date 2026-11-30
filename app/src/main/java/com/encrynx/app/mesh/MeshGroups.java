package com.encrynx.app.mesh;

import com.encrynx.app.data.Models;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Rules for mesh group chats (Phase 1). Pure Java so they can be unit-tested.
 *
 * <p>A group is a name plus a fixed list of member device IDs. Each message is encrypted
 * separately to every member with that member's mesh key (the same end-to-end encryption as a
 * direct message), so relaying phones and non-members only ever see ciphertext. A phone accepts a
 * group message only if both the sender and this phone are members.</p>
 */
public final class MeshGroups {

    /** Including the creator. Small groups keep the per-member fan-out cheap on BLE. */
    public static final int MAX_MEMBERS = 8;
    public static final int MAX_NAME_CHARS = 40;

    private static final SecureRandom RANDOM = new SecureRandom();

    private MeshGroups() {
    }

    /** New random group ID: "GRP" + 13 hex digits (16 characters, like a device ID). */
    public static String newGroupId() {
        long v = RANDOM.nextLong() & 0xFFFFFFFFFFFFFL; // 52 bits
        return Models.GROUP_PREFIX + String.format(Locale.US, "%013X", v);
    }

    public static boolean isValidGroupId(String id) {
        return id != null && id.length() == 16 && id.startsWith(Models.GROUP_PREFIX)
                && id.substring(3).matches("[0-9A-F]{13}");
    }

    public static boolean isValidDeviceId(String id) {
        return id != null && id.matches("[0-9A-F]{16}");
    }

    /** Cleans a group name typed by the user (or received). */
    public static String cleanName(String name) {
        String n = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (n.isEmpty()) {
            n = "Group";
        }
        return n.length() > MAX_NAME_CHARS ? n.substring(0, MAX_NAME_CHARS) : n;
    }

    /**
     * Builds the member list for a new group: the creator first, then the chosen people, without
     * duplicates.
     *
     * @throws IllegalArgumentException if fewer than one other person or more than the maximum
     */
    public static List<String> members(String creatorId, List<String> chosen) {
        Set<String> out = new LinkedHashSet<>();
        out.add(creatorId);
        for (String id : chosen) {
            if (!isValidDeviceId(id)) {
                throw new IllegalArgumentException("Invalid member ID");
            }
            out.add(id);
        }
        if (out.size() < 2) {
            throw new IllegalArgumentException("Choose at least one other person");
        }
        if (out.size() > MAX_MEMBERS) {
            throw new IllegalArgumentException("A group can have at most " + MAX_MEMBERS + " members");
        }
        return new ArrayList<>(out);
    }

    /**
     * Checks a received group message.
     *
     * @param knownMembers the stored member list if this phone already knows the group, else null
     *                     (then the members announced in the message are used)
     * @return null if acceptable, otherwise the reason it must be rejected
     */
    public static String rejectReason(MeshPayloads.GroupChat g, String senderId, String localId,
                                      List<String> knownMembers) {
        if (!isValidGroupId(g.groupId)) {
            return "invalid group id";
        }
        List<String> members = knownMembers != null ? knownMembers : g.members;
        if (members.size() < 2 || members.size() > MAX_MEMBERS) {
            return "invalid member count";
        }
        for (String m : members) {
            if (!isValidDeviceId(m)) {
                return "invalid member id";
            }
        }
        if (!members.contains(senderId)) {
            return "sender is not a member of the group";
        }
        if (!members.contains(localId)) {
            return "this phone is not a member of the group";
        }
        return null;
    }
}
