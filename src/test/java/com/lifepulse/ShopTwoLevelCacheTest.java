package com.lifepulse;

import cn.hutool.json.JSONUtil;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.lifepulse.dto.Result;
import com.lifepulse.entity.Shop;
import com.lifepulse.service.impl.ShopServiceImpl;
import com.lifepulse.service.ShopBloomFilterService;
import com.lifepulse.utils.CacheClient;
import com.lifepulse.utils.RedisData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.lifepulse.utils.RedisConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ShopTwoLevelCacheTest {
    private StringRedisTemplate redis;
    private ValueOperations<String, String> values;
    private ShopServiceImpl service;
    private Cache<Long, Shop> local;
    private final Shop shop = new Shop().setId(1L).setName("测试商户");

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        local = Caffeine.newBuilder().maximumSize(10).expireAfterWrite(30, TimeUnit.SECONDS).build();
        service = spy(new ShopServiceImpl());
        ReflectionTestUtils.setField(service, "stringRedisTemplate", redis);
        ReflectionTestUtils.setField(service, "clientClient", new CacheClient(redis));
        ReflectionTestUtils.setField(service, "shopLocalCache", local);
        ShopBloomFilterService bloomFilter = mock(ShopBloomFilterService.class);
        when(bloomFilter.mightContain(anyLong())).thenReturn(true);
        ReflectionTestUtils.setField(service, "shopBloomFilterService", bloomFilter);
    }

    @Test
    void localHitSkipsRedisAndDatabaseAndReturnsCopy() {
        local.put(1L, shop);
        Shop first = (Shop) service.queryById(1L).getData();
        first.setName("调用方修改");
        assertEquals("测试商户", ((Shop) service.queryById(1L).getData()).getName());
        verifyNoInteractions(values);
        verify(redis, never()).opsForValue();
        verify(service, never()).getById(any());
    }

    @Test
    void redisHitRefillsLocalWithoutDatabase() {
        RedisData data = new RedisData();
        data.setData(shop);
        data.setExpireTime(LocalDateTime.now().plusMinutes(10));
        when(values.get(CACHE_SHOP_KEY + 1L)).thenReturn(JSONUtil.toJsonStr(data));
        assertTrue(service.queryById(1L).getSuccess());
        assertEquals("测试商户", local.getIfPresent(1L).getName());
        service.queryById(1L);
        verify(values, times(1)).get(CACHE_SHOP_KEY + 1L);
        verify(service, never()).getById(any());
    }

    @Test
    void bothMissLoadsDatabaseAndFillsBothLevels() {
        when(values.setIfAbsent(eq(LOCK_SHOP_KEY + 1L), anyString(), eq(10L), eq(TimeUnit.SECONDS)))
                .thenReturn(true);
        doReturn(shop).when(service).getById(1L);
        Result result = service.queryById(1L);
        assertTrue(result.getSuccess());
        assertNotNull(local.getIfPresent(1L));
        verify(service).getById(1L);
        verify(values).set(eq(CACHE_SHOP_KEY + 1L), contains("测试商户"));
    }

    @Test
    void updateInvalidatesBothLevelsOnlyAfterCommit() {
        local.put(1L, shop);
        doReturn(true).when(service).updateById(any(Shop.class));
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertTrue(service.update(new Shop().setId(1L).setName("新名称")).getSuccess());
            assertNotNull(local.getIfPresent(1L));
            verify(redis, never()).delete(anyString());
            List<TransactionSynchronization> callbacks = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, callbacks.size());
            callbacks.get(0).afterCommit();
            assertNull(local.getIfPresent(1L));
            verify(redis, atLeastOnce()).delete(CACHE_SHOP_KEY + 1L);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void failedUpdateDoesNotEvictExistingCache() {
        local.put(1L, shop);
        doReturn(false).when(service).updateById(any(Shop.class));
        assertFalse(service.update(new Shop().setId(1L)).getSuccess());
        assertNotNull(local.getIfPresent(1L));
        verify(redis, never()).delete(anyString());
    }
}
