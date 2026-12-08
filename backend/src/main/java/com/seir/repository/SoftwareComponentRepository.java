package com.seir.repository;

import com.seir.model.SoftwareComponent;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SoftwareComponentRepository extends JpaRepository<SoftwareComponent, Long> {

    List<SoftwareComponent> findByAnalysisJobIdOrderByComponentKeyAsc(Long analysisJobId);

    Optional<SoftwareComponent> findByAnalysisJobIdAndComponentKey(Long analysisJobId, String componentKey);

    @Modifying
    @Query("DELETE FROM SoftwareComponent c WHERE c.analysisJob.id = :analysisJobId")
    void deleteByAnalysisJobId(@Param("analysisJobId") Long analysisJobId);
}
