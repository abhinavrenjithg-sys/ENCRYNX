package com.encrynx.app.security;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Base64;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Small encoding / hashing helpers. Pure Java (no Android imports) so it can be unit tested on the JVM.
 */
public final class Codec {

    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final String ISO_PATTERN = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'";

    private Codec() {
    }

    public static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    public static String fromUtf8(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    public static String hex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    /** @throws IllegalArgumentException if the text is not an even-length hex string. */
    public static byte[] unhex(String s) {
        if (s == null || (s.length() & 1) != 0) {
            throw new IllegalArgumentException("Invalid hex");
        }
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(s.charAt(i * 2), 16);
            int lo = Character.digit(s.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalArgumentException("Invalid hex");
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    public static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    /** @throws IllegalArgumentException if the input is not valid Base64. */
    public static byte[] unb64(String s) {
        return Base64.getDecoder().decode(s);
    }

    /** SHA-256 over the plain concatenation of the parts. */
    public static byte[] sha256(byte[]... parts) {
        MessageDigest md = sha256Digest();
        for (byte[] p : parts) {
            if (p != null) {
                md.update(p);
            }
        }
        return md.digest();
    }

    /**
     * SHA-256 over length-prefixed parts, so that ("ab","c") and ("a","bc") never collide.
     * A null part is encoded as length -1.
     */
    public static byte[] sha256Framed(byte[]... parts) {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            int len = p == null ? -1 : p.length;
            buf.write(ByteBuffer.allocate(4).putInt(len).array(), 0, 4);
            if (p != null) {
                buf.write(p, 0, p.length);
            }
        }
        return sha256Digest().digest(buf.toByteArray());
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Current time as an ISO-8601 UTC timestamp, used consistently across all tables. */
    public static String nowIso() {
        return formatIso(new Date());
    }

    public static String formatIso(Date d) {
        SimpleDateFormat f = new SimpleDateFormat(ISO_PATTERN, Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(d);
    }

    /** @return the parsed date, or null if the text is not a valid ENCRYNX timestamp. */
    public static Date parseIso(String s) {
        if (s == null) {
            return null;
        }
        SimpleDateFormat f = new SimpleDateFormat(ISO_PATTERN, Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        f.setLenient(false);
        try {
            return f.parse(s);
        } catch (ParseException e) {
            return null;
        }
    }
}
