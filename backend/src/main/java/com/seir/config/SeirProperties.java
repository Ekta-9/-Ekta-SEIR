package com.seir.config;

import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "seir")
@Getter
@Setter
public class SeirProperties {

    private String workspaceDir = "./workspace";
    private CorsProperties cors = new CorsProperties();
    private IntegrationProperties integration = new IntegrationProperties();

    @Getter
    @Setter
    public static class CorsProperties {
        private List<String> allowedOrigins = List.of("http://localhost:5173", "http://127.0.0.1:5173");
    }

    @Getter
    @Setter
    public static class IntegrationProperties {
        private String pythonExecutable = "python";
        private String gitExecutable = "git";
        private int timeoutSeconds = 180;
        private ModuleProperties analysis = new ModuleProperties("../seir-analysis");
        private ModuleProperties evidence = new ModuleProperties("../seir-evidence");
        private RiskModuleProperties risk = new RiskModuleProperties("../seir-risk", "../seir-risk/models/xgb-risk@0.2.0");
    }

    @Getter
    @Setter
    public static class ModuleProperties {
        private boolean enabled = true;
        private String dir;

        public ModuleProperties() {
        }

        public ModuleProperties(String dir) {
            this.dir = dir;
        }
    }

    @Getter
    @Setter
    public static class RiskModuleProperties extends ModuleProperties {
        private String modelDir;

        public RiskModuleProperties() {
        }

        public RiskModuleProperties(String dir, String modelDir) {
            super(dir);
            this.modelDir = modelDir;
        }
    }
}
