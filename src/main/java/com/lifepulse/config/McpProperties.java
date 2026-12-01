package com.lifepulse.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;

@Data
@Component
@ConfigurationProperties(prefix = "lifepulse.mcp")
public class McpProperties {
    private String internalToken;
    @Value("${lifepulse.mcp.base-url:http://localhost:${server.port:8081}}")
    private String baseUrl;
}
