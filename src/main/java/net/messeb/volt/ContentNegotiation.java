package net.messeb.volt;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** {@code Accept} negotiation for {@link Context#accepts(String...)}, per RFC 9110 section 12.5.1. */
final class ContentNegotiation {
    private ContentNegotiation() {
    }

    /**
     * The offered type the {@code Accept} field values prefer, or {@code null} when none is
     * acceptable. A missing field accepts the first offer. For each offer the most specific
     * matching range sets its weight; offers then rank by weight, specificity, the range's
     * position in the field, and the offer order. Invalid members are skipped.
     *
     * @param fieldValues the {@code Accept} field values, or {@code null} if there are none
     * @param offers lower-case {@code type/subtype} pairs, already validated
     * @return the index into {@code offers}, or {@code -1}
     */
    static int preferred(List<String> fieldValues, List<String[]> offers) {
        if (fieldValues == null || fieldValues.isEmpty()) {
            return 0;
        }
        int count = offers.size();
        int[] weight = new int[count];
        int[] specificity = new int[count];
        int[] position = new int[count];
        Arrays.fill(specificity, -1);
        int member = 0;
        for (String field : fieldValues) {
            if (field == null) {
                continue;
            }
            int index = 0;
            int length = field.length();
            while (true) {
                index = skipListSeparators(field, index);
                if (index >= length) {
                    break;
                }
                int memberEnd = memberEnd(field, index);
                Range range = parse(field, index, memberEnd);
                index = memberEnd;
                if (range == null) {
                    continue;
                }
                for (int offer = 0; offer < count; offer++) {
                    int matched = range.specificity(offers.get(offer));
                    if (matched > specificity[offer]
                            || matched == specificity[offer] && range.weight > weight[offer]) {
                        specificity[offer] = matched;
                        weight[offer] = range.weight;
                        position[offer] = member;
                    }
                }
                member++;
            }
        }
        int best = -1;
        for (int offer = 0; offer < count; offer++) {
            if (specificity[offer] < 0 || weight[offer] == 0) {
                continue;
            }
            if (best < 0 || weight[offer] > weight[best]
                    || weight[offer] == weight[best] && (specificity[offer] > specificity[best]
                    || specificity[offer] == specificity[best] && position[offer] < position[best])) {
                best = offer;
            }
        }
        return best;
    }

    /** Lower-case {@code [type, subtype]} if {@code value} is a concrete media type, else {@code null}. */
    static String[] concreteType(String value) {
        int slash = value.indexOf('/');
        if (slash <= 0 || tokenEnd(value, 0) != slash
                || slash + 1 >= value.length() || tokenEnd(value, slash + 1) != value.length()) {
            return null;
        }
        String type = value.substring(0, slash).toLowerCase(Locale.ROOT);
        String subtype = value.substring(slash + 1).toLowerCase(Locale.ROOT);
        if (type.equals("*") || subtype.equals("*")) {
            return null;
        }
        return new String[] {type, subtype};
    }

    /** Whether the {@code Vary} field values already cover {@code name} (or are {@code *}). */
    static boolean varyCovers(List<String> fieldValues, String name) {
        if (fieldValues == null) {
            return false;
        }
        for (String field : fieldValues) {
            for (String member : field.split(",")) {
                String value = member.strip();
                if (value.equals("*") || value.equalsIgnoreCase(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private record Range(String type, String subtype, boolean parameters, int weight) {
        /** 2 for an exact match, 1 for a {@code type/*} range, 0 for the any-type range, -1 for no match. */
        int specificity(String[] offer) {
            if (parameters) {
                return -1;
            }
            if (type.equals("*")) {
                return 0;
            }
            if (!type.equals(offer[0])) {
                return -1;
            }
            if (subtype.equals("*")) {
                return 1;
            }
            return subtype.equals(offer[1]) ? 2 : -1;
        }
    }

    /** Parses one list member in {@code [start, end)}, or returns {@code null} if it is invalid. */
    private static Range parse(String field, int start, int end) {
        int typeEnd = tokenEnd(field, start);
        if (typeEnd == start || typeEnd >= end || field.charAt(typeEnd) != '/') {
            return null;
        }
        int subtypeEnd = tokenEnd(field, typeEnd + 1);
        if (subtypeEnd == typeEnd + 1 || subtypeEnd > end) {
            return null;
        }
        String type = field.substring(start, typeEnd).toLowerCase(Locale.ROOT);
        String subtype = field.substring(typeEnd + 1, subtypeEnd).toLowerCase(Locale.ROOT);
        if (type.equals("*") && !subtype.equals("*")) {
            return null;
        }
        boolean parameters = false;
        int weight = 1000;
        int index = skipWhitespace(field, subtypeEnd);
        while (index < end) {
            if (field.charAt(index) != ';') {
                return null;
            }
            index = skipWhitespace(field, index + 1);
            int nameEnd = tokenEnd(field, index);
            if (nameEnd == index || nameEnd >= end || field.charAt(nameEnd) != '=') {
                return null;
            }
            boolean q = nameEnd - index == 1 && (field.charAt(index) == 'q' || field.charAt(index) == 'Q');
            int valueStart = nameEnd + 1;
            int valueEnd;
            if (valueStart < end && field.charAt(valueStart) == '"') {
                valueEnd = quotedStringEnd(field, valueStart, end);
                if (valueEnd < 0 || q) {
                    return null;
                }
            } else {
                valueEnd = tokenEnd(field, valueStart);
                if (valueEnd == valueStart || valueEnd > end) {
                    return null;
                }
            }
            if (q) {
                weight = qvalue(field.substring(valueStart, valueEnd));
                if (weight < 0) {
                    return null;
                }
                // Parameters after the weight are accept extensions; they do not narrow the range.
                index = skipWhitespace(field, valueEnd);
                while (index < end && field.charAt(index) == ';') {
                    int extensionEnd = skipExtension(field, index, end);
                    if (extensionEnd < 0) {
                        return null;
                    }
                    index = skipWhitespace(field, extensionEnd);
                }
                return index == end ? new Range(type, subtype, parameters, weight) : null;
            }
            parameters = true;
            index = skipWhitespace(field, valueEnd);
        }
        return new Range(type, subtype, parameters, weight);
    }

    private static int skipExtension(String field, int index, int end) {
        index = skipWhitespace(field, index + 1);
        int nameEnd = tokenEnd(field, index);
        if (nameEnd == index || nameEnd > end) {
            return -1;
        }
        if (nameEnd == end || field.charAt(nameEnd) != '=') {
            return nameEnd;
        }
        int valueStart = nameEnd + 1;
        if (valueStart < end && field.charAt(valueStart) == '"') {
            return quotedStringEnd(field, valueStart, end);
        }
        int valueEnd = tokenEnd(field, valueStart);
        return valueEnd == valueStart || valueEnd > end ? -1 : valueEnd;
    }

    /** The end of the list member starting at {@code start}: the next comma outside a quoted string. */
    private static int memberEnd(String field, int start) {
        boolean quoted = false;
        int index = start;
        while (index < field.length()) {
            char character = field.charAt(index);
            if (quoted && character == '\\') {
                index += 2;
                continue;
            }
            if (character == '"') {
                quoted = !quoted;
            } else if (character == ',' && !quoted) {
                break;
            }
            index++;
        }
        int end = Math.min(index, field.length());
        while (end > start && (field.charAt(end - 1) == ' ' || field.charAt(end - 1) == '\t')) {
            end--;
        }
        return end;
    }

    /** The index after the closing quote of the quoted string at {@code start}, or {@code -1}. */
    private static int quotedStringEnd(String field, int start, int end) {
        int index = start + 1;
        while (index < end) {
            char character = field.charAt(index);
            if (character == '"') {
                return index + 1;
            }
            if (character == '\\') {
                index++;
                if (index >= end) {
                    return -1;
                }
                character = field.charAt(index);
                if (character != '\t' && (character < 0x20 || character == 0x7f || character > 0xff)) {
                    return -1;
                }
            } else if (character != '\t' && (character < 0x20 || character == 0x7f || character > 0xff)) {
                return -1;
            }
            index++;
        }
        return -1;
    }

    /** The weight of an RFC 9110 qvalue in thousandths, or {@code -1} if it is malformed. */
    static int qvalue(String value) {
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

    static int tokenEnd(String value, int start) {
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
