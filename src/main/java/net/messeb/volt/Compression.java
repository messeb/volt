package net.messeb.volt;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPOutputStream;

/** Response compression for {@link Volt#compression()}: negotiation, type filter, and gzip. */
final class Compression {
    static final int DEFAULT_MINIMUM_BYTES = 1024;

    private Compression() {
    }

    /**
     * Whether the {@code Accept-Encoding} field values accept gzip, parsed strictly per
     * RFC 9110 section 12.5.3. {@code gzip} or {@code x-gzip} with a non-zero weight
     * accepts; without one of them, {@code *} with a non-zero weight accepts. An explicit
     * {@code gzip;q=0} refuses even when {@code *} is present. A missing or malformed
     * field never accepts.
     */
    static boolean acceptsGzip(List<String> fieldValues) {
        if (fieldValues == null || fieldValues.isEmpty()) {
            return false;
        }
        int gzipWeight = -1;
        int anyWeight = -1;
        for (String field : fieldValues) {
            if (field == null) {
                return false;
            }
            int index = 0;
            int length = field.length();
            while (true) {
                index = skipListSeparators(field, index);
                if (index >= length) {
                    break;
                }
                int nameEnd = tokenEnd(field, index);
                if (nameEnd == index) {
                    return false;
                }
                String coding = field.substring(index, nameEnd).toLowerCase(Locale.ROOT);
                index = skipWhitespace(field, nameEnd);
                int weight = 1000;
                if (index < length && field.charAt(index) == ';') {
                    index = skipWhitespace(field, index + 1);
                    if (index + 1 >= length
                            || (field.charAt(index) != 'q' && field.charAt(index) != 'Q')
                            || field.charAt(index + 1) != '=') {
                        return false;
                    }
                    int valueStart = index + 2;
                    int valueEnd = valueStart;
                    while (valueEnd < length && (Character.isDigit(field.charAt(valueEnd))
                            || field.charAt(valueEnd) == '.')) {
                        valueEnd++;
                    }
                    weight = qvalue(field.substring(valueStart, valueEnd));
                    if (weight < 0) {
                        return false;
                    }
                    index = skipWhitespace(field, valueEnd);
                }
                if (index < length && field.charAt(index) != ',') {
                    return false;
                }
                if (coding.equals("gzip") || coding.equals("x-gzip")) {
                    gzipWeight = Math.max(gzipWeight, weight);
                } else if (coding.equals("*")) {
                    anyWeight = Math.max(anyWeight, weight);
                }
            }
        }
        return gzipWeight >= 0 ? gzipWeight > 0 : anyWeight > 0;
    }

    /**
     * Whether a body of {@code contentType} is worth compressing: text, JSON, XML,
     * JavaScript, and SVG. Missing, unknown, and already compressed types are not.
     */
    static boolean compressible(String contentType) {
        if (contentType == null) {
            return false;
        }
        int parameters = contentType.indexOf(';');
        String type = (parameters < 0 ? contentType : contentType.substring(0, parameters))
                .strip().toLowerCase(Locale.ROOT);
        if (type.startsWith("text/")) {
            return type.length() > "text/".length();
        }
        return switch (type) {
            case "application/json", "application/xml", "application/javascript", "image/svg+xml" -> true;
            default -> type.startsWith("application/")
                    && (type.endsWith("+json") || type.endsWith("+xml"));
        };
    }

    /** Whether one of the {@code Cache-Control} field values holds the {@code no-transform} directive. */
    static boolean noTransform(List<String> fieldValues) {
        if (fieldValues == null) {
            return false;
        }
        for (String field : fieldValues) {
            for (String directive : field.split(",")) {
                int equals = directive.indexOf('=');
                String name = (equals < 0 ? directive : directive.substring(0, equals)).strip();
                if (name.equalsIgnoreCase("no-transform")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether the {@code Vary} field values already cover {@code Accept-Encoding} (or are {@code *}). */
    static boolean varyCovers(List<String> fieldValues) {
        if (fieldValues == null) {
            return false;
        }
        for (String field : fieldValues) {
            for (String member : field.split(",")) {
                String name = member.strip();
                if (name.equals("*") || name.equalsIgnoreCase("Accept-Encoding")) {
                    return true;
                }
            }
        }
        return false;
    }

    static byte[] gzip(byte[] body) {
        var output = new ByteArrayOutputStream(Math.max(64, body.length / 2));
        try (var gzip = new GZIPOutputStream(output)) {
            gzip.write(body);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return output.toByteArray();
    }

    /** The weight of an RFC 9110 qvalue in thousandths, or {@code -1} if it is malformed. */
    private static int qvalue(String value) {
        if (value.isEmpty() || value.length() > 5) {
            return -1;
        }
        char first = value.charAt(0);
        if (first != '0' && first != '1') {
            return -1;
        }
        if (value.length() == 1) {
            return first == '1' ? 1000 : 0;
        }
        if (value.charAt(1) != '.') {
            return -1;
        }
        int weight = first == '1' ? 1000 : 0;
        int scale = 100;
        for (int index = 2; index < value.length(); index++) {
            char digit = value.charAt(index);
            if (digit < '0' || digit > '9' || first == '1' && digit != '0') {
                return -1;
            }
            weight += (digit - '0') * scale;
            scale /= 10;
        }
        return weight;
    }

    private static int tokenEnd(String value, int start) {
        int index = start;
        while (index < value.length()) {
            char character = value.charAt(index);
            boolean tchar = character <= 0x7f && (Character.isLetterOrDigit(character)
                    || "!#$%&'*+-.^_`|~".indexOf(character) >= 0);
            if (!tchar) {
                break;
            }
            index++;
        }
        return index;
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
