package com.lifepulse;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import com.lifepulse.dto.Result;
import com.lifepulse.dto.UserDTO;
import com.lifepulse.entity.Blog;
import com.lifepulse.entity.Shop;
import com.lifepulse.entity.ShopType;
import com.lifepulse.service.IShopService;
import com.lifepulse.service.IShopTypeService;
import com.lifepulse.service.impl.BlogServiceImpl;
import com.lifepulse.utils.CacheClient;
import com.lifepulse.utils.RedisConstants;
import com.lifepulse.utils.RedisData;
import com.lifepulse.utils.UserHolder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import cn.hutool.json.JSONUtil;
import org.springframework.data.redis.domain.geo.GeoReference;

import jakarta.annotation.Resource;
import java.time.LocalDateTime;
import java.util.stream.Collectors;

@SpringBootTest

public class ShopCacheTest {
    @Resource
    private IShopTypeService shopTypeService;
    @Autowired
    private IShopService shopService;
    @Autowired
private BlogServiceImpl blogService;
    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private CacheClient cacheClient;

    @Test
    public void testCacheAllShops() {
        // 1. 从数据库中查询所有店铺信息
        List<Shop> shopList = shopService.list();

        // 2. 遍历店铺列表，将每个店铺的信息写入Redis
        for (Shop shop : shopList) {
            // 生成Redis键
            String key = RedisConstants.CACHE_SHOP_KEY + shop.getId();

            // 将店铺信息写入Redis，并设置逻辑过期时间
            cacheClient.setWithLogicalExpire(key, shop, RedisConstants.CACHE_SHOP_TTL, TimeUnit.HOURS);
        }

        System.out.println("All shop information has been cached to Redis.");
    }
    @Test

    void testColdCacheFailureReleasesLock() {

        Long testId = -10001L;
        String cacheKey = "study:cache:shop:" + testId;
        String lockKey = RedisConstants.LOCK_SHOP_KEY + testId;

        stringRedisTemplate.delete(Arrays.asList(cacheKey, lockKey));
        // 测试开始前，确认测试缓存和锁都不存在
        assertNull(stringRedisTemplate.opsForValue().get(cacheKey));
        assertNull(stringRedisTemplate.opsForValue().get(lockKey));

        RuntimeException error = assertThrows(RuntimeException.class, () -> {


            cacheClient.queryWithLogicalExpire(
                    "study:cache:shop:",  // 测试专用缓存前缀
                    -10001L,             // 测试专用 ID
                    Shop.class,
                    shopId -> {
                        // 缓存工具执行到“查库”时，应该已经拿到了锁
                        assertNotNull(stringRedisTemplate.opsForValue().get(lockKey));
                        throw new RuntimeException("模拟查库失败");
                    },
                    10L,
                    TimeUnit.MINUTES
            );
        });

        assertEquals("模拟查库失败", error.getMessage());


        assertNull(stringRedisTemplate.opsForValue().get(lockKey));
        stringRedisTemplate.delete(Arrays.asList(cacheKey, lockKey));

    }

    @Test
    void testUnlockWithWrongTokenKeepsLock() {
        String lockKey = "study:lock:unlock-test";
        stringRedisTemplate.opsForValue()
                .set(lockKey, "token-B", 30, TimeUnit.SECONDS);
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("unLock.lua"));
        script.setResultType(Long.class);

        //使用错误 token 尝试解锁
        stringRedisTemplate.execute(
                script  ,
                Collections.singletonList(lockKey),
              "token-A"
        );
        // 最后检查 token-B 仍在
        assertEquals("token-B", stringRedisTemplate.opsForValue().get(lockKey));
    }
    @Test
    void testUnlockWithMatchingTokenDeletesLock() {
        String lockKey = "study:lock:unlock-match-test";
        stringRedisTemplate.opsForValue()
                .set(lockKey, "token-A", 30, TimeUnit.SECONDS);
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("unLock.lua"));
        script.setResultType(Long.class);
        stringRedisTemplate.execute(
                script,
                Collections.singletonList(lockKey),
                "token-A"
        );
        assertNull(stringRedisTemplate.opsForValue().get(lockKey));
    }
    @Test
    void testUnlockWhenLockAbsentReturnsZero() {
        String lockKey = "study:lock:unlock-test1";
        assertNull(stringRedisTemplate.opsForValue().get(lockKey));
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("unLock.lua"));
        script.setResultType(Long.class);
        Long result =  stringRedisTemplate.execute(
                script,
                Collections.singletonList(lockKey),
                "token-A"
        );
        assertEquals(0L, result);
        assertNull(stringRedisTemplate.opsForValue().get(lockKey));
    }
    @Test
    void testLogicalExpireRebuildFailureReleasesLock() throws InterruptedException {
        Long testId = -10001L;
        String cacheKey1 = "study:cache:shop:" + testId;
        String lockKey1= RedisConstants.LOCK_SHOP_KEY + testId;
        Shop oldShop = new Shop();
        oldShop.setId(testId);
        RedisData redisData = new RedisData();
        redisData.setData(oldShop);
        redisData.setExpireTime(LocalDateTime.now().minusMinutes(1));

        stringRedisTemplate.opsForValue().set(
                cacheKey1,
                JSONUtil.toJsonStr(redisData)
        );

        assertNull(stringRedisTemplate.opsForValue().get(lockKey1));
        CountDownLatch lockAcquired = new CountDownLatch(1);
        Shop result =cacheClient.queryWithLogicalExpire("study:cache:shop:", testId, Shop.class,shopId -> {
            assertNotNull(stringRedisTemplate.opsForValue().get(lockKey1));
            lockAcquired.countDown();
            throw new RuntimeException("模拟异步查库失败");
        }, RedisConstants.CACHE_SHOP_TTL, TimeUnit.HOURS);
        assertEquals(testId, result.getId());

        int maxAttempts = 40;
        assertTrue(lockAcquired.await(1, TimeUnit.SECONDS));
            for (int attempt = 0; attempt < maxAttempts; attempt++) {
                String lockValue = stringRedisTemplate.opsForValue().get(lockKey1);
                if (lockValue == null) {
                    break;
                }

                Thread.sleep(50);
            }

        assertNull(stringRedisTemplate.opsForValue().get(lockKey1));

    }
@Test
    void testUpdateShopDeletesCacheAndReloads() throws InterruptedException {

        Shop originalShop = shopService.getById(1L);
        assertNotNull(originalShop);
    String cacheKey = RedisConstants.CACHE_SHOP_KEY + originalShop.getId();
        Shop updatedShop = new Shop();
        updatedShop.setId(originalShop.getId());
        updatedShop.setName(originalShop.getName() + "-test");
        try {

    cacheClient.setWithLogicalExpire(
            cacheKey,
            originalShop,
            RedisConstants.CACHE_SHOP_TTL,
            TimeUnit.MINUTES
    );
            assertNotNull(stringRedisTemplate.opsForValue().get(cacheKey));
            shopService.update(updatedShop);
            assertNull(stringRedisTemplate.opsForValue().get(cacheKey));
            Thread.sleep(100);
            Result queryResult = shopService.queryById(originalShop.getId());
            assertTrue(queryResult.getSuccess());

            Shop queriedShop = (Shop) queryResult.getData();
            assertEquals(updatedShop.getName(), queriedShop.getName());

            assertNotNull(stringRedisTemplate.opsForValue().get(cacheKey));

        }
        finally {

            shopService.update(originalShop);
            stringRedisTemplate.delete(cacheKey);

        }
    }
    @Test
    void testDelayedDoubleDeleteRemovesStaleRewrite() throws InterruptedException {
        Shop originalShop = shopService.getById(1L);
        assertNotNull(originalShop);

        String cacheKey = RedisConstants.CACHE_SHOP_KEY + originalShop.getId();

        Shop updatedShop = new Shop();
        updatedShop.setId(originalShop.getId());
        updatedShop.setName(originalShop.getName() + "-test");

        try {
            // 1. 准备旧缓存
            cacheClient.setWithLogicalExpire(
                    cacheKey,
                    originalShop,
                    RedisConstants.CACHE_SHOP_TTL,
                    TimeUnit.MINUTES
            );
            assertNotNull(stringRedisTemplate.opsForValue().get(cacheKey));

            // 2. 更新数据库，并执行第一次删除
            shopService.update(updatedShop);
            assertNull(stringRedisTemplate.opsForValue().get(cacheKey));

            // 3. 模拟其他线程把旧数据重新写回缓存
            stringRedisTemplate.opsForValue().set(cacheKey, "stale-data");

            // 4. 轮询等待后台第二次删除
            int maxAttempts = 40;
            for (int attempt = 0; attempt < maxAttempts; attempt++) {
                if (stringRedisTemplate.opsForValue().get(cacheKey) == null) {
                    break;
                }
                Thread.sleep(20);
            }
            // 5. 最终缓存应该再次为空
            assertNull(stringRedisTemplate.opsForValue().get(cacheKey));

        } finally {
            // 恢复数据库和测试环境
            shopService.update(originalShop);
            stringRedisTemplate.delete(cacheKey);
        }
    }

@Test
   void testLogicalExpireRebuildSuccessReturnsStaleThenRefreshesCache() throws InterruptedException {
    Long testId = -10002L;
    String cacheKey1 = "study:cache:shop:" + testId;
    String lockKey1 = RedisConstants.LOCK_SHOP_KEY + testId;
    Shop oldShop = new Shop();
    oldShop.setId(testId);
    oldShop.setName("旧店铺");
    Shop updatedShop = new Shop();
    updatedShop.setId( oldShop.getId());
    updatedShop.setName( "新店铺");
    RedisData redisData = new RedisData();
    redisData.setData(oldShop);
    redisData.setExpireTime(LocalDateTime.now().minusMinutes(1));

    stringRedisTemplate.opsForValue().set(
            cacheKey1,
            JSONUtil.toJsonStr(redisData)
    );

    assertNull(stringRedisTemplate.opsForValue().get(lockKey1));
    CountDownLatch rebuildStarted= new CountDownLatch(1);

    Shop result =cacheClient.queryWithLogicalExpire("study:cache:shop:", testId, Shop.class,shopId -> {
        assertNotNull(stringRedisTemplate.opsForValue().get(lockKey1));
        rebuildStarted.countDown();
        return updatedShop ;
    }, RedisConstants.CACHE_SHOP_TTL, TimeUnit.HOURS);
    assertEquals("旧店铺", result.getName()); // 主线程先返回旧数据
    assertTrue(rebuildStarted.await(2, TimeUnit.SECONDS));

    int maxAttempts = 40;

    for (int attempt = 0; attempt < maxAttempts; attempt++) {
        String latestJson = stringRedisTemplate.opsForValue().get(cacheKey1);
        if (StrUtil.isNotBlank(latestJson)) {
            RedisData latest = JSONUtil.toBean(latestJson, RedisData.class);
            Shop latestShop = JSONUtil.toBean((JSONObject) latest.getData(), Shop.class);

            if ("新店铺".equals(latestShop.getName())
                    && latest.getExpireTime().isAfter(LocalDateTime.now())) {
                break;
            }
        }
        Thread.sleep(50);
    }
    String finalJson = stringRedisTemplate.opsForValue().get(cacheKey1);
    assertTrue(StrUtil.isNotBlank(finalJson)); // 确认缓存仍有可解析的内容；新数据由后续断言验证

    RedisData finalData = JSONUtil.toBean(finalJson, RedisData.class);
    Shop finalShop = JSONUtil.toBean((JSONObject) finalData.getData(), Shop.class);

    assertEquals("新店铺", finalShop.getName());
    assertTrue(finalData.getExpireTime().isAfter(LocalDateTime.now()));
    for (int attempt = 0; attempt < 40; attempt++) {
        if (stringRedisTemplate.opsForValue().get(lockKey1) == null) {
            break;
        }
        Thread.sleep(50);
    }
    assertNull(stringRedisTemplate.opsForValue().get(lockKey1));
}



@Test
void testRightPushPreservesOrder(){

     String testKey = "study:shop-type:list:test";
    stringRedisTemplate.delete(testKey); // 清除上次运行可能残留的数据
    try {
        stringRedisTemplate.opsForList().rightPush(testKey,"A");
        stringRedisTemplate.opsForList().rightPush(testKey,"B");
        stringRedisTemplate.opsForList().rightPush(testKey,"C");
        List<String> shopTypeJson = stringRedisTemplate.opsForList().range(testKey, 0, -1);
        assertEquals(Arrays.asList("A", "B", "C"), shopTypeJson);
    } finally {
        stringRedisTemplate.delete(testKey); // 断言失败也清理测试数据
    }

}

@Test
    void testhuancunweimingzhong(){
    String testKey = RedisConstants.SHOP_TYPE_KEY;
    stringRedisTemplate.delete(testKey);


    try {
        Result result=shopTypeService.querySort();
        assertTrue(result.getSuccess());
        List<ShopType> returnedTypes = (List<ShopType>) result.getData();

        List<String> cachedJson = stringRedisTemplate.opsForList()
                .range(testKey, 0, -1);
        assertNotNull(cachedJson);
        assertFalse(cachedJson.isEmpty());
        assertEquals(returnedTypes.size(), cachedJson.size());

        List<ShopType> shopTypes = cachedJson.stream()
                .map(shopType -> JSONUtil.toBean(shopType, ShopType.class))
                .collect(Collectors.toList());
        assertEquals(returnedTypes,shopTypes);
    }finally {
        stringRedisTemplate.delete(testKey);
    }

}
@Test
    void testhuancunmingzhong(){
    String testKey = RedisConstants.SHOP_TYPE_KEY;
    stringRedisTemplate.delete(testKey);

    try {
        ShopType cachedType = new ShopType();
        cachedType.setId(-10001L); // id 是 Long，用 L 后缀
        cachedType.setName("缓存命中测试分类");
        cachedType.setSort(1);
        String json = JSONUtil.toJsonStr( cachedType);
        stringRedisTemplate.opsForList().rightPush(testKey,json);
        Result result = shopTypeService.querySort();
        assertTrue(result.getSuccess());
        List<ShopType> returnedTypes = (List<ShopType>) result.getData();
        assertEquals(1, returnedTypes.size());
        assertEquals(-10001L, returnedTypes.get(0).getId());
        assertEquals("缓存命中测试分类", returnedTypes.get(0).getName());
    }finally {
        stringRedisTemplate.delete(testKey);

    }
}

    @Test
    void testQuerySortCacheMissSetsTtl() {
        String testKey = RedisConstants.SHOP_TYPE_KEY;
        stringRedisTemplate.delete(testKey);

        try {
            Result result = shopTypeService.querySort();

            assertTrue(result.getSuccess());
            assertNotNull(stringRedisTemplate.opsForList().range(testKey, 0, -1));

            Long ttl = stringRedisTemplate.getExpire(
                    testKey,
                    TimeUnit.SECONDS
            );

            assertTrue(ttl > 0 && ttl <= 30 * 60);
        } finally {
            stringRedisTemplate.delete(testKey);
        }
    }

    @Test
    void testSet() {

        String key1="study:follow:1";
        String key2="study:follow:2";
    try {
        stringRedisTemplate.delete(key1);
        stringRedisTemplate.delete(key2);
        stringRedisTemplate.opsForSet().add(key1,"2","3","4");
        stringRedisTemplate.opsForSet().add(key2,"3","4","5");
        stringRedisTemplate.opsForSet().add(key1,"3");
        assertEquals(3, stringRedisTemplate.opsForSet().size(key1));
        Set<String> commonIds = stringRedisTemplate.opsForSet()
                .intersect(key1, key2);
        assertEquals(2, commonIds.size());
        assertTrue(commonIds.contains("3"));
        assertTrue(commonIds.contains("4"));
    }finally {
        stringRedisTemplate.delete(key1);
        stringRedisTemplate.delete(key2);
    }

    }


@Test
    void testZSet() {
    String key="study:blog:liked:10";
        try {
            stringRedisTemplate.delete(key);
            stringRedisTemplate.opsForZSet().add(key, "2", 100);
            stringRedisTemplate.opsForZSet().add(key, "3", 200);
            stringRedisTemplate.opsForZSet().add(key, "2", 300);
            assertEquals(2, stringRedisTemplate.opsForZSet().size(key));
            Double score = stringRedisTemplate.opsForZSet().score(key, "2");
            assertEquals(300.0, score);
            Set<String> ids = stringRedisTemplate.opsForZSet().reverseRange(key, 0, 1);
            List<String> idList = new ArrayList<>(ids);
            assertEquals("2", idList.get(0));
            assertEquals("3", idList.get(1));
        }finally {
            stringRedisTemplate.delete(key);
        }

}

@Test
    void testbloglike() {
    String key = RedisConstants.BLOG_LIKED_KEY + 4L;

    UserDTO user = new UserDTO();
    user.setId(1L);
    UserHolder.saveUser(user);

    boolean likedByTest = false;
    try {
        Double score = stringRedisTemplate.opsForZSet().score(key, "1");
        assertNull(score);

        Blog before = blogService.getById(4L);
        assertNotNull(before);
        Integer originalLiked = before.getLiked();

        blogService.updateLike(4L);
        likedByTest = true;

        Blog after = blogService.getById(4L);
        assertEquals(originalLiked + 1, after.getLiked());
        assertNotNull(stringRedisTemplate.opsForZSet().score(key, "1"));
    } finally {
        if (likedByTest
                && stringRedisTemplate.opsForZSet().score(key, "1") != null) {
            blogService.updateLike(4L);
        }
        UserHolder.removeUser();
    }


}

    @Test
    void testCancelBlogLike() {
        Long blogId = 4L;
        Long userId = 1L;
        String key = RedisConstants.BLOG_LIKED_KEY + blogId;

        UserDTO user = new UserDTO();
        user.setId(userId);
        UserHolder.saveUser(user);

        boolean wasLiked = false;

        try {
            Double oldScore = stringRedisTemplate.opsForZSet()
                    .score(key, userId.toString());
            wasLiked = oldScore != null;

            // 如果原本未点赞，先准备成“已点赞”状态
            if (!wasLiked) {
                blogService.updateLike(blogId);
            }

            Blog beforeCancel = blogService.getById(blogId);
            assertNotNull(beforeCancel);
            Integer likedBeforeCancel = beforeCancel.getLiked();

            // 执行取消点赞
            blogService.updateLike(blogId);

            Blog afterCancel = blogService.getById(blogId);
            assertEquals(likedBeforeCancel - 1, afterCancel.getLiked());
            assertNull(stringRedisTemplate.opsForZSet()
                    .score(key, userId.toString()));

        } finally {
            // 恢复测试前的状态
            Double currentScore = stringRedisTemplate.opsForZSet()
                    .score(key, userId.toString());

            if (wasLiked && currentScore == null) {
                // 测试前已点赞，现在重新点赞恢复
                blogService.updateLike(blogId);
            } else if (!wasLiked && currentScore != null) {
                // 测试前未点赞，现在取消点赞恢复
                blogService.updateLike(blogId);
            }

            UserHolder.removeUser();
        }
    }
    @Test
    void testFeedScrollPagination() {
        String key = "study:feed:scroll:test";
        try {
            stringRedisTemplate.delete(key);

            // TODO 1：写入 4 个 member：1、2、3、4
            // score 分别是：1000、900、900、800
            stringRedisTemplate.opsForZSet().add(key, "1", 1000);
            stringRedisTemplate.opsForZSet().add(key, "2", 900);
            stringRedisTemplate.opsForZSet().add(key, "3", 900);
            stringRedisTemplate.opsForZSet().add(key, "4", 800);
            // 第一页：score <= 1000，跳过 0 条，取 2 条
            Set<ZSetOperations.TypedTuple<String>> firstPage =
                    stringRedisTemplate.opsForZSet()
                            .reverseRangeByScoreWithScores(key, 0, 1000, 0, 2);

            assertNotNull(firstPage);
            assertEquals(2, firstPage.size());

            // TODO 2：遍历 firstPage，算出下一页的 minTime 和 offset
            long minTime = 0;
            int offset = 1;

            for (ZSetOperations.TypedTuple<String> tuple : firstPage) {
                long time = tuple.getScore().longValue();

                if (time == minTime) {
                    offset++;
                } else {
                    minTime = time;
                    offset = 1;
                }
            }
            // TODO 3：用 max=minTime、offset 查询第二页，仍取 2 条
            Set<ZSetOperations.TypedTuple<String>> secondPage =
                    stringRedisTemplate.opsForZSet()
                            .reverseRangeByScoreWithScores(key, 0, minTime, offset, 2);

            // TODO 4：取出两页的 member，断言没有重复，并且合起来正好是 1、2、3、4
            assertTrue(secondPage.size() ==2);
            List<String> members=new ArrayList<>();
            for (ZSetOperations.TypedTuple<String> tuple : firstPage) {
                members.add(tuple.getValue());
            }
            for (ZSetOperations.TypedTuple<String> tuple : secondPage) {
                members.add(tuple.getValue());
            }
        int size = members.size();
            assertEquals(4, size);
            Set<String> membersSet = new HashSet<>(members);
            assertEquals(4, membersSet.size());
            Set<String> expectedMembers = new HashSet<>(
                    Arrays.asList("1", "2", "3", "4")
            );
            assertEquals(expectedMembers, membersSet);
        } finally {
            stringRedisTemplate.delete(key);
        }
    }



}
