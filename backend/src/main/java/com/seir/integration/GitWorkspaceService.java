package com.seir.integration;

import com.seir.config.SeirProperties;
import com.seir.model.Repository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class GitWorkspaceService {

    private final SeirProperties seirProperties;
    private final ProcessRunner processRunner;

    public record WorkspaceCheckout(
            Path repoPath,
            String repoId,
            String branch,
            String snapshotSha,
            int commitCount,
            int contributorCount,
            boolean gitRepository
    ) {
    }

    public WorkspaceCheckout prepareCheckout(Repository repository, String requestedBranch, String requestedSha) {
        String repoKey = repository.getRepoKey() != null ? repository.getRepoKey() : deriveRepoKey(repository.getUrl());
        String branch = (requestedBranch != null && !requestedBranch.isBlank())
                ? requestedBranch.trim()
                : (repository.getDefaultBranch() != null ? repository.getDefaultBranch() : "main");

        Path repoPath;
        if (repository.getLocalPath() != null && !repository.getLocalPath().isBlank()) {
            repoPath = Paths.get(repository.getLocalPath()).toAbsolutePath().normalize();
            if (!Files.isDirectory(repoPath)) {
                throw new IllegalStateException("Configured localPath does not exist: " + repoPath);
            }
        } else {
            repoPath = cloneOrFetchRemote(repository.getUrl(), repoKey, branch, requestedSha);
        }

        boolean isGit = Files.isDirectory(repoPath.resolve(".git"));
        String snapshotSha = resolveSnapshotSha(repoPath, requestedSha, isGit);
        int commitCount = isGit ? readCommitCount(repoPath) : 0;
        int contributorCount = isGit ? readContributorCount(repoPath) : 0;

        return new WorkspaceCheckout(repoPath, repoKey, branch, snapshotSha, commitCount, contributorCount, isGit);
    }

    private Path cloneOrFetchRemote(String url, String repoKey, String branch, String requestedSha) {
        String git = seirProperties.getIntegration().getGitExecutable();
        int timeout = seirProperties.getIntegration().getTimeoutSeconds();
        Path workspaceRoot = Paths.get(seirProperties.getWorkspaceDir()).toAbsolutePath().normalize();
        Path reposDir = workspaceRoot.resolve("repos");
        Path targetDir = reposDir.resolve(repoKey.replace("/", "__"));

        try {
            Files.createDirectories(reposDir);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to create workspace directory: " + reposDir, e);
        }

        if (Files.isDirectory(targetDir.resolve(".git"))) {
            ProcessRunner.ProcessResult fetch = processRunner.run(
                    targetDir, Map.of(), timeout, git, "fetch", "--quiet", "--tags", "origin"
            );
            if (!fetch.isSuccess()) {
                log.warn("git fetch failed for {}: {}", url, fetch.stderr());
            }
        } else {
            ProcessRunner.ProcessResult clone = processRunner.run(
                    reposDir, Map.of(), timeout,
                    git, "clone", "--quiet", "--config", "core.longpaths=true", url, targetDir.toString()
            );
            if (!clone.isSuccess()) {
                throw new IllegalStateException("Failed to clone repository " + url + ": " + clone.stderr());
            }
        }

        String ref = (requestedSha != null && !requestedSha.isBlank()) ? requestedSha.trim() : "origin/" + branch;
        ProcessRunner.ProcessResult checkout = processRunner.run(
                targetDir, Map.of(), timeout, git, "checkout", "--quiet", "--force", "--detach", ref
        );
        if (!checkout.isSuccess() && (requestedSha == null || requestedSha.isBlank())) {
            processRunner.run(targetDir, Map.of(), timeout, git, "checkout", "--quiet", "--force", "--detach", "HEAD");
        }
        return targetDir;
    }

    private String resolveSnapshotSha(Path repoPath, String requestedSha, boolean isGit) {
        if (requestedSha != null && !requestedSha.isBlank()) {
            return requestedSha.trim();
        }
        if (isGit) {
            String git = seirProperties.getIntegration().getGitExecutable();
            ProcessRunner.ProcessResult res = processRunner.run(repoPath, Map.of(), 30, git, "rev-parse", "HEAD");
            if (res.isSuccess() && !res.stdout().isBlank()) {
                return res.stdout().trim();
            }
        }
        return "0".repeat(40);
    }

    private int readCommitCount(Path repoPath) {
        String git = seirProperties.getIntegration().getGitExecutable();
        ProcessRunner.ProcessResult res = processRunner.run(repoPath, Map.of(), 30, git, "rev-list", "--count", "HEAD");
        if (res.isSuccess()) {
            try {
                return Integer.parseInt(res.stdout().trim());
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }

    private int readContributorCount(Path repoPath) {
        String git = seirProperties.getIntegration().getGitExecutable();
        ProcessRunner.ProcessResult res = processRunner.run(repoPath, Map.of(), 30, git, "shortlog", "-sn", "HEAD");
        if (res.isSuccess() && !res.stdout().isBlank()) {
            return (int) res.stdout().lines().filter(line -> !line.isBlank()).count();
        }
        return 0;
    }

    public static String deriveRepoKey(String url) {
        if (url == null || url.isBlank()) {
            return "unknown/repo";
        }
        String trimmed = url.trim().replaceAll("/+$", "").replaceAll("\\.git$", "");
        int lastSlash = trimmed.lastIndexOf('/');
        if (lastSlash > 0) {
            int prevSlash = trimmed.lastIndexOf('/', lastSlash - 1);
            if (prevSlash >= 0) {
                return trimmed.substring(prevSlash + 1);
            }
            return trimmed.substring(lastSlash + 1);
        }
        return trimmed;
    }
}
