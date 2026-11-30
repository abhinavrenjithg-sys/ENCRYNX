package com.encrynx.app.security;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Invite links (Phase 1): the same identity card as the QR code, packed into a link that can be
 * sent over WhatsApp, SMS or e-mail. Pure Java so it can be unit-tested.
 *
 * <p>Two forms are produced and accepted:</p>
 * <ul>
 *   <li>{@code encrynx://join/<card>} — opens the app directly when tapped.</li>
 *   <li>{@code https://encrynx.netlify.app/join#<card>} — clickable in every chat app; the part
 *       after {@code #} is never sent to the web server.</li>
 * </ul>
 *
 * <p>A link only says which keys belong to which phone. Because it was not exchanged in person, a
 * peer added from a link starts as <b>not verified</b>; users should still compare fingerprints.</p>
 */
public final class InviteLink {

    public static final String SCHEME_PREFIX = "encrynx://join/";
    public static final String WEB_PREFIX = "https://encrynx.netlify.app/join#";

    private static final Pattern FIND = Pattern.compile(
            "(?:encrynx://join/|https://encrynx\\.netlify\\.app/join#)([A-Za-z0-9_-]{20,2000})");

    private InviteLink() {
    }

    private static String card(String qrPayload) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(qrPayload.getBytes(StandardCharsets.UTF_8));
    }

    public static String appLink(String qrPayload) {
        return SCHEME_PREFIX + card(qrPayload);
    }

    public static String webLink(String qrPayload) {
        return WEB_PREFIX + card(qrPayload);
    }

    /** Message text to share: a friendly line plus both links. */
    public static String shareText(String name, String qrPayload) {
        return "Chat with me privately on ENCRYNX (works offline over Bluetooth): " + webLink(qrPayload)
                + "\n\nIf the link opens in a browser, open ENCRYNX → Connect with QR code → Paste invite link."
                + "\nDirect app link: " + appLink(qrPayload)
                + "\n— " + name;
    }

    /**
     * Finds an invite link anywhere in some text (a tapped link, or a whole pasted message).
     *
     * @return the identity card in QR format (to be checked with {@link QrIdentity#parse})
     * @throws IllegalArgumentException if no invite link is found
     */
    public static String extract(String text) {
        if (text == null) {
            throw new IllegalArgumentException("No ENCRYNX invite link found.");
        }
        Matcher m = FIND.matcher(text);
        if (!m.find()) {
            throw new IllegalArgumentException("No ENCRYNX invite link found.");
        }
        try {
            return new String(Base64.getUrlDecoder().decode(m.group(1)), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("This invite link is damaged.");
        }
    }
}
