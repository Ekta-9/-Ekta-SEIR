package com.seir.integration;

import java.nio.file.Path;
import java.util.Map;

public interface ProcessRunner {

    ProcessResult run(Path workingDir, Map<String, String> env, int timeoutSeconds, String... command);

    record ProcessResult(int exitCode, String stdout, String stderr, boolean timedOut) {
        public boolean isSuccess() {
            return !timedOut && exitCode == 0;
        }
    }
}
