package com.seir.integration.contract;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SeirAnalysisScanPayload(
        String repository,
        @JsonAlias("files_analyzed") Integer filesAnalyzed,
        @JsonAlias("files_with_syntax_errors") List<String> filesWithSyntaxErrors,
        Integer components,
        Integer relationships,
        @JsonAlias("dependency_edges") Integer dependencyEdges,
        Integer packages,
        @JsonAlias("unreferenced_components") List<String> unreferencedComponents,
        @JsonAlias("dependency_cycles") List<List<String>> dependencyCycles,
        GraphPayload graph
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GraphPayload(
            List<GraphNode> nodes,
            List<GraphEdge> edges
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GraphNode(
            String id,
            String label,
            String kind,
            @JsonAlias("package") String packageName,
            String file,
            @JsonAlias("is_test") Boolean isTest,
            List<String> annotations
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GraphEdge(
            String source,
            String target,
            Map<String, Integer> kinds,
            Integer weight
    ) {
    }
}
