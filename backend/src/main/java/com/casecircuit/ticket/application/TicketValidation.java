package com.casecircuit.ticket.application;

import com.casecircuit.common.web.ApiFailure;

public final class TicketValidation {
    private TicketValidation() {}

    public static <T extends Enum<T>> T option(Class<T> type, String value, String field) {
        if (value == null) return null;
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException ignored) {
            throw ApiFailure.invalid("Select a recognized " + field + ".");
        }
    }

    public static String text(String value, int max, String field, boolean multiline) {
        if (value == null) return null;
        if (value.codePointCount(0, value.length()) > max || value.codePoints().anyMatch(codePoint ->
                Character.isISOControl(codePoint) && !(multiline && (codePoint == '\t' || codePoint == '\r' || codePoint == '\n'))
                        || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE)) {
            throw ApiFailure.invalid("Provide a valid " + field + " of at most " + max + " characters.");
        }
        return value.strip();
    }

    static String required(String value, String field) {
        if (value == null || value.isEmpty()) throw ApiFailure.invalid("Provide " + field + ".");
        return value;
    }
}
