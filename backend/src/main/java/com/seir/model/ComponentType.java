package com.seir.model;

import java.util.List;
import java.util.Locale;

public enum ComponentType {
    CONTROLLER,
    SERVICE,
    JOB,
    REPOSITORY,
    MODEL,
    CONFIG,
    UTILITY,
    COMPONENT;

    public static ComponentType infer(String simpleName, String packageName, List<String> annotations) {
        String lowerName = simpleName == null ? "" : simpleName.toLowerCase(Locale.ROOT);
        String lowerPkg = packageName == null ? "" : packageName.toLowerCase(Locale.ROOT);
        if (annotations != null) {
            for (String ann : annotations) {
                String a = ann.toLowerCase(Locale.ROOT);
                if (a.contains("controller")) {
                    return CONTROLLER;
                }
                if (a.contains("service")) {
                    return SERVICE;
                }
                if (a.contains("scheduled") || a.contains("job")) {
                    return JOB;
                }
                if (a.contains("repository")) {
                    return REPOSITORY;
                }
                if (a.contains("configuration")) {
                    return CONFIG;
                }
            }
        }
        if (lowerName.endsWith("controller") || lowerPkg.contains(".api") || lowerPkg.contains(".web")) {
            return CONTROLLER;
        }
        if (lowerName.endsWith("job") || lowerPkg.contains(".job")) {
            return JOB;
        }
        if (lowerName.endsWith("service") || lowerPkg.contains(".service")) {
            return SERVICE;
        }
        if (lowerName.endsWith("repository") || lowerName.endsWith("dao")) {
            return REPOSITORY;
        }
        if (lowerName.endsWith("config") || lowerName.endsWith("configuration")) {
            return CONFIG;
        }
        if (lowerPkg.contains(".model") || lowerPkg.contains(".entity") || lowerPkg.contains(".dto")) {
            return MODEL;
        }
        if (lowerName.endsWith("util") || lowerName.endsWith("utils") || lowerName.endsWith("helper")) {
            return UTILITY;
        }
        return COMPONENT;
    }

    /**
     * Frontend currently types ComponentType as CONTROLLER | SERVICE | JOB.
     * Mapping richer backend component types keeps full detail via `kind` while staying frontend-friendly.
     */
    public String toFrontendType() {
        return switch (this) {
            case CONTROLLER -> "CONTROLLER";
            case JOB -> "JOB";
            default -> "SERVICE";
        };
    }
}
