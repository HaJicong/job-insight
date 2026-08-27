package com.jobinsight.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public class AppProperties {
    private Jwt jwt = new Jwt();
    private Mock mock = new Mock();
    private Llm llm = new Llm();
    private Upload upload = new Upload();

    public Jwt getJwt() {
        return jwt;
    }

    public void setJwt(Jwt jwt) {
        this.jwt = jwt;
    }

    public Mock getMock() {
        return mock;
    }

    public void setMock(Mock mock) {
        this.mock = mock;
    }

    public Llm getLlm() {
        return llm;
    }

    public void setLlm(Llm llm) {
        this.llm = llm;
    }

    public Upload getUpload() {
        return upload;
    }

    public void setUpload(Upload upload) {
        this.upload = upload;
    }

    public static class Jwt {
        private String secret;
        private long expirationMinutes = 720;

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public long getExpirationMinutes() {
            return expirationMinutes;
        }

        public void setExpirationMinutes(long expirationMinutes) {
            this.expirationMinutes = expirationMinutes;
        }

        public long getExpirationSeconds() {
            return expirationMinutes * 60;
        }
    }

    public static class Mock {
        private boolean enabled = false;
        private boolean onDatabaseError = false;
        private String adminPassword = "";
        private String analystPassword = "";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public boolean isOnDatabaseError() {
            return onDatabaseError;
        }

        public void setOnDatabaseError(boolean onDatabaseError) {
            this.onDatabaseError = onDatabaseError;
        }

        public String getAdminPassword() {
            return adminPassword;
        }

        public void setAdminPassword(String adminPassword) {
            this.adminPassword = adminPassword;
        }

        public String getAnalystPassword() {
            return analystPassword;
        }

        public void setAnalystPassword(String analystPassword) {
            this.analystPassword = analystPassword;
        }
    }

    public static class Llm {
        private boolean enabled = false;
        private String baseUrl = "";
        private String apiKey = "";
        private String model = "";
        private int timeoutMs = 60000;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public int getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(int timeoutMs) {
            this.timeoutMs = timeoutMs;
        }
    }

    public static class Upload {
        private String avatarDir = "uploads/avatars";
        private long maxAvatarBytes = 2 * 1024 * 1024;

        public String getAvatarDir() {
            return avatarDir;
        }

        public void setAvatarDir(String avatarDir) {
            this.avatarDir = avatarDir;
        }

        public long getMaxAvatarBytes() {
            return maxAvatarBytes;
        }

        public void setMaxAvatarBytes(long maxAvatarBytes) {
            this.maxAvatarBytes = maxAvatarBytes;
        }
    }
}
