package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.exception.ApiException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reads the JSON bodies of "Sổ làm thêm" loosely (like QuestController), so a wrong value is answered on its own field
 * instead of the generic "Dữ liệu gửi lên không đúng định dạng", and collects every problem of a form before answering
 * (contract §6: all problems at once). Unknown fields, a {@code userId} among them, are ignored: the member is always
 * the signed-in one.
 */
final class WorkInput {

    /** WMSG-03. */
    static final String INVALID = "Thông tin chưa hợp lệ.";

    private WorkInput() {
    }

    /** True when the body has the field with a value other than null. */
    static boolean has(JsonNode body, String field) {
        JsonNode node = body == null ? null : body.get(field);
        return node != null && !node.isNull();
    }

    /** The text of the field; null when missing or null; a non-text value is a problem of the field. */
    static String text(JsonNode body, String field, Problems problems, String invalid) {
        if (!has(body, field)) {
            return null;
        }
        JsonNode node = body.get(field);
        if (!node.isTextual()) {
            problems.add(field, invalid);
            return null;
        }
        return node.asText();
    }

    /**
     * A whole number (JSON integer, or its digits as text); null when missing or null. Anything else (a fraction, a
     * word, a number too big for an int) is a problem of the field.
     */
    static Integer integer(JsonNode body, String field, Problems problems, String invalid) {
        Long value = longValue(body, field, problems, invalid);
        if (value == null) {
            return null;
        }
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            problems.add(field, invalid);
            return null;
        }
        return value.intValue();
    }

    static Long longValue(JsonNode body, String field, Problems problems, String invalid) {
        if (!has(body, field)) {
            return null;
        }
        JsonNode node = body.get(field);
        if (node.isIntegralNumber() && node.canConvertToLong()) {
            return node.asLong();
        }
        if (node.isTextual() && node.asText().strip().matches("-?\\d{1,18}")) {
            return Long.parseLong(node.asText().strip());
        }
        problems.add(field, invalid);
        return null;
    }

    /** True only for JSON {@code true} (or the text "true"). */
    static boolean flag(JsonNode body, String field) {
        if (!has(body, field)) {
            return false;
        }
        JsonNode node = body.get(field);
        return node.isBoolean() ? node.asBoolean() : node.isTextual() && "true".equalsIgnoreCase(node.asText().strip());
    }

    /** A token sent back by the page ({@code confirmToken}, {@code previewToken}); "" when missing. */
    static String token(JsonNode body, String field) {
        if (!has(body, field) || !body.get(field).isTextual()) {
            return "";
        }
        return body.get(field).asText().strip();
    }

    /** Characters as MySQL counts them in a VARCHAR (code points). */
    static int length(String text) {
        return text.codePointCount(0, text.length());
    }

    /** Spaces at both ends dropped; null or blank → null. */
    static String trimmed(String text) {
        if (text == null) {
            return null;
        }
        String stripped = text.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    /**
     * The problems of one form, field → message (the first problem of a field wins). A request with only an input
     * limit problem (WMSG-07) answers that limit's text as its message; any other mix answers WMSG-03.
     */
    static final class Problems {

        private final Map<String, String> fields = new LinkedHashMap<>();
        private boolean onlyLimits = true;

        void add(String field, String message) {
            if (fields.putIfAbsent(field, message) == null) {
                onlyLimits = false;
            }
        }

        /** An input limit (WMSG-07): too many places or shifts, a date outside the window, a range too long. */
        void limit(String field, String message) {
            fields.putIfAbsent(field, message);
        }

        boolean has(String field) {
            return fields.containsKey(field);
        }

        /** The problems of {@code other} under "{prefix}.{field}" (a nested object, e.g. the {@code wage} of a new place). */
        void addAll(String prefix, Problems other) {
            other.fields.forEach((field, message) -> add(prefix + "." + field, message));
        }

        boolean any() {
            return !fields.isEmpty();
        }

        void throwIfAny() {
            if (fields.isEmpty()) {
                return;
            }
            String message = onlyLimits && fields.size() == 1 ? fields.values().iterator().next() : INVALID;
            throw ApiException.invalid(message, fields);
        }
    }
}
