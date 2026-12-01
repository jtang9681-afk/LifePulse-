package com.lifepulse.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "lifepulse.auth")
public class JwtProperties {
    /**
     * 生产环境必须通过 JWT_SECRET 注入。开发环境留空时由 JwtTokenService 生成一次性密钥，
     * 避免把真实密钥写进仓库。
     */
    private String secret;
    private long accessTtlSeconds = 1800;
    private long refreshTtlSeconds = 604800;
}
