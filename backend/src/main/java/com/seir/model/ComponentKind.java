package com.seir.model;

import java.util.Locale;

public enum ComponentKind {
    CLASS,
    INTERFACE,
    ENUM,
    RECORD,
    ANNOTATION;

    public static ComponentKind fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return CLASS;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "INTERFACE" -> INTERFACE;
            case "ENUM" -> ENUM;
            case "RECORD" -> RECORD;
            case "ANNOTATION", "@INTERFACE" -> ANNOTATION;
            default -> CLASS;
        };
    }
}
