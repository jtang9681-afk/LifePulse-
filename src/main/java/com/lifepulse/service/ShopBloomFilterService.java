package com.lifepulse.service;

import com.lifepulse.config.BloomFilterConfig;
import com.lifepulse.mapper.ShopMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBloomFilter;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class ShopBloomFilterService {
    private final RBloomFilter<Long> shopIds;
    private final ShopMapper shopMapper;

    @EventListener(ApplicationReadyEvent.class)
    public void initialize() {
        try {
            if (shopIds.tryInit(1_000_000L, 0.01)) {
                shopMapper.selectList(null).forEach(shop -> shopIds.add(shop.getId()));
                log.info("商户 Bloom Filter 初始化完成");
            }
        } catch (Exception e) {
            log.warn("商户 Bloom Filter 初始化失败，当前采用 fail-open：{}", e.getMessage());
        }
    }

    public void add(Long shopId) {
        if (shopId == null) {
            return;
        }
        try {
            shopIds.tryInit(1_000_000L, 0.01);
            shopIds.add(shopId);
        } catch (Exception e) {
            log.warn("写入商户 Bloom Filter 失败，shopId={}", shopId, e);
        }
    }

    /**
     * Bloom Filter 只用于快速拦截确定不存在的 ID。Redis/过滤器异常时返回 true，
     * 让后续数据库查询决定真实结果，避免误伤有效商户。
     */
    public boolean mightContain(Long shopId) {
        try {
            return shopIds.getExpectedInsertions() <= 0 || shopIds.contains(shopId);
        } catch (Exception e) {
            log.debug("读取商户 Bloom Filter 失败，采用 fail-open", e);
            return true;
        }
    }
}
