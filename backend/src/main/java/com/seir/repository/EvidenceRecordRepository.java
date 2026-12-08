package com.seir.repository;

import com.seir.model.EvidenceRecord;
import com.seir.model.EvidenceSource;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EvidenceRecordRepository extends JpaRepository<EvidenceRecord, Long> {

    @Query("""
            SELECT e FROM EvidenceRecord e
            JOIN FETCH e.component
            WHERE e.analysisJob.id = :jobId
            ORDER BY e.component.componentKey ASC, e.source ASC, e.evidenceType ASC, e.evidenceId ASC
            """)
    List<EvidenceRecord> findByAnalysisJobIdWithComponent(@Param("jobId") Long jobId);

    @Query("""
            SELECT e FROM EvidenceRecord e
            JOIN FETCH e.component
            WHERE e.analysisJob.id = :jobId AND e.component.componentKey = :componentKey
            ORDER BY e.source ASC, e.evidenceType ASC, e.evidenceId ASC
            """)
    List<EvidenceRecord> findByAnalysisJobIdAndComponentKey(
            @Param("jobId") Long jobId,
            @Param("componentKey") String componentKey
    );

    List<EvidenceRecord> findByAnalysisJobIdAndSource(Long analysisJobId, EvidenceSource source);

    Optional<EvidenceRecord> findByAnalysisJobIdAndEvidenceId(Long analysisJobId, String evidenceId);

    @Modifying
    @Query("DELETE FROM EvidenceRecord e WHERE e.analysisJob.id = :analysisJobId")
    void deleteByAnalysisJobId(@Param("analysisJobId") Long analysisJobId);
}
