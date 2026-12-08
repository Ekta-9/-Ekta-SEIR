package com.seir.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seir.model.AnalysisJob;
import com.seir.model.ChangeType;
import com.seir.model.ComponentDependency;
import com.seir.model.EdgeType;
import com.seir.model.Repository;
import com.seir.model.SoftwareComponent;
import com.seir.repository.AnalysisJobRepository;
import com.seir.repository.ComponentDependencyRepository;
import com.seir.repository.EvidenceRecordRepository;
import com.seir.repository.SoftwareComponentRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class GraphImpactServiceTest {

    @Test
    void handlesCyclesAndMaxDepthWithoutInfiniteLoops() {
        AnalysisJobRepository jobRepo = mock(AnalysisJobRepository.class);
        SoftwareComponentRepository compRepo = mock(SoftwareComponentRepository.class);
        ComponentDependencyRepository depRepo = mock(ComponentDependencyRepository.class);
        EvidenceRecordRepository evRepo = mock(EvidenceRecordRepository.class);
        RepositoryService repoService = mock(RepositoryService.class);
        JsonCodec jsonCodec = new JsonCodec(new ObjectMapper());
        ComponentDependencyService compDepService = new ComponentDependencyService(
                compRepo, depRepo, jobRepo, null, repoService, null, jsonCodec
        );

        GraphImpactService service = new GraphImpactService(
                repoService, jobRepo, compRepo, depRepo, evRepo, compDepService, jsonCodec
        );

        Repository repo = new Repository();
        repo.setId(1L);
        AnalysisJob job = new AnalysisJob();
        job.setId(10L);
        job.setRepository(repo);

        SoftwareComponent a = component(1L, "com.shop.A", "A");
        SoftwareComponent b = component(2L, "com.shop.B", "B");
        SoftwareComponent c = component(3L, "com.shop.C", "C");

        // C -> B -> A and A -> B (cycle between A and B)
        ComponentDependency d1 = dependency(c, b, EdgeType.CALLS);
        ComponentDependency d2 = dependency(b, a, EdgeType.CALLS);
        ComponentDependency d3 = dependency(a, b, EdgeType.CALLS);

        when(jobRepo.findById(10L)).thenReturn(Optional.of(job));
        when(compRepo.findByAnalysisJobIdAndComponentKey(10L, "com.shop.A")).thenReturn(Optional.of(a));
        when(compRepo.findByAnalysisJobIdOrderByComponentKeyAsc(10L)).thenReturn(List.of(a, b, c));
        when(depRepo.findByAnalysisJobIdWithComponents(10L)).thenReturn(List.of(d1, d2, d3));
        when(evRepo.findByAnalysisJobIdAndComponentKey(10L, "com.shop.A")).thenReturn(List.of());

        var fullImpact = service.analyzeImpactForAnalysis(10L, "com.shop.A", ChangeType.REMOVE, null);
        assertThat(fullImpact.directlyAffected()).isEqualTo(1);
        assertThat(fullImpact.indirectlyAffected()).isEqualTo(1);
        assertThat(fullImpact.inCycle()).isTrue();
        assertThat(fullImpact.cycleMembers()).containsExactly("com.shop.A", "com.shop.B");
        assertThat(fullImpact.impactPaths().get("com.shop.C"))
                .containsExactly("com.shop.C", "com.shop.B", "com.shop.A");

        var depth1Impact = service.analyzeImpactForAnalysis(10L, "com.shop.A", ChangeType.REMOVE, 1);
        assertThat(depth1Impact.directlyAffected()).isEqualTo(1);
        assertThat(depth1Impact.indirectlyAffected()).isEqualTo(0);
    }

    private SoftwareComponent component(Long id, String key, String name) {
        SoftwareComponent c = new SoftwareComponent();
        c.setId(id);
        c.setComponentKey(key);
        c.setSimpleName(name);
        c.setPackageName("com.shop");
        c.setFilePath("src/main/java/com/shop/" + name + ".java");
        return c;
    }

    private ComponentDependency dependency(SoftwareComponent src, SoftwareComponent tgt, EdgeType type) {
        ComponentDependency d = new ComponentDependency();
        d.setSourceComponent(src);
        d.setTargetComponent(tgt);
        d.setEdgeType(type);
        d.setWeight(1);
        return d;
    }
}
