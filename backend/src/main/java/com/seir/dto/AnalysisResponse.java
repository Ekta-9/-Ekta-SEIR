package com.seir.dto;

import com.seir.model.AnalysisJob;
import com.seir.model.AnalysisStageStatus;
import com.seir.model.AnalysisStatus;
import java.time.Instant;
import java.util.List;

public record AnalysisResponse(
        Long id,
        Long repositoryId,
        AnalysisStatus status,
        AnalysisStatus state,
        String branch,
        String snapshotSha,
        Instant asOf,
        String errorMessage,
        Instant createdAt,
        Instant startedAt,
        Instant completedAt,
        List<AnalysisStageDto> stages
) {
    public record AnalysisStageDto(
            String key,
            String label,
            AnalysisStageStatus status,
            String detail
    ) {
    }

    public AnalysisResponse(Long id, Long repositoryId, AnalysisStatus status, Instant createdAt) {
        this(id, repositoryId, status, status, null, null, null, null, createdAt, null, null, List.of());
    }

    public static AnalysisResponse from(AnalysisJob analysisJob) {
        List<AnalysisStageDto> stageDtos = analysisJob.getStages() == null
                ? List.of()
                : analysisJob.getStages().stream()
                        .map(s -> new AnalysisStageDto(s.getStageKey(), s.getLabel(), s.getStatus(), s.getDetail()))
                        .toList();
        return new AnalysisResponse(
                analysisJob.getId(),
                analysisJob.getRepository().getId(),
                analysisJob.getStatus(),
                analysisJob.getStatus(),
                analysisJob.getBranch(),
                analysisJob.getSnapshotSha(),
                analysisJob.getAsOf(),
                analysisJob.getErrorMessage(),
                analysisJob.getCreatedAt(),
                analysisJob.getStartedAt(),
                analysisJob.getCompletedAt(),
                stageDtos
        );
    }
}
