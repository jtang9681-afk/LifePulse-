package com.lifepulse.config;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.lifepulse.entity.Shop;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;

import java.util.concurrent.TimeUnit;

@Configuration
public class LocalCacheConfig {

    @Bean
    public Cache<Long, Shop> shopLocalCache(
            @Value("${lifepulse.cache.shop.maximum-size:1000}") long maximumSize,
            @Value("${lifepulse.cache.shop.ttl-seconds:30}") long ttlSeconds) {
        if (maximumSize <= 0 || ttlSeconds <= 0) {
            throw new IllegalArgumentException("商户本地缓存容量和 TTL 必须大于 0");
        }
        return Caffeine.newBuilder()
                .maximumSize(maximumSize)
                .expireAfterWrite(ttlSeconds, TimeUnit.SECONDS)
                .recordStats()
                .build();
    }
}
