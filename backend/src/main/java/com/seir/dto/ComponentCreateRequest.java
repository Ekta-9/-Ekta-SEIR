package com.seir.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

public record ComponentCreateRequest(
        @NotBlank(message = "Component ID (FQCN) is required")
        @Size(max = 512)
        String componentId,
        @Size(max = 255)
        String simpleName,
        @Size(max = 512)
        String packageName,
        String kind,
        String componentType,
        @NotBlank(message = "File path is required")
        @Size(max = 1024)
        String filePath,
        String moduleName,
        Boolean isTest,
        @Min(0)
        Integer loc,
        @Min(0)
        Integer methodCount,
        List<String> annotations,
        List<String> externalReferences
) {
}
