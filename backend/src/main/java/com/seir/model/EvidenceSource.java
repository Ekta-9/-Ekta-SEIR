package com.seir.model;

import java.util.Locale;

public enum EvidenceSource {
    STATIC,
    GIT,
    CONFIG,
    RUNTIME,
    EXTERNAL;

    public static EvidenceSource fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Evidence source must not be blank");
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "STATIC" -> STATIC;
            case "GIT" -> GIT;
            case "CONFIG", "CONFIGURATION" -> CONFIG;
            case "RUNTIME" -> RUNTIME;
            case "EXTERNAL" -> EXTERNAL;
            default -> throw new IllegalArgumentException("Unsupported evidence source: " + raw);
        };
    }

    /** Frontend expects 'CONFIGURATION' instead of 'CONFIG'. */
    public String toFrontendName() {
        return this == CONFIG ? "CONFIGURATION" : name();
    }
}
