package com.lifepulse.service.impl;

import com.github.benmanes.caffeine.cache.Cache;
import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lifepulse.dto.Result;
import com.lifepulse.entity.Shop;
import com.lifepulse.mapper.ShopMapper;
import com.lifepulse.service.IShopService;
import com.lifepulse.service.ShopBloomFilterService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.lifepulse.utils.CacheClient;
import com.lifepulse.utils.AfterCommit;
import com.lifepulse.utils.RedisData;
import com.lifepulse.utils.SystemConstants;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.Resource;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static com.lifepulse.utils.CacheClient.CACHE_REBUILD_EXECUTOR;
import static com.lifepulse.utils.RedisConstants.*;

import java.util.concurrent.RejectedExecutionException;
import org.springframework.beans.factory.annotation.Value;
@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    // 仅用于本机压测；默认不绕过缓存
    @Value("${lifepulse.benchmark.shop-cache-bypass:false}")
    private boolean shopCacheBypass = false;
    @Resource
    private CacheClient clientClient;

    @Resource
    private Cache<Long, Shop> shopLocalCache;
    @Resource
    private ShopBloomFilterService shopBloomFilterService;

    @Override
    public boolean save(Shop entity) {
        boolean saved = super.save(entity);
        if (saved) {
            shopBloomFilterService.add(entity.getId());
        }
        return saved;
    }

    @Override
    public Result queryById(Long id) {
        // 本地压测：绕过缓存及布隆过滤器，直接查数据库
        if (shopCacheBypass) {
            Shop shop = getById(id);
            if (shop == null) {
                return Result.fail("店铺不存在！");
            }
            return Result.ok(shop);
        }

        // 1. 优先查询本地缓存，命中则不必访问 Redis
        Shop localShop = shopLocalCache.getIfPresent(id);
        if (localShop != null) {
            return Result.ok(BeanUtil.copyProperties(localShop, Shop.class));
        }

        // 2. 本地缓存未命中，再检查布隆过滤器
        if (!shopBloomFilterService.mightContain(id)) {
            return Result.fail("店铺不存在！");
        }

        // 3. 查询 Redis，必要时回源数据库
        Shop shop = clientClient.queryWithLogicalExpire(
                CACHE_SHOP_KEY,
                id,
                Shop.class,
                this::getById,
                CACHE_SHOP_TTL,
                TimeUnit.MINUTES
        );

        if (shop == null) {
            return Result.fail("店铺不存在！");
        }

        // 4. 回填本地缓存
        shopLocalCache.put(id, BeanUtil.copyProperties(shop, Shop.class));
        return Result.ok(shop);
    }

    @Override
    @Transactional
    public Result update(Shop shop) {
        Long id = shop.getId();
        if (id == null) {
            return Result.fail("店铺id不能为空");
        }
        String cacheKey = CACHE_SHOP_KEY + shop.getId();
        // 1.先修改数据库
        if (!updateById(shop)) {
            return Result.fail("店铺不存在或更新失败");
        }
        // 事务提交后再删除两级缓存，保留原有延迟双删实验。
        AfterCommit.run(() -> invalidateShopCache(id, cacheKey));
        return Result.ok();
    }

    private void invalidateShopCache(Long id, String cacheKey) {
        shopLocalCache.invalidate(id);
        stringRedisTemplate.delete(cacheKey);

        try {
            CACHE_REBUILD_EXECUTOR.submit(() -> {
                // 等待
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                // 第二次删除
                shopLocalCache.invalidate(id);
                stringRedisTemplate.delete(cacheKey);
            });
        } catch (RejectedExecutionException e) {
            // 当前线程等待
            try {
                Thread.sleep(50);
            } catch (InterruptedException e1) {
                Thread.currentThread().interrupt();
            }
            // 当前线程第二次删除
            shopLocalCache.invalidate(id);
            stringRedisTemplate.delete(cacheKey);
        }
    }

    @Override
    public Result queryShopByType(Integer typeId, Integer current, Double x, Double y) {
        // 1.是否根据坐标查询
        if (x == null || y == null) {
            // 不需要坐标查询，走数据库查询
            Page<Shop> page = query()
                    .eq("type_id", typeId)
                    .page(new Page<>(current, SystemConstants.DEFAULT_PAGE_SIZE));
            return Result.ok(page.getRecords());
        }
        // 2.计算分页参数
        int from = (current - 1) * SystemConstants.DEFAULT_PAGE_SIZE;
        int end = current * SystemConstants.DEFAULT_PAGE_SIZE;

        // 3.查询redis，按照距离排序，分页。结果：shopId,distance
        String key = SHOP_GEO_KEY + typeId;
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = stringRedisTemplate.opsForGeo()
                .search(
                        key,
                        GeoReference.fromCoordinate(x, y),
                        new Distance(5000),
                        RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs().includeDistance().sortAscending().limit(end)
                );
        if (results == null) {
            return Result.ok(Collections.emptyList());
        }
        // 4.解析出id
        List<GeoResult<RedisGeoCommands.GeoLocation<String>>> list = results.getContent();
        if (list.size() <= from) {
            return Result.ok(Collections.emptyList());
        }
        List<Long> ids = new ArrayList<>(list.size());
        Map<String, Distance> distanceMap = new HashMap<>(list.size());
        list.stream().skip(from).forEach(result -> {
            String shopIdStr = result.getContent().getName();
            ids.add(Long.valueOf(shopIdStr));
            distanceMap.put(shopIdStr, result.getDistance());
        });
        // 5.根据id查询shop
        String idStr = StrUtil.join(",", ids);
        List<Shop> shops = query()
                .in("id", ids).last("order by field(id," + idStr + ")").list();
        for (Shop shop : shops) {
            shop.setDistance(distanceMap.get(shop.getId().toString()).getValue());
        }
        // 6.返回
        return Result.ok(shops);
    }
}
