package net.messeb.volt;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/** Entity tags for {@link Volt#etags()}: generation, validation, and {@code If-None-Match} matching. */
final class ETags {
    private static final int HASH_BYTES = 16;

    private ETags() {
    }

    /**
     * A weak tag for {@code body}: its length in hex and the first 128 bits of its
     * SHA-256 digest in unpadded base64url: {@code W/"<length>-<hash>"}.
     */
    static String weak(byte[] body) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
        byte[] hash = Arrays.copyOf(digest.digest(body), HASH_BYTES);
        return "W/\"" + Integer.toHexString(body.length) + "-"
                + Base64.getUrlEncoder().withoutPadding().encodeToString(hash) + "\"";
    }

    /** Whether {@code value} is a single entity-tag as defined by RFC 9110 section 8.8.3. */
    static boolean valid(String value) {
        if (value == null) {
            return false;
        }
        int end = tagEnd(value, 0);
        return end == value.length();
    }

    /**
     * Whether the {@code If-None-Match} field values match {@code etag} by weak comparison
     * (RFC 9110 section 13.1.2). A missing or malformed field never matches.
     */
    static boolean noneMatchHits(List<String> fieldValues, String etag) {
        if (fieldValues == null || fieldValues.isEmpty() || !valid(etag)) {
            return false;
        }
        String opaque = opaque(etag);
        if (fieldValues.size() == 1 && fieldValues.get(0).strip().equals("*")) {
            return true;
        }
        boolean hit = false;
        boolean any = false;
        for (String field : fieldValues) {
            int index = 0;
            int length = field.length();
            while (true) {
                index = skipListSeparators(field, index);
                if (index >= length) {
                    break;
                }
                int end = tagEnd(field, index);
                if (end < 0) {
                    return false;
                }
                any = true;
                if (opaque(field.substring(index, end)).equals(opaque)) {
                    hit = true;
                }
                index = skipWhitespace(field, end);
                if (index < length && field.charAt(index) != ',') {
                    return false;
                }
            }
        }
        return any && hit;
    }

    private static String opaque(String tag) {
        return tag.startsWith("W/") ? tag.substring(2) : tag;
    }

    /** The index after the entity-tag starting at {@code start}, or {@code -1} if there is none. */
    private static int tagEnd(String value, int start) {
        int index = start;
        if (value.startsWith("W/", index)) {
            index += 2;
        }
        if (index >= value.length() || value.charAt(index) != '"') {
            return -1;
        }
        index++;
        while (index < value.length()) {
            char character = value.charAt(index);
            if (character == '"') {
                return index + 1;
            }
            boolean etagc = character == 0x21 || character >= 0x23 && character <= 0x7e
                    || character >= 0x80 && character <= 0xff;
            if (!etagc) {
                return -1;
            }
            index++;
        }
        return -1;
    }

    private static int skipListSeparators(String value, int index) {
        while (index < value.length()) {
            char character = value.charAt(index);
            if (character != ',' && character != ' ' && character != '\t') {
                break;
            }
            index++;
        }
        return index;
    }

    private static int skipWhitespace(String value, int index) {
        while (index < value.length() && (value.charAt(index) == ' ' || value.charAt(index) == '\t')) {
            index++;
        }
        return index;
    }
}
