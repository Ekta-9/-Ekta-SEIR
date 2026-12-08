package com.seir.repository;

import com.seir.model.ComponentDependency;
import com.seir.model.EdgeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ComponentDependencyRepository extends JpaRepository<ComponentDependency, Long> {

    @Query("""
            SELECT d FROM ComponentDependency d
            JOIN FETCH d.sourceComponent
            JOIN FETCH d.targetComponent
            WHERE d.analysisJob.id = :jobId
            ORDER BY d.sourceComponent.componentKey ASC, d.targetComponent.componentKey ASC, d.edgeType ASC
            """)
    List<ComponentDependency> findByAnalysisJobIdWithComponents(@Param("jobId") Long jobId);

    Optional<ComponentDependency> findByAnalysisJobIdAndSourceComponentIdAndTargetComponentIdAndEdgeType(
            Long analysisJobId,
            Long sourceComponentId,
            Long targetComponentId,
            EdgeType edgeType
    );

    @Modifying
    @Query("DELETE FROM ComponentDependency d WHERE d.analysisJob.id = :analysisJobId")
    void deleteByAnalysisJobId(@Param("analysisJobId") Long analysisJobId);
}
