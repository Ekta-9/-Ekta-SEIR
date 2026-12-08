package com.seir.model;

import java.util.Locale;

public enum ChangeType {
    REMOVE,
    MODIFY,
    REFACTOR,
    DEPRECATE,
    API_CHANGE;

    public static ChangeType fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return MODIFY;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "REMOVE", "DELETE" -> REMOVE;
            case "MODIFY" -> MODIFY;
            case "REFACTOR" -> REFACTOR;
            case "DEPRECATE" -> DEPRECATE;
            case "API_CHANGE" -> API_CHANGE;
            default -> throw new IllegalArgumentException("Unsupported change type: " + raw);
        };
    }

    /** Maps frontend ChangeType to contracts/seir-risk ChangeAction (MODIFY | DELETE | DEPRECATE). */
    public String toContractAction() {
        return switch (this) {
            case REMOVE -> "DELETE";
            case DEPRECATE -> "DEPRECATE";
            case MODIFY, REFACTOR, API_CHANGE -> "MODIFY";
        };
    }
}
