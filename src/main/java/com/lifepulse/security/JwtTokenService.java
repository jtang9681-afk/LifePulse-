package com.lifepulse.security;

import com.lifepulse.config.JwtProperties;
import com.lifepulse.dto.UserDTO;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class JwtTokenService {
    public static final String ACCESS_TOKEN_ATTRIBUTE = "lifepulse.jwt.access";
    public static final String JTI_ATTRIBUTE = "lifepulse.jwt.jti";
    public static final String REFRESH_PREFIX = "auth:refresh:";
    public static final String BLACKLIST_PREFIX = "auth:blacklist:";

    private final JwtProperties properties;
    private final StringRedisTemplate redis;
    private SecretKey signingKey;

    @PostConstruct
    void init() {
        String secret = properties.getSecret();
        if (secret == null || secret.isBlank()) {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            secret = Base64.getEncoder().encodeToString(bytes);
            log.warn("JWT_SECRET 未配置，本次进程使用临时 JWT 密钥；重启后旧 Token 会失效");
        }
        byte[] decoded;
        try {
            decoded = Decoders.BASE64.decode(secret);
        } catch (IllegalArgumentException e) {
            decoded = secret.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
        if (decoded.length < 32) {
            throw new IllegalStateException("JWT_SECRET 至少需要 256 bit");
        }
        this.signingKey = Keys.hmacShaKeyFor(decoded);
    }

    public TokenPair issue(UserDTO user) {
        Instant now = Instant.now();
        String accessJti = UUID.randomUUID().toString();
        String refreshJti = UUID.randomUUID().toString();
        String access = build(user, accessJti, now, properties.getAccessTtlSeconds());
        String refresh = build(user.getId(), refreshJti, now,
                properties.getRefreshTtlSeconds());
        redis.opsForValue().set(REFRESH_PREFIX + refreshJti,
                user.getId().toString(), properties.getRefreshTtlSeconds(), TimeUnit.SECONDS);
        return new TokenPair(access, refresh, properties.getAccessTtlSeconds());
    }

    public Claims parse(String token) {
        return Jwts.parser().verifyWith(signingKey).build()
                .parseSignedClaims(stripBearer(token)).getPayload();
    }

    public boolean isBlacklisted(String jti) {
        return jti != null && Boolean.TRUE.equals(redis.hasKey(BLACKLIST_PREFIX + jti));
    }

    public void revoke(String jti, long expiresAtEpochSeconds) {
        if (jti == null || jti.isBlank()) {
            return;
        }
        long ttl = Math.max(1, expiresAtEpochSeconds - Instant.now().getEpochSecond());
        redis.opsForValue().set(BLACKLIST_PREFIX + jti, "1", ttl, TimeUnit.SECONDS);
    }

    public TokenPair refresh(String refreshToken) {
        Claims claims = parse(refreshToken);
        String jti = claims.getId();
        String userId = redis.opsForValue().get(REFRESH_PREFIX + jti);
        if (userId == null || isBlacklisted(jti)) {
            throw new IllegalArgumentException("刷新令牌已失效");
        }
        UserDTO user = new UserDTO();
        user.setId(Long.valueOf(userId));
        revoke(jti, claims.getExpiration().toInstant().getEpochSecond());
        return issue(user);
    }

    private String build(Long userId, String jti, Instant now, long ttlSeconds) {
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .id(jti)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(ttlSeconds)))
                .claims(Map.of("tokenType", ttlSeconds <= properties.getAccessTtlSeconds()
                        ? "access" : "refresh"))
                .signWith(signingKey)
                .compact();
    }

    private String build(UserDTO user, String jti, Instant now, long ttlSeconds) {
        return Jwts.builder()
                .subject(String.valueOf(user.getId()))
                .id(jti)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(ttlSeconds)))
                .claim("tokenType", ttlSeconds <= properties.getAccessTtlSeconds() ? "access" : "refresh")
                .claim("nickName", user.getNickName())
                .claim("icon", user.getIcon())
                .signWith(signingKey)
                .compact();
    }

    public static String stripBearer(String token) {
        if (token == null) {
            return null;
        }
        return token.startsWith("Bearer ") ? token.substring(7) : token;
    }

    public record TokenPair(String accessToken, String refreshToken, long expiresIn) {
    }
}
