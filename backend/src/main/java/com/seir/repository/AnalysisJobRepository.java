package com.seir.repository;

import com.seir.model.AnalysisJob;
import com.seir.model.AnalysisStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AnalysisJobRepository extends JpaRepository<AnalysisJob, Long> {

    List<AnalysisJob> findByRepositoryIdOrderByCreatedAtDescIdDesc(Long repositoryId);

    List<AnalysisJob> findAllByOrderByCreatedAtDescIdDesc();

    Optional<AnalysisJob> findFirstByRepositoryIdAndStatusOrderByCompletedAtDescIdDesc(
            Long repositoryId,
            AnalysisStatus status
    );

    Optional<AnalysisJob> findFirstByRepositoryIdOrderByCreatedAtDescIdDesc(Long repositoryId);
}
