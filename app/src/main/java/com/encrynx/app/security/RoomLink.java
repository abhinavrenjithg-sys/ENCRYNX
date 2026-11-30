package com.encrynx.app.security;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Links and QR codes for 4-digit rooms. Pure Java so it can be unit-tested.
 *
 * <ul>
 *   <li>{@code encrynx://room/1234}: opens the app directly.</li>
 *   <li>{@code https://encrynx.netlify.app/room#1234}: clickable in every chat app.</li>
 * </ul>
 *
 * <p>A room code is a shared secret: anyone with the link can read the room.</p>
 */
public final class RoomLink {

    public static final String SCHEME_PREFIX = "encrynx://room/";
    public static final String WEB_PREFIX = "https://encrynx.netlify.app/room#";

    private static final Pattern FIND = Pattern.compile(
            "(?:encrynx://room/|https://encrynx\\.netlify\\.app/room#)(\\d{4})(?!\\d)");
    private static final Pattern BARE = Pattern.compile("^\\s*(\\d{4})\\s*$");

    private RoomLink() {
    }

    public static String appLink(String code) {
        return SCHEME_PREFIX + code;
    }

    public static String webLink(String code) {
        return WEB_PREFIX + code;
    }

    public static String shareText(String code) {
        return "Join my ENCRYNX room " + code + ": " + webLink(code)
                + "\nOr open ENCRYNX → Join room → paste this link or enter " + code + "."
                + "\nDirect app link: " + appLink(code);
    }

    /** @return the room code in a room link or a bare 4-digit code, or null if there is none. */
    public static String extract(String text) {
        if (text == null) return null;
        Matcher m = FIND.matcher(text);
        if (m.find()) return m.group(1);
        Matcher b = BARE.matcher(text);
        return b.find() ? b.group(1) : null;
    }
}
