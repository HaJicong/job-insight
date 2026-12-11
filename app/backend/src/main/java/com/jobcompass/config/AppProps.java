package com.jobcompass.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** application.yml 中 jc.* 的绑定（值全部来自环境变量）。 */
@ConfigurationProperties("jc")
public record AppProps(String version, String dbHost, int dbPort, String appDbPassword, String readerDbPassword,
                       String jwtSecret, String internalToken, String adminPassword, boolean demoLogin,
                       int jdDailyQuota, String promptsDir, String text2sqlQuestions,
                       String llmBaseUrl, String llmApiKey, String llmModel, int llmRpm, int llmTimeoutMs) {

    public boolean llmEnabled() {
        return notBlank(llmApiKey) && notBlank(llmBaseUrl) && notBlank(llmModel);
    }

    public static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    /** 不让密钥出现在任何 toString / 日志中。 */
    @Override
    public String toString() {
        return "AppProps[dbHost=" + dbHost + ", dbPort=" + dbPort + ", llmModel=" + llmModel + "]";
    }
}
