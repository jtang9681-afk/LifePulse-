package com.lifepulse.utils;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.UUID;

import static com.lifepulse.utils.SimpleRedisLock.UNLOCK_SCRIPT;

@Slf4j
@Component
public class CacheClient {
    private final StringRedisTemplate stringRedisTemplate;


    public CacheClient(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }


    public void set(String key, Object value, Long time, TimeUnit unit){
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(value),time,unit);
    }

    public void setWithLogicalExpire(String key,Object value,Long time,TimeUnit unit){
        //设置逻辑过期
        RedisData redisData = new RedisData();
        redisData.setData(value);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(unit.toSeconds(time)));
        //写入redis
        stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonStr(redisData));
    }

    public <R,ID> R queryWithPassThrough(
            String keyPrefix, ID id, Class<R> type, Function<ID,R> dbFallback,Long time,TimeUnit unit){
        String key=keyPrefix+id;
        //1.尝试从Redis查询商铺缓存
        String json = stringRedisTemplate.opsForValue().get(key);
        //2.判断缓存是否存在
        if(StrUtil.isNotBlank(json)) { //判断字符串既不为null，也不是空字符串(""),且也不是空白字符
            //3.存在，返回商铺信息
            return JSONUtil.toBean(json, type);

        }
        //判断是否为空值
        if(json!=null){
            return null;

        }
        //4.不存在，根据id查询数据库
        R r = dbFallback.apply(id);
        //5.判断数据库中是否存在
        if(r==null){
            //6.不存在，返回错误状态码
            stringRedisTemplate.opsForValue().set(key,"",RedisConstants.CACHE_NULL_TTL,TimeUnit.MINUTES);
            return null;
        }
        //7.存在，写入redis，返回商铺信息
       this.set(key,r,time,unit);

        return r;
    }


    public static final ExecutorService CACHE_REBUILD_EXECUTOR= Executors.newFixedThreadPool(10);
    public <R,ID> R queryWithLogicalExpire(
            String keyPrefix,ID id,Class<R> type,Function<ID,R> dbFallback,Long time,TimeUnit unit){
        String key=keyPrefix+id;
        //1.尝试从Redis查询商铺缓存
        String json = stringRedisTemplate.opsForValue().get(key);
        //2.判断缓存是否存在
        if(StrUtil.isBlank(json)) {//判断是否为 null、空字符串或纯空白
            if ("".equals(json)) {
                return null;
            }

            String lockKey = RedisConstants.LOCK_SHOP_KEY + id;
            int maxAttempts = 5;
            for (int attempt = 0; attempt < maxAttempts; attempt++) {

                String latestJson = stringRedisTemplate.opsForValue().get(key);
                if (StrUtil.isNotBlank(latestJson)) {
                    RedisData redisData = JSONUtil.toBean(latestJson, RedisData.class);
                    R shop = JSONUtil.toBean((JSONObject) redisData.getData(), type);
                    return shop;
                } else if ("".equals(latestJson)) {
                    return null;
                }
                // 未命中有效缓存，尝试获取锁
                String token = UUID.randomUUID().toString();
                if (tryLock(lockKey,token)) {
                    // 拿锁后再次检查缓存，避免重复回源

                    try {
                        String json1 = stringRedisTemplate.opsForValue().get(key);
                        if (StrUtil.isNotBlank(json1)) {
                            RedisData redisData = JSONUtil.toBean(json1, RedisData.class);
                            R shop = JSONUtil.toBean((JSONObject) redisData.getData(), type);
                            return shop;
                        } else if ("".equals(json1)) {
                            return null;
                        } else {
                            log.info("冷缓存回源：key={}, thread={}",
                                    key, Thread.currentThread().getName());

                            R r1 = dbFallback.apply(id);
                            if (r1 == null) {
                                stringRedisTemplate.opsForValue().set(key, "", RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
                                return null;
                            } else {
                                this.setWithLogicalExpire(key, r1, time, unit);
                            }
                            return r1;
                        }
                    } finally {
                        unLock(lockKey, token);
                    }
                }
                // 没拿到锁，且还有下一次尝试，才等待
                if (attempt < maxAttempts - 1) {
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("缓存查询等待被中断", e);
                    }
                }
            }

            throw new IllegalStateException("服务繁忙，请稍后重试");
        }

        //4.存在，将json反序列化为对象
        RedisData redisData = JSONUtil.toBean(json, RedisData.class);
        R shop = JSONUtil.toBean((JSONObject) redisData.getData(),type);
        LocalDateTime expireTime = redisData.getExpireTime();
        //5.判断是否过期
        if(expireTime.isAfter(LocalDateTime.now())) {
            //5.1.未过期，直接返回店铺信息
            return shop;
        }
        //5.2.已过期，需要返回缓存重建
        //6.缓存重建
        //6.1.获取互斥锁
        String lockKey=RedisConstants.LOCK_SHOP_KEY+id;
        String token = UUID.randomUUID().toString();
        boolean isLock = tryLock(lockKey,token);
        //6.2.判断是否获取锁成功
        if(isLock){
            //  6.3.成功，开启独立线程实现缓存重建
            CACHE_REBUILD_EXECUTOR.submit(()->{
                try {
                   //查询数据库
                    R r1= dbFallback.apply(id);
                    //写入redis
                    this.setWithLogicalExpire(key,r1,time,unit);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }finally {
                    //释放锁：必须释放 lockKey，而非缓存键 key
                    unLock(lockKey, token);
                }
            });
        }

        //6.4.返回过期的商铺信息
        return shop;

    }
    /**
     * 创建锁
     * @param key
     * @return
     */
    private boolean tryLock(String key, String token){
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key,token, 10, TimeUnit.SECONDS);
        return BooleanUtil.isTrue(flag);
    }

    /**
     * 封闭锁
     * @param key
     */
    private void unLock(String key, String token) {
     stringRedisTemplate.execute(
             UNLOCK_SCRIPT,
     Collections.singletonList(key),
           token
         );
     }
}
