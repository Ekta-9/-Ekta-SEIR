package com.seir.integration;

import com.seir.model.AnalysisStageStatus;

public record ModuleExecutionResult<T>(
        AnalysisStageStatus status,
        T payload,
        String detail
) {
    public static <T> ModuleExecutionResult<T> completed(T payload, String detail) {
        return new ModuleExecutionResult<>(AnalysisStageStatus.COMPLETED, payload, detail);
    }

    public static <T> ModuleExecutionResult<T> unavailable(String detail) {
        return new ModuleExecutionResult<>(AnalysisStageStatus.UNAVAILABLE, null, detail);
    }

    public static <T> ModuleExecutionResult<T> notConfigured(String detail) {
        return new ModuleExecutionResult<>(AnalysisStageStatus.NOT_CONFIGURED, null, detail);
    }

    public static <T> ModuleExecutionResult<T> failed(String detail) {
        return new ModuleExecutionResult<>(AnalysisStageStatus.FAILED, null, detail);
    }

    public boolean isSuccess() {
        return status == AnalysisStageStatus.COMPLETED && payload != null;
    }
}
