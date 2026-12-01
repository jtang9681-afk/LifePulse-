package com.lifepulse.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "lifepulse.ai")
public class AiProperties {
    private String provider = "mock";
    private String baseUrl = "";
    private String model = "";
    private String apiKey = "";
    private long analysisTtlSeconds = 1800;
    private long historyTtlSeconds = 1800;
    private int maxHistoryMessages = 20;
}
