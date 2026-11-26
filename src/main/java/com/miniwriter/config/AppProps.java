package com.miniwriter.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "miniwriter")
public record AppProps(
        String apiKey,
        String baseUrl,
        String model,
        String workspace,
        String skillsDir,
        int maxRounds,
        int compressThreshold,
        double temperature) {
}