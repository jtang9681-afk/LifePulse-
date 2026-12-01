package com.lifepulse;

import com.lifepulse.dto.Result;
import com.lifepulse.dto.UserDTO;
import com.lifepulse.entity.SeckillVoucher;
import com.lifepulse.entity.Shop;
import com.lifepulse.listener.SeckillVoucherListener;
import com.lifepulse.service.ISeckillVoucherService;
import com.lifepulse.service.IVoucherOrderService;
import com.lifepulse.service.impl.ShopServiceImpl;
import com.lifepulse.service.impl.UserServiceImpl;
import com.lifepulse.utils.CacheClient;
import com.lifepulse.utils.RedisConstants;
import com.lifepulse.utils.RedisIdWorker;
import com.lifepulse.utils.UserHolder;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.support.converter.AbstractMessageConverter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.domain.geo.GeoReference;

import jakarta.annotation.Resource;
import java.awt.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.stream.Collectors;

import static com.lifepulse.utils.RedisConstants.SHOP_GEO_KEY;
import static com.lifepulse.utils.RedisConstants.USER_SIGN_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.springframework.core.io.ClassPathResource;
import com.lifepulse.entity.VoucherOrder;
import com.rabbitmq.client.Channel;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.MessageConverter;
import static org.mockito.Mockito.mock;
import java.util.Arrays;
@SpringBootTest
class LifePulseApplicationTests {
    @Resource
    private ShopServiceImpl shopService;

    @Resource
    private RedisIdWorker redisIdWorker;
    @Resource
    private CacheClient client;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private MessageConverter messageConverter;
    private ExecutorService es= Executors.newFixedThreadPool(500);
    @Autowired
    private UserServiceImpl userService;
    @Resource
    private SeckillVoucherListener seckillVoucherListener;

    @Resource
    private ISeckillVoucherService seckillVoucherService;

    @Resource
    private IVoucherOrderService voucherOrderService;

    @Test
    void testSaveShop() throws InterruptedException {
        Shop shop = shopService.getById(1L);
        client.setWithLogicalExpire(RedisConstants.CACHE_SHOP_KEY+1L,shop,30L, TimeUnit.MINUTES);

    }

    @Test
    void testIdWorker() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(300);
        Runnable task=()->{
            for (int i = 0; i < 100; i++) {
                Long id = redisIdWorker.nextId("order");
                System.out.println("id = "+id);
            }
            latch.countDown();
        };
        long begin=System.currentTimeMillis();
        for (int i = 0; i < 300; i++) {
            es.submit(task);
        }
        latch.await();

        long end=System.currentTimeMillis();
        System.out.println("time："+(end-begin));
    }
    //导入redisgeo店铺数据
    @Test
    void loadShopDate(){
        //1.查询店铺信息
        List<Shop> list = shopService.list();
        //2.把店铺分组，按照typeId分组，id一致的放到一个集合
        Map<Long, List<Shop>> map = list.stream().collect(Collectors.groupingBy(Shop::getTypeId));
        //3.分批完成写入redis
        for (Map.Entry<Long, List<Shop>> entry : map.entrySet()) {
            //获取类型id
            Long typeId = entry.getKey();
            //获取同类型店铺集合
            List<Shop>  value = entry.getValue();

            String key=SHOP_GEO_KEY+typeId;
            List<RedisGeoCommands.GeoLocation<String>> locations=new ArrayList<>();
            for (Shop shop : value) {
                locations.add(new RedisGeoCommands.GeoLocation<>(
                        shop.getId().toString(),
                        new Point(shop.getX(),shop.getY())
                ));
            }
            //写入redis
            stringRedisTemplate.opsForGeo().add(key,locations);
        }
    }


    @Test
    void testRedisGeo() {
        String key = "study:shop:geo:test";
        try {
            stringRedisTemplate.delete(key);

            // 搜索中心：北京附近
            double centerX = 116.400;
            double centerY = 39.900;

            // TODO：写入 near、far 两家店铺，以及一家具备超出 5 公里距离的店铺
            // stringRedisTemplate.opsForGeo().add(key, "near", new Point(...));
            stringRedisTemplate.opsForGeo().add(
                    key, new Point(116.401, 39.900), "near");
            stringRedisTemplate.opsForGeo().add(
                    key, new Point(116.410, 39.900), "far");
            stringRedisTemplate.opsForGeo().add(
                    key, new Point(116.500, 39.900), "outside");
            GeoResults<RedisGeoCommands.GeoLocation<String>> results =
                    stringRedisTemplate.opsForGeo().search(
                            key,
                            GeoReference.fromCoordinate(centerX, centerY),
                            new Distance(5000),
                            RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs()
                                    .includeDistance()
                                    .sortAscending()
                                    .limit(10)
                    );

            // TODO：检查结果数量、member 顺序和距离
            List<GeoResult<RedisGeoCommands.GeoLocation<String>>> list = results.getContent();
            assertEquals(2, list.size());
            assertEquals("near", list.get(0).getContent().getName());
            assertEquals("far", list.get(1).getContent().getName());
            assertTrue(list.get(0).getDistance().getValue() < list.get(1).getDistance().getValue());
        } finally {
            stringRedisTemplate.delete(key);
        }
    }


    @Test
    void testBitmap() {
        Long testId = -10001L;
        UserDTO user=new UserDTO();
        user.setId(testId);
        LocalDateTime now = LocalDateTime.now();
        String keySuffix = now.format(DateTimeFormatter.ofPattern(":yyyyMM"));
        String key = USER_SIGN_KEY + testId + keySuffix;


        try {
            UserHolder.saveUser(user);
            stringRedisTemplate.opsForValue().setBit(key, now.getDayOfMonth()-1, false);
            stringRedisTemplate.opsForValue().setBit(key, now.getDayOfMonth()-2, true);
            stringRedisTemplate.opsForValue().setBit(key, now.getDayOfMonth()-3, true);
            Result result= userService.signCount();
            assertEquals(0,result.getData());

        }finally {
            stringRedisTemplate.delete(key);
            UserHolder.removeUser();
        }

    }
    @Test
    void testBitmap1() {
        Long testId = -10001L;
        UserDTO user=new UserDTO();
        user.setId(testId);
        LocalDateTime now = LocalDateTime.now();
        String keySuffix = now.format(DateTimeFormatter.ofPattern(":yyyyMM"));
        String key = USER_SIGN_KEY + testId + keySuffix;


        try {
            //stringRedisTemplate.opsForValue().setBit(key, now.getDayOfMonth()-1, false);
            //stringRedisTemplate.opsForValue().setBit(key, now.getDayOfMonth()-2, true);
            //stringRedisTemplate.opsForValue().setBit(key, now.getDayOfMonth()-3, true);
            stringRedisTemplate.delete(key);
            UserHolder.saveUser(user);
            Result result= userService.signCount();
            assertEquals(0,result.getData());

        }finally {
            stringRedisTemplate.delete(key);
            UserHolder.removeUser();
        }

    }





    @Test
    void testSeckillLua() {
        String stockKey = "study:seckill:stock:test";
        String orderKey = "study:seckill:order:test";
        String userId = "1";

        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("seckill-study.lua"));
        script.setResultType(Long.class);

        try {
            stringRedisTemplate.delete(Arrays.asList(stockKey, orderKey));
            stringRedisTemplate.opsForValue().set(stockKey, "2");

            Long result = stringRedisTemplate.execute(
                    script, // 脚本对象
                    Arrays.asList(stockKey,orderKey), // 按顺序传入两个 key，用 Arrays.asList(...)
                         userId// 当前用户 ID
            );

            assertEquals(Long.valueOf(0L), result);
            assertEquals("1",
                    stringRedisTemplate.opsForValue().get(stockKey));
            assertEquals(Boolean.TRUE,
                    stringRedisTemplate.opsForSet()
                            .isMember(orderKey, userId));
        } finally {
            stringRedisTemplate.delete(Arrays.asList(stockKey, orderKey));
        }
    }
  @Test
    void testSeckillLua2() {

      String stockKey = "study:seckill:stock:test";
      String orderKey = "study:seckill:order:test";
      String userId = "1";

      DefaultRedisScript<Long> script = new DefaultRedisScript<>();
      script.setLocation(new ClassPathResource("seckill-study.lua"));
      script.setResultType(Long.class);

      try {
          stringRedisTemplate.delete(Arrays.asList(stockKey, orderKey));
          stringRedisTemplate.opsForValue().set(stockKey, "2");
          Long result = stringRedisTemplate.execute(
                  script, // 脚本对象
                  Arrays.asList(stockKey,orderKey), // 按顺序传入两个 key，用 Arrays.asList(...)
                  userId// 当前用户 ID
          );
          Long repeatedResult = stringRedisTemplate.execute(
                  script, // 脚本对象
                  Arrays.asList(stockKey,orderKey), // 按顺序传入两个 key，用 Arrays.asList(...)
                  userId// 当前用户 ID
          );
          assertEquals(Long.valueOf(0L), result);
          assertEquals(Long.valueOf(2L), repeatedResult);
          assertEquals("1",
                  stringRedisTemplate.opsForValue().get(stockKey));
          assertEquals(Boolean.TRUE,
                  stringRedisTemplate.opsForSet()
                          .isMember(orderKey, userId));
      } finally {
          stringRedisTemplate.delete(Arrays.asList(stockKey, orderKey));
      }

  }

  @Test
    void testSeckillLuaStockEmpty() {

      String stockKey = "study:seckill:stock:test";
      String orderKey = "study:seckill:order:test";
      String userId = "1";

      DefaultRedisScript<Long> script = new DefaultRedisScript<>();
      script.setLocation(new ClassPathResource("seckill-study.lua"));
      script.setResultType(Long.class);

      try {
          stringRedisTemplate.delete(Arrays.asList(stockKey, orderKey));
          stringRedisTemplate.opsForValue().set(stockKey, "0");

          Long result = stringRedisTemplate.execute(
                  script, // 脚本对象
                  Arrays.asList(stockKey,orderKey), // 按顺序传入两个 key，用 Arrays.asList(...)
                  userId// 当前用户 ID
          );

          assertEquals(Long.valueOf(1L), result);
          assertEquals("0",
                  stringRedisTemplate.opsForValue().get(stockKey));
          assertEquals(Boolean.FALSE,
                  stringRedisTemplate.opsForSet()
                          .isMember(orderKey, userId));
      } finally {
          stringRedisTemplate.delete(Arrays.asList(stockKey, orderKey));
      }

  }

  @Test
    void testshiwu() {
        Long voucherId = 900000001L;
        Long orderId = -100000L;
   try {

    SeckillVoucher seckillVoucher = new SeckillVoucher();
    seckillVoucher.setVoucherId(voucherId);
    seckillVoucher.setStock(0);
       LocalDateTime now = LocalDateTime.now();
       seckillVoucher.setBeginTime(now.minusDays(1));
       seckillVoucher.setEndTime(now.plusDays(1));
    VoucherOrder order = new VoucherOrder();
    order.setId(orderId);
    order.setUserId(1L);
    order.setVoucherId(voucherId);
    Message message = messageConverter.toMessage(order, new MessageProperties());
    Channel channel = mock(Channel.class);
    seckillVoucherService.save(seckillVoucher);
    seckillVoucherListener.receivedA(message, channel);

    assertNull(voucherOrderService.getById(orderId));

    assertEquals(
            Integer.valueOf(0),
            seckillVoucherService.getById(voucherId).getStock()
    );
    }finally {

      voucherOrderService.removeById(orderId);
       seckillVoucherService.removeById(voucherId);
}

    }


}
