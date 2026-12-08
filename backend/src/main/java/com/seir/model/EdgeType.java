package com.seir.model;

import java.util.Locale;

public enum EdgeType {
    IMPORTS,
    CALLS,
    EXTENDS,
    IMPLEMENTS,
    INSTANTIATES,
    FIELD_TYPE,
    ANNOTATED_BY,
    CONFIG_REF,
    RUNTIME_CALL,
    CO_CHANGE,
    INJECTS,
    ENCLOSED_BY;

    public static EdgeType fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return CALLS;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "IMPORTS", "IMPORT" -> IMPORTS;
            case "CALLS", "METHOD_CALL", "STATIC_CALL", "STATIC_REFERENCE" -> CALLS;
            case "EXTENDS" -> EXTENDS;
            case "IMPLEMENTS" -> IMPLEMENTS;
            case "INSTANTIATES", "INSTANTIATION" -> INSTANTIATES;
            case "FIELD_TYPE", "FIELD", "PARAMETER", "RETURN_TYPE", "LOCAL_VARIABLE", "TYPE_REFERENCE" -> FIELD_TYPE;
            case "ANNOTATED_BY", "ANNOTATION" -> ANNOTATED_BY;
            case "CONFIG_REF", "CONFIG_REFERENCE", "CONFIGURATION_REFERENCE" -> CONFIG_REF;
            case "RUNTIME_CALL" -> RUNTIME_CALL;
            case "CO_CHANGE" -> CO_CHANGE;
            case "INJECTS" -> INJECTS;
            case "ENCLOSED_BY" -> ENCLOSED_BY;
            default -> throw new IllegalArgumentException("Unsupported dependency edge type: " + raw);
        };
    }

    /** Maps contract EdgeType to frontend DependencyKind (CALLS | IMPORTS | INJECTS | CONFIG_REFERENCE). */
    public String toFrontendKind() {
        return switch (this) {
            case CONFIG_REF -> "CONFIG_REFERENCE";
            case IMPORTS -> "IMPORTS";
            case FIELD_TYPE, INJECTS -> "INJECTS";
            default -> "CALLS";
        };
    }
}
