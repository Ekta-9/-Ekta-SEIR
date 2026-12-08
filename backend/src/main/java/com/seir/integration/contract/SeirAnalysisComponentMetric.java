package com.seir.integration.contract;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SeirAnalysisComponentMetric(
        String component,
        String name,
        String kind,
        String file,
        @JsonAlias("fan_in") Integer fanIn,
        @JsonAlias("fan_out") Integer fanOut,
        @JsonAlias("transitive_dependents") Integer transitiveDependents,
        @JsonAlias("external_references") Integer externalReferences,
        Integer loc
) {
}
