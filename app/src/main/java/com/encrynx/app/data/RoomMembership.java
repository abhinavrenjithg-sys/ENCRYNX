package com.encrynx.app.data;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Which 4-digit code rooms this phone has joined (Phase 1). */
public final class RoomMembership {

    private static final String PREFS = "encrynx_rooms";
    private static final String KEY = "joined";

    private final SharedPreferences prefs;
    private final EncrynxRepository repo;

    public RoomMembership(Context context, EncrynxRepository repo) {
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.repo = repo;
    }

    /** Joins a room; its messages are stored under conversation "ROOM" + code. */
    public synchronized void join(String code) {
        String id = Models.ROOM_PREFIX + code;
        if (!Models.isRoomId(id)) {
            throw new IllegalArgumentException("Enter a 4-digit code.");
        }
        repo.upsertDevice(id, "Room " + code, null); // keeps the Message receiver foreign key
        Set<String> s = new HashSet<>(prefs.getStringSet(KEY, Collections.<String>emptySet()));
        s.add(code);
        prefs.edit().putStringSet(KEY, s).apply();
    }

    public synchronized void leave(String code) {
        Set<String> s = new HashSet<>(prefs.getStringSet(KEY, Collections.<String>emptySet()));
        s.remove(code);
        prefs.edit().putStringSet(KEY, s).apply();
    }

    public synchronized boolean isJoined(String code) {
        return prefs.getStringSet(KEY, Collections.<String>emptySet()).contains(code);
    }

    public synchronized List<String> joined() {
        List<String> out = new ArrayList<>(prefs.getStringSet(KEY, Collections.<String>emptySet()));
        Collections.sort(out);
        return out;
    }
}
