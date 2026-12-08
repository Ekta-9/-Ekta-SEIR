package com.seir.integration;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class DefaultProcessRunner implements ProcessRunner {

    @Override
    public ProcessResult run(Path workingDir, Map<String, String> env, int timeoutSeconds, String... command) {
        ProcessBuilder builder = new ProcessBuilder(command);
        if (workingDir != null && Files.isDirectory(workingDir)) {
            builder.directory(workingDir.toFile());
        }
        if (env != null && !env.isEmpty()) {
            builder.environment().putAll(env);
        }
        try {
            Process process = builder.start();
            CompletableFuture<String> stdoutFuture = CompletableFuture.supplyAsync(() -> readStream(process.getInputStream()));
            CompletableFuture<String> stderrFuture = CompletableFuture.supplyAsync(() -> readStream(process.getErrorStream()));

            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new ProcessResult(-1, stdoutFuture.getNow(""), stderrFuture.getNow("Process timed out"), true);
            }
            return new ProcessResult(process.exitValue(), stdoutFuture.join(), stderrFuture.join(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ProcessResult(-1, "", "Interrupted: " + e.getMessage(), false);
        } catch (IOException e) {
            log.debug("Failed to start process {}: {}", String.join(" ", command), e.getMessage());
            return new ProcessResult(-1, "", e.getMessage(), false);
        }
    }

    private String readStream(InputStream inputStream) {
        try (inputStream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = inputStream.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }
}
