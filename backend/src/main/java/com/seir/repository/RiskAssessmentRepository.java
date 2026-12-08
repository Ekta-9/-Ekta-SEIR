package com.seir.repository;

import com.seir.model.ChangeType;
import com.seir.model.RiskAssessmentRecord;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RiskAssessmentRepository extends JpaRepository<RiskAssessmentRecord, Long> {

    @Query("""
            SELECT r FROM RiskAssessmentRecord r
            JOIN FETCH r.component
            WHERE r.analysisJob.id = :jobId
            ORDER BY r.assessedAt DESC, r.id DESC
            """)
    List<RiskAssessmentRecord> findByAnalysisJobIdOrderByAssessedAtDesc(
            @Param("jobId") Long jobId,
            Pageable pageable
    );

    @Query("""
            SELECT r FROM RiskAssessmentRecord r
            JOIN FETCH r.component
            WHERE r.analysisJob.id = :jobId AND r.component.componentKey = :componentKey
            ORDER BY r.assessedAt DESC, r.id DESC
            """)
    List<RiskAssessmentRecord> findByAnalysisJobIdAndComponentKey(
            @Param("jobId") Long jobId,
            @Param("componentKey") String componentKey
    );

    @Query("""
            SELECT r FROM RiskAssessmentRecord r
            JOIN FETCH r.component
            WHERE r.analysisJob.id = :jobId
              AND r.component.id = :componentDbId
              AND r.changeType = :changeType
            """)
    Optional<RiskAssessmentRecord> findByAnalysisJobIdAndComponentIdAndChangeType(
            @Param("jobId") Long jobId,
            @Param("componentDbId") Long componentDbId,
            @Param("changeType") ChangeType changeType
    );

    Optional<RiskAssessmentRecord> findByAssessmentKey(String assessmentKey);

    @Modifying
    @Query("DELETE FROM RiskAssessmentRecord r WHERE r.analysisJob.id = :analysisJobId")
    void deleteByAnalysisJobId(@Param("analysisJobId") Long analysisJobId);
}
