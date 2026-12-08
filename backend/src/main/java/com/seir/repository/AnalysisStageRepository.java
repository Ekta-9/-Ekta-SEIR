package com.seir.repository;

import com.seir.model.AnalysisStageRecord;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AnalysisStageRepository extends JpaRepository<AnalysisStageRecord, Long> {

    List<AnalysisStageRecord> findByAnalysisJobIdOrderByIdAsc(Long analysisJobId);

    Optional<AnalysisStageRecord> findByAnalysisJobIdAndStageKey(Long analysisJobId, String stageKey);
}
