package com.lifepulse;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.lifepulse.ai.MockAiProvider;
import com.lifepulse.config.AiProperties;
import com.lifepulse.dto.Result;
import com.lifepulse.dto.UserDTO;
import com.lifepulse.dto.ai.*;
import com.lifepulse.entity.Blog;
import com.lifepulse.entity.Shop;
import com.lifepulse.mapper.BlogMapper;
import com.lifepulse.mapper.ShopMapper;
import com.lifepulse.service.AiService;
import com.lifepulse.service.IBlogService;
import com.lifepulse.service.IShopService;
import com.lifepulse.utils.UserHolder;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.*;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

import static com.lifepulse.utils.RedisConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Real MySQL + Redis + HTTP; no real model or RabbitMQ is contacted. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "lifepulse.ai.provider=mock",
        "lifepulse.ai.max-history-messages=4",
        "lifepulse.ai.history-ttl-seconds=1",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "spring.rabbitmq.listener.direct.auto-startup=false"
})
class LifePulseIntegrationTest {
    @Autowired private AiService aiService;
    @Autowired private IBlogService blogService;
    @Autowired private IShopService shopService;
    @Autowired private BlogMapper blogs;
    @Autowired private ShopMapper shops;
    @Autowired private StringRedisTemplate redis;
    @Autowired private TestRestTemplate http;
    @Autowired private Cache<Long, Shop> shopLocalCache;
    @SpyBean private MockAiProvider provider;

    @AfterEach
    void clearUser() {
        UserHolder.removeUser();
    }

    @Test
    void httpAnalysisCachesAndAuthorUpdateInvalidatesResult() {
        long blogId = 0L;
        String token = "lifepulse-test-" + UUID.randomUUID();
        String loginKey = LOGIN_USER_KEY + token;
        Shop shop = shops.selectOne(new QueryWrapper<Shop>().last("LIMIT 1"));
        assertNotNull(shop, "本机 lifepulse 数据库应至少有一家商户");
        Blog fixture = new Blog().setUserId(1L).setShopId(shop.getId())
                .setTitle("LifePulse 集成测试").setContent("真实测试正文").setImages("")
                .setLiked(0).setComments(0);
        try {
            blogs.insert(fixture);
            blogId = fixture.getId();
            redis.opsForHash().put(loginKey, "id", "1");
            redis.opsForHash().put(loginKey, "nickName", "LifePulse测试");
            redis.expire(loginKey, 3, TimeUnit.MINUTES);
            HttpHeaders headers = new HttpHeaders();
            headers.set("authorization", token);
            HttpEntity<Void> request = new HttpEntity<>(headers);
            String path = "/ai/blog/" + blogId + "/analysis";
            Result first = http.exchange(path, HttpMethod.POST, request, Result.class).getBody();
            assertNotNull(first);
            assertTrue(first.getSuccess());
            Result repeated = http.exchange(path, HttpMethod.POST, request, Result.class).getBody();
            assertEquals(first.getData(), repeated.getData());
            verify(provider, times(1)).analyzeBlog(any());
            assertTrue(redis.getExpire(AI_BLOG_ANALYSIS_KEY + blogId, TimeUnit.SECONDS) > 0);
            headers.setContentType(MediaType.APPLICATION_JSON);
            Blog edit = new Blog().setTitle("修改后的笔记").setContent("修改后的正文").setImages("");
            Result update = http.exchange("/blog/" + blogId, HttpMethod.PUT,
                    new HttpEntity<>(edit, headers), Result.class).getBody();
            assertTrue(update.getSuccess());
            assertFalse(redis.hasKey(AI_BLOG_ANALYSIS_KEY + blogId));
            Result next = http.exchange(path, HttpMethod.POST, request, Result.class).getBody();
            assertTrue(next.getSuccess());
            assertNotEquals(first.getData(), next.getData());
            verify(provider, times(2)).analyzeBlog(any());
            assertEquals(HttpStatus.UNAUTHORIZED, http.postForEntity(path, null, String.class).getStatusCode());
        } finally {
            if (blogId != 0) blogs.deleteById(blogId);
            redis.delete(Arrays.asList(loginKey, AI_BLOG_ANALYSIS_KEY + blogId));
        }
    }

    @Test
    void shopSummaryUsesLatestTenAndRefreshesWhenSelectedBlogChanges() {
        Shop fixtureShop = shops.selectOne(new QueryWrapper<Shop>().last("LIMIT 1"));
        assertNotNull(fixtureShop);
        fixtureShop.setId(null).setName("LifePulse 汇总测试商户");
        List<Long> createdBlogIds = new ArrayList<>();
        Long shopId = null;
        try {
            assertEquals(1, shops.insert(fixtureShop));
            shopId = fixtureShop.getId();
            assertTrue(aiService.analyzeShop(shopId).isEmpty());
            verify(provider, never()).analyzeShop(any());
            LocalDateTime sameTime = LocalDateTime.of(2026, 1, 1, 12, 0);
            for (int i = 0; i < 12; i++) {
                Blog fixture = new Blog().setUserId(1L).setShopId(shopId)
                        .setTitle("汇总测试 " + i).setContent("测试内容 " + i)
                        .setImages("").setLiked(0).setComments(0).setCreateTime(sameTime);
                assertEquals(1, blogs.insert(fixture));
                createdBlogIds.add(fixture.getId());
            }
            List<Long> expected = new ArrayList<>(createdBlogIds);
            expected.sort(Comparator.reverseOrder());
            expected = new ArrayList<>(expected.subList(0, 10));
            ShopAnalysis first = aiService.analyzeShop(shopId);
            assertEquals(10, first.getSampleCount());
            assertEquals(expected, first.getSourceBlogIds());
            aiService.analyzeShop(shopId);
            verify(provider, times(1)).analyzeShop(any());
            Blog edit = new Blog().setId(expected.get(0)).setContent("修改后的测试内容");
            assertEquals(1, blogs.updateById(edit));
            aiService.analyzeShop(shopId);
            verify(provider, times(2)).analyzeShop(any());
            assertEquals(1, blogs.deleteById(expected.get(0)));
            ShopAnalysis afterDelete = aiService.analyzeShop(shopId);
            assertEquals(10, afterDelete.getSampleCount());
            assertFalse(afterDelete.getSourceBlogIds().contains(expected.get(0)));
            verify(provider, times(3)).analyzeShop(any());
        } finally {
            for (Long id : createdBlogIds) blogs.deleteById(id);
            if (shopId != null) {
                shops.deleteById(shopId);
                redis.delete("ai:shop:analysis:" + shopId);
            }
        }
    }

    @Test
    void realRedisHistoryIsTrimmedAndExpiresAndIsUserIsolated() throws Exception {
        String conversation = "integration-" + UUID.randomUUID();
        String historyKey = AI_CHAT_HISTORY_KEY + "1:" + conversation + ":0";
        UserDTO user = new UserDTO();
        user.setId(1L);
        UserHolder.saveUser(user);
        ChatRequest request = new ChatRequest();
        request.setConversationId(conversation);
        try {
            for (int turn = 1; turn <= 3; turn++) {
                request.setMessage("测试问题" + turn);
                assertEquals("mock", aiService.chat(request).getProvider());
            }
            List<String> history = redis.opsForList().range(historyKey, 0, -1);
            assertEquals(4, history.size());
            assertTrue(history.get(0).contains("测试问题2"));
            Long ttl = redis.getExpire(historyKey, TimeUnit.MILLISECONDS);
            assertTrue(ttl > 0 && ttl <= 1000);
            user.setId(2L);
            request.setMessage("另一个用户");
            aiService.chat(request);
            assertEquals(2L, redis.opsForList().size(AI_CHAT_HISTORY_KEY + "2:" + conversation + ":0").longValue());
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
            while (Boolean.TRUE.equals(redis.hasKey(historyKey)) && System.nanoTime() < deadline) {
                Thread.sleep(50);
            }
            assertFalse(redis.hasKey(historyKey), "会话应按配置 TTL 过期");
        } finally {
            redis.delete(Arrays.asList(historyKey, AI_CHAT_HISTORY_KEY + "2:" + conversation + ":0"));
        }
    }

    @Test
    void realShopUpdateEvictsBothCachesAndNextReadSeesCommittedChange() throws Exception {
        long shopId = 0L;
        Shop source = shops.selectOne(new QueryWrapper<Shop>().last("LIMIT 1"));
        assertNotNull(source);
        source.setId(null).setName("LifePulse 测试商户");
        try {
            assertTrue(shopService.save(source));
            shopId = source.getId();
            assertTrue(shopService.queryById(shopId).getSuccess());
            assertNotNull(shopLocalCache.getIfPresent(shopId));
            assertTrue(redis.hasKey(CACHE_SHOP_KEY + shopId));
            assertTrue(shopService.update(new Shop().setId(shopId).setName("LifePulse 更新后")).getSuccess());
            assertNull(shopLocalCache.getIfPresent(shopId));
            assertFalse(redis.hasKey(CACHE_SHOP_KEY + shopId));
            Shop changed = (Shop) shopService.queryById(shopId).getData();
            assertEquals("LifePulse 更新后", changed.getName());
        } finally {
            if (shopId != 0) shops.deleteById(shopId);
            // Wait briefly for the pre-existing delayed-double-delete task to finish.
            Thread.sleep(100);
            shopLocalCache.invalidate(shopId);
            redis.delete(Arrays.asList(CACHE_SHOP_KEY + shopId, LOCK_SHOP_KEY + shopId));
        }
    }

}
