package com.seir.service;

import com.seir.dto.EvidenceCoverageDto;
import com.seir.dto.RepositoryRequest;
import com.seir.dto.RepositoryResponse;
import com.seir.dto.RepositoryUpdateRequest;
import com.seir.exception.DuplicateResourceException;
import com.seir.exception.ResourceNotFoundException;
import com.seir.integration.GitWorkspaceService;
import com.seir.model.AnalysisJob;
import com.seir.model.AnalysisStageRecord;
import com.seir.model.AnalysisStageStatus;
import com.seir.model.AnalysisStatus;
import com.seir.model.EvidenceSource;
import com.seir.model.EvidenceStatus;
import com.seir.model.Repository;
import com.seir.repository.AnalysisJobRepository;
import com.seir.repository.AnalysisStageRepository;
import com.seir.repository.ComponentDependencyRepository;
import com.seir.repository.EvidenceRecordRepository;
import com.seir.repository.RepositoryEntityRepository;
import com.seir.repository.RiskAssessmentRepository;
import com.seir.repository.SoftwareComponentRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class RepositoryService {

    private final RepositoryEntityRepository repositoryEntityRepository;
    private final AnalysisJobRepository analysisJobRepository;
    private final AnalysisStageRepository analysisStageRepository;
    private final SoftwareComponentRepository componentRepository;
    private final ComponentDependencyRepository dependencyRepository;
    private final EvidenceRecordRepository evidenceRecordRepository;
    private final RiskAssessmentRepository riskAssessmentRepository;

    @Transactional
    public RepositoryResponse registerRepository(RepositoryRequest request) {
        String normalizedUrl = normalizeUrl(request.url());
        if (repositoryEntityRepository.existsByUrlIgnoreCase(normalizedUrl)) {
            throw new DuplicateResourceException("Repository already registered with url: " + normalizedUrl);
        }

        String repoKey = (request.repoKey() != null && !request.repoKey().isBlank())
                ? request.repoKey().trim()
                : GitWorkspaceService.deriveRepoKey(normalizedUrl);
        if (repositoryEntityRepository.existsByRepoKeyIgnoreCase(repoKey)) {
            throw new DuplicateResourceException("Repository already registered with key: " + repoKey);
        }

        Repository repository = new Repository();
        repository.setUrl(normalizedUrl);
        repository.setRepoKey(repoKey);
        repository.setName(deriveName(request.name(), repoKey));
        repository.setDefaultBranch(
                request.branch() != null && !request.branch().isBlank() ? request.branch().trim() : "main"
        );
        if (request.localPath() != null && !request.localPath().isBlank()) {
            repository.setLocalPath(request.localPath().trim());
        }

        Repository savedRepository = repositoryEntityRepository.save(repository);
        return RepositoryResponse.from(savedRepository, defaultCoverage());
    }

    @Transactional(readOnly = true)
    public List<RepositoryResponse> listRepositories() {
        return repositoryEntityRepository.findAll().stream()
                .map(repo -> RepositoryResponse.from(repo, buildCoverageForRepository(repo.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public RepositoryResponse getRepository(String identifier) {
        Repository repository = findRepositoryEntity(identifier);
        return RepositoryResponse.from(repository, buildCoverageForRepository(repository.getId()));
    }

    @Transactional
    public RepositoryResponse updateRepository(String identifier, RepositoryUpdateRequest request) {
        Repository repository = findRepositoryEntity(identifier);
        if (request.name() != null && !request.name().isBlank()) {
            repository.setName(request.name().trim());
        }
        if (request.branch() != null && !request.branch().isBlank()) {
            repository.setDefaultBranch(request.branch().trim());
        }
        if (request.localPath() != null) {
            repository.setLocalPath(request.localPath().isBlank() ? null : request.localPath().trim());
        }
        Repository saved = repositoryEntityRepository.save(repository);
        return RepositoryResponse.from(saved, buildCoverageForRepository(saved.getId()));
    }

    @Transactional
    public void deleteRepository(String identifier) {
        Repository repository = findRepositoryEntity(identifier);
        List<AnalysisJob> jobs = analysisJobRepository.findByRepositoryIdOrderByCreatedAtDescIdDesc(repository.getId());
        for (AnalysisJob job : jobs) {
            riskAssessmentRepository.deleteByAnalysisJobId(job.getId());
            evidenceRecordRepository.deleteByAnalysisJobId(job.getId());
            dependencyRepository.deleteByAnalysisJobId(job.getId());
            componentRepository.deleteByAnalysisJobId(job.getId());
            analysisJobRepository.delete(job);
        }
        repositoryEntityRepository.delete(repository);
    }

    @Transactional(readOnly = true)
    public Repository findRepositoryEntity(String identifier) {
        if (identifier == null || identifier.isBlank()) {
            throw new ResourceNotFoundException("Repository identifier must not be blank");
        }
        String trimmed = identifier.trim();
        try {
            long numericId = Long.parseLong(trimmed);
            return repositoryEntityRepository.findById(numericId)
                    .orElseThrow(() -> new ResourceNotFoundException("Repository not found with id: " + trimmed));
        } catch (NumberFormatException ignored) {
            String normalizedKey = trimmed.replace("__", "/");
            return repositoryEntityRepository.findByRepoKeyIgnoreCase(trimmed)
                    .or(() -> repositoryEntityRepository.findByRepoKeyIgnoreCase(normalizedKey))
                    .or(() -> repositoryEntityRepository.findFirstByNameIgnoreCase(trimmed))
                    .orElseThrow(() -> new ResourceNotFoundException("Repository not found: " + trimmed));
        }
    }

    @Transactional(readOnly = true)
    public Optional<AnalysisJob> findLatestCompletedAnalysis(String repositoryIdentifier) {
        Repository repository = findRepositoryEntity(repositoryIdentifier);
        return analysisJobRepository.findFirstByRepositoryIdAndStatusOrderByCompletedAtDescIdDesc(
                repository.getId(),
                AnalysisStatus.COMPLETED
        );
    }

    @Transactional(readOnly = true)
    public List<EvidenceCoverageDto> buildCoverageForRepository(Long repositoryId) {
        Optional<AnalysisJob> latestOpt = analysisJobRepository
                .findFirstByRepositoryIdAndStatusOrderByCompletedAtDescIdDesc(repositoryId, AnalysisStatus.COMPLETED)
                .or(() -> analysisJobRepository.findFirstByRepositoryIdOrderByCreatedAtDescIdDesc(repositoryId));

        if (latestOpt.isEmpty()) {
            return defaultCoverage();
        }
        List<AnalysisStageRecord> stages = analysisStageRepository.findByAnalysisJobIdOrderByIdAsc(latestOpt.get().getId());
        if (stages.isEmpty()) {
            return defaultCoverage();
        }
        Map<String, AnalysisStageRecord> byKey = stages.stream()
                .collect(Collectors.toMap(AnalysisStageRecord::getStageKey, s -> s, (a, b) -> b));

        List<EvidenceCoverageDto> coverage = new ArrayList<>();
        for (EvidenceSource src : List.of(
                EvidenceSource.STATIC,
                EvidenceSource.GIT,
                EvidenceSource.CONFIG,
                EvidenceSource.RUNTIME,
                EvidenceSource.EXTERNAL
        )) {
            AnalysisStageRecord stage = byKey.get(src.name());
            if (stage == null) {
                coverage.add(new EvidenceCoverageDto(
                        src.toFrontendName(),
                        EvidenceStatus.UNKNOWN,
                        "No analysis stage recorded."
                ));
            } else {
                EvidenceStatus status = mapStageStatus(stage.getStatus());
                coverage.add(new EvidenceCoverageDto(src.toFrontendName(), status, stage.getDetail()));
            }
        }
        return coverage;
    }

    private EvidenceStatus mapStageStatus(AnalysisStageStatus stageStatus) {
        return switch (stageStatus) {
            case COMPLETED -> EvidenceStatus.AVAILABLE;
            case UNAVAILABLE, NOT_CONFIGURED, FAILED -> EvidenceStatus.UNAVAILABLE;
            case PENDING, RUNNING -> EvidenceStatus.UNKNOWN;
        };
    }

    private List<EvidenceCoverageDto> defaultCoverage() {
        return List.of(
                new EvidenceCoverageDto("STATIC", EvidenceStatus.UNKNOWN, "Repository has not been analyzed yet."),
                new EvidenceCoverageDto("GIT", EvidenceStatus.UNKNOWN, "Repository has not been analyzed yet."),
                new EvidenceCoverageDto("CONFIGURATION", EvidenceStatus.UNKNOWN, "Repository has not been analyzed yet."),
                new EvidenceCoverageDto("RUNTIME", EvidenceStatus.UNAVAILABLE, "No runtime telemetry supplied.")
        );
    }

    private String normalizeUrl(String rawUrl) {
        String trimmed = rawUrl.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private String deriveName(String explicitName, String repoKey) {
        if (explicitName != null && !explicitName.isBlank()) {
            return explicitName.trim();
        }
        if (repoKey != null && repoKey.contains("/")) {
            return repoKey.substring(repoKey.lastIndexOf('/') + 1);
        }
        return repoKey;
    }
}
