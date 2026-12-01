package com.lifepulse;

import com.lifepulse.ai.AiProviderException;
import com.lifepulse.ai.MockAiProvider;
import com.lifepulse.config.AiProperties;
import com.lifepulse.dto.UserDTO;
import com.lifepulse.dto.ai.*;
import com.lifepulse.entity.Blog;
import com.lifepulse.entity.Shop;
import com.lifepulse.mapper.BlogMapper;
import com.lifepulse.mapper.ShopMapper;
import com.lifepulse.mapper.VoucherMapper;
import com.lifepulse.service.AiService;
import com.lifepulse.utils.UserHolder;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.*;

import java.util.Collections;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.lifepulse.utils.RedisConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiServiceTest {
    private BlogMapper blogs;
    private ShopMapper shops;
    private VoucherMapper vouchers;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> values;
    private ListOperations<String, String> lists;
    private MockAiProvider provider;
    private AiService service;
    private AiProperties properties;
    private Blog blog;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        blogs = mock(BlogMapper.class);
        shops = mock(ShopMapper.class);
        vouchers = mock(VoucherMapper.class);
        redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        lists = mock(ListOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(redis.opsForList()).thenReturn(lists);
        Map<String, String> cache = new HashMap<>();
        when(values.get(anyString())).thenAnswer(invocation -> cache.get(invocation.getArgument(0)));
        doAnswer(invocation -> {
            cache.put(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(values).set(anyString(), anyString(), anyLong(), eq(TimeUnit.SECONDS));
        provider = spy(new MockAiProvider());
        properties = new AiProperties();
        service = new AiService(blogs, shops, vouchers, redis, provider, properties);
        blog = new Blog().setId(4L).setShopId(1L).setTitle("真实标题").setContent("<p>环境安静</p>");
        when(blogs.selectById(4L)).thenReturn(blog);
        when(shops.selectById(1L)).thenReturn(new Shop().setId(1L).setName("真实商户").setAddress("测试地址"));
    }

    @AfterEach
    void cleanup() {
        UserHolder.removeUser();
    }

    @Test
    void analysisUsesRealContextAndCachesProviderResult() {
        BlogAnalysisResult first = service.analyzeBlog(4L);
        BlogAnalysisResult second = service.analyzeBlog(4L);
        assertEquals(first, second);
        ArgumentCaptor<BlogContext> context = ArgumentCaptor.forClass(BlogContext.class);
        verify(provider, times(1)).analyzeBlog(context.capture());
        assertEquals("真实标题", context.getValue().getTitle());
        assertEquals("真实商户", context.getValue().getShopName());
        assertEquals("环境安静", context.getValue().getContent());
        verify(values).set(eq(AI_BLOG_ANALYSIS_KEY + 4L), anyString(), eq(1800L), eq(TimeUnit.SECONDS));
    }

    @Test
    void changedContentOrProviderConfigurationDoesNotReuseCache() {
        service.analyzeBlog(4L);
        blog.setContent("更新后的正文");
        service.analyzeBlog(4L);
        service.analyzeBlog(4L);
        properties.setModel("another-model");
        service.analyzeBlog(4L);
        service.analyzeBlog(4L);
        verify(provider, times(3)).analyzeBlog(any());
    }

    @Test
    void providerFailureIsNotCachedOrReplacedWithSuccess() {
        doThrow(new AiProviderException("服务不可用")).when(provider).analyzeBlog(any());
        assertThrows(AiProviderException.class, () -> service.analyzeBlog(4L));
        verify(values, never()).set(anyString(), anyString(), anyLong(), any(TimeUnit.class));
    }

    @Test
    void nonexistentBlogSkipsProvider() {
        assertThrows(IllegalArgumentException.class, () -> service.analyzeBlog(999L));
        verifyNoInteractions(provider);
    }

    @Test
    void emptyShopDoesNotCallModel() {
        when(blogs.selectList(any())).thenReturn(Collections.emptyList());
        ShopAnalysis result = service.analyzeShop(1L);
        assertTrue(result.isEmpty());
        verify(provider, never()).analyzeShop(any());
    }

    @Test
    void shopSummaryCacheTracksActualInputAndFailureIsNotCached() {
        when(blogs.selectList(any())).thenReturn(Collections.singletonList(blog));
        ShopAnalysis first = service.analyzeShop(1L);
        assertEquals(1, first.getSampleCount());
        assertEquals(Collections.singletonList(4L), first.getSourceBlogIds());
        service.analyzeShop(1L);
        verify(provider, times(1)).analyzeShop(any());
        blog.setContent("更新的内容");
        service.analyzeShop(1L);
        verify(provider, times(2)).analyzeShop(any());
        blog.setContent("再次更新");
        doThrow(new AiProviderException("失败")).when(provider).analyzeShop(any());
        assertThrows(AiProviderException.class, () -> service.analyzeShop(1L));
        verify(values, times(2)).set(eq("ai:shop:analysis:1"), anyString(), anyLong(), eq(TimeUnit.SECONDS));
    }

    @Test
    void addingAndDeletingSelectedBlogRegeneratesSummary() {
        Blog second = new Blog().setId(5L).setShopId(1L).setTitle("另一篇").setContent("新体验");
        when(blogs.selectList(any())).thenReturn(Collections.singletonList(blog))
                .thenReturn(Arrays.asList(second, blog))
                .thenReturn(Collections.singletonList(blog));
        assertEquals(Collections.singletonList(4L), service.analyzeShop(1L).getSourceBlogIds());
        assertEquals(Arrays.asList(5L, 4L), service.analyzeShop(1L).getSourceBlogIds());
        assertEquals(Collections.singletonList(4L), service.analyzeShop(1L).getSourceBlogIds());
        verify(provider, times(3)).analyzeShop(any());
    }

    @Test
    void invalidShopSummaryIsNotCached() {
        when(blogs.selectList(any())).thenReturn(Collections.singletonList(blog));
        doReturn(new ShopAnalysis()).when(provider).analyzeShop(any());
        assertThrows(AiProviderException.class, () -> service.analyzeShop(1L));
        verify(values, never()).set(anyString(), anyString(), anyLong(), any(TimeUnit.class));
    }

    @Test
    void chatDefersBusinessQueriesAndScopesHistoryToOwnerAndShop() {
        UserDTO user = new UserDTO();
        user.setId(7L);
        UserHolder.saveUser(user);
        when(vouchers.queryVoucherOfShop(1L)).thenReturn(Collections.emptyList());
        ChatRequest request = new ChatRequest();
        request.setConversationId("same-id");
        request.setShopId(1L);
        request.setMessage("有优惠券吗");
        ChatResult result = service.chat(request);
        assertEquals("same-id", result.getConversationId());
        assertTrue(result.getAnswer().contains("Mock"));
        verify(lists).range(AI_CHAT_HISTORY_KEY + "7:same-id:1", -20, -1);
        ArgumentCaptor<ChatContext> context = ArgumentCaptor.forClass(ChatContext.class);
        verify(provider).chat(context.capture());
        assertEquals(1L, context.getValue().getShopId());
        verify(shops, never()).selectById(anyLong());
        verify(vouchers, never()).queryVoucherOfShop(anyLong());
        user.setId(8L);
        service.chat(request);
        verify(lists).range(AI_CHAT_HISTORY_KEY + "8:same-id:1", -20, -1);
    }

    @Test
    void chatRejectsEmptyMessagesBeforeCallingProvider() {
        UserDTO user = new UserDTO();
        user.setId(7L);
        UserHolder.saveUser(user);
        ChatRequest request = new ChatRequest();
        request.setMessage(" ");
        assertThrows(IllegalArgumentException.class, () -> service.chat(request));
        verifyNoInteractions(provider);
    }

    @Test
    void failedChatDoesNotAppendHistory() {
        UserDTO user = new UserDTO();
        user.setId(7L);
        UserHolder.saveUser(user);
        ChatRequest request = new ChatRequest();
        request.setMessage("查询营业时间");
        doThrow(new AiProviderException("请求失败")).when(provider).chat(any());
        assertThrows(AiProviderException.class, () -> service.chat(request));
        verify(redis, never()).execute(any(org.springframework.data.redis.core.script.RedisScript.class),
                anyList(), any(Object[].class));
    }
}
