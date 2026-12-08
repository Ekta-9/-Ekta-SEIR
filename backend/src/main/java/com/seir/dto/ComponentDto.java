package com.seir.dto;

import com.seir.model.ComponentKind;
import com.seir.model.RiskLevel;
import java.util.List;

public record ComponentDto(
        String id,
        String name,
        String path,
        String type,
        ComponentKind kind,
        String packageName,
        String module,
        boolean isTest,
        Integer loc,
        Integer methodCount,
        RiskLevel riskLevel,
        int dependencyCount,
        int dependentCount,
        List<String> annotations,
        List<String> externalReferences
) {
}
