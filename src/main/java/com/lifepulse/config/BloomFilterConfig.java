package com.lifepulse.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.redisson.api.RBloomFilter;
import org.redisson.api.RedissonClient;

@Configuration
public class BloomFilterConfig {
    public static final String SHOP_IDS = "bloom:shop:ids";

    @Bean
    public RBloomFilter<Long> shopIdBloomFilter(RedissonClient redissonClient) {
        return redissonClient.getBloomFilter(SHOP_IDS);
    }
}
