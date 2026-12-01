package com.lifepulse;

import com.lifepulse.interceptor.LoginInterceptor;
import com.lifepulse.interceptor.RefreshTokenInterceptor;
import com.lifepulse.utils.RedisConstants;
import com.lifepulse.utils.UserHolder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.ReactiveRedisOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
@SpringBootTest
public class LoginTest {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Test
    void test() {

    String testkey = "study:login:token:test";
        Map<String,String> map=new HashMap<>();
        map.put("id","1");
        map.put("nickName","admin");
        stringRedisTemplate.opsForHash().putAll(testkey,map);

        stringRedisTemplate.expire(testkey, 30, TimeUnit.MINUTES);
        Map<Object, Object> entries =
                stringRedisTemplate.opsForHash().entries(testkey);

        assertEquals("1", entries.get("id"));
        assertEquals("admin", entries.get("nickName"));
        Long ttl = stringRedisTemplate.getExpire(testkey, TimeUnit.SECONDS);
        assertTrue(ttl > 0 && ttl <= 30 * 60);

        stringRedisTemplate.delete(testkey);

    }

@Test
void test2()throws Exception{
    MockHttpServletRequest request=new MockHttpServletRequest();
    MockHttpServletResponse response=new MockHttpServletResponse();
    request.addHeader("authorization", "token-A");
    RefreshTokenInterceptor interceptor=new RefreshTokenInterceptor(stringRedisTemplate);
    String testKey = RedisConstants.LOGIN_USER_KEY + "token-A";

    Map<String,String> map=new HashMap<>();
    map.put("id","1");
    map.put("nickName","admin");

    stringRedisTemplate.opsForHash().putAll(testKey, map);
    stringRedisTemplate.expire(testKey, 1, TimeUnit.MINUTES);

    boolean allowed = interceptor.preHandle(
            request,
            response,
            new Object()
    );
    assertTrue(allowed);
    assertNotNull(UserHolder.getUser());
    assertEquals("admin", UserHolder.getUser().getNickName());
    Long ttl = stringRedisTemplate.getExpire(testKey, TimeUnit.SECONDS);
    assertTrue(ttl > 1700 && ttl <= 1800);
    interceptor.afterCompletion(request, response, new Object(), null);

    assertNull(UserHolder.getUser());

    stringRedisTemplate.delete(testKey);

}


@Test
void testMissingToken() throws Exception {
      MockHttpServletRequest request=new MockHttpServletRequest();
      MockHttpServletResponse response=new MockHttpServletResponse();
      RefreshTokenInterceptor interceptor=new RefreshTokenInterceptor(stringRedisTemplate);

    boolean allowed = interceptor.preHandle(
            request,
            response,
            new Object()
    );
    assertTrue(allowed);
    interceptor.afterCompletion(request, response, new Object(), null);
    assertNull(UserHolder.getUser());

}
@Test
void testMissingToken2() throws Exception {
    MockHttpServletRequest request=new MockHttpServletRequest();
    MockHttpServletResponse response=new MockHttpServletResponse();
    RefreshTokenInterceptor interceptor=new RefreshTokenInterceptor(stringRedisTemplate);
   LoginInterceptor loginInterceptor=new LoginInterceptor();



    try {
        boolean refreshAllowed = interceptor.preHandle(request, response, new Object());
        assertTrue(refreshAllowed);
        assertNull(UserHolder.getUser());

        boolean allowed = loginInterceptor.preHandle(
                request,
                response,
                new Object()
        );
        assertFalse(allowed);                 // 拦截器拒绝继续执行
        assertEquals(401, response.getStatus()); // 响应状态码是 401
    } finally {
        interceptor.afterCompletion(request, response, new Object(), null);
    }
    assertNull(UserHolder.getUser());

}

}
