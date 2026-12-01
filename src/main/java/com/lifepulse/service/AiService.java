package com.lifepulse.service;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lifepulse.ai.AiProvider;
import com.lifepulse.ai.AiProviderException;
import com.lifepulse.ai.OpenAiCompatibleProvider;
import com.lifepulse.config.AiProperties;
import com.lifepulse.dto.ai.*;
import com.lifepulse.entity.Blog;
import com.lifepulse.entity.Shop;
import com.lifepulse.entity.Voucher;
import com.lifepulse.mapper.BlogMapper;
import com.lifepulse.mapper.ShopMapper;
import com.lifepulse.mapper.VoucherMapper;
import com.lifepulse.utils.UserHolder;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static com.lifepulse.utils.RedisConstants.*;

@Service
@RequiredArgsConstructor
public class AiService {
    private final BlogMapper blogMapper;
    private final ShopMapper shopMapper;
    private final VoucherMapper voucherMapper;
    private final StringRedisTemplate redis;
    private final AiProvider provider;
    private final AiProperties properties;

    private static final DefaultRedisScript<Long> APPEND_HISTORY;
    static {
        APPEND_HISTORY = new DefaultRedisScript<>();
        APPEND_HISTORY.setLocation(new ClassPathResource("ai-chat-history.lua"));
        APPEND_HISTORY.setResultType(Long.class);
    }

    public BlogAnalysisResult analyzeBlog(Long blogId) {
        requirePositiveId(blogId);
        Blog blog = blogMapper.selectById(blogId);
        if (blog == null) {
            throw new IllegalArgumentException("探店笔记不存在");
        }
        Shop shop = blog.getShopId() == null ? null : shopMapper.selectById(blog.getShopId());
        BlogContext context = new BlogContext();
        context.setBlogId(blogId);
        context.setTitle(limit(blog.getTitle(), 200));
        context.setContent(limit(StrUtil.cleanBlank(
                StrUtil.nullToDefault(blog.getContent(), "").replaceAll("<[^>]*>", " ")), 8000));
        if (shop != null) {
            context.setShopName(shop.getName());
            context.setShopAddress(shop.getAddress());
            context.setShopScore(shop.getScore());
        }
        // 指纹防止内容/商户信息变化及切换 Provider 后复用旧结果。
        String fingerprint = DigestUtil.sha256Hex(JSONUtil.toJsonStr(context)
                + properties.getProvider() + properties.getBaseUrl() + properties.getModel());
        String key = AI_BLOG_ANALYSIS_KEY + blogId;
        String cachedJson = redis.opsForValue().get(key);
        if (StrUtil.isNotBlank(cachedJson)) {
            CachedBlogAnalysis cached = null;
            try {
                cached = JSONUtil.toBean(cachedJson, CachedBlogAnalysis.class);
            } catch (RuntimeException ignored) {
                // 旧版本/损坏缓存按未命中处理，不作为成功结果返回。
            }
            if (cached != null && fingerprint.equals(cached.getFingerprint()) && cached.getResult() != null) {
                OpenAiCompatibleProvider.validateAnalysis(cached.getResult());
                return cached.getResult();
            }
        }
        BlogAnalysisResult result = provider.analyzeBlog(context);
        OpenAiCompatibleProvider.validateAnalysis(result);
        CachedBlogAnalysis cached = new CachedBlogAnalysis();
        cached.setFingerprint(fingerprint);
        cached.setResult(result);
        redis.opsForValue().set(key, JSONUtil.toJsonStr(cached),
                Math.max(1, properties.getAnalysisTtlSeconds()), TimeUnit.SECONDS);
        return result;
    }

    /** Only real blog metadata is offered; no synthetic comments or analyses. */
    public List<Blog> shopBlogs(Long shopId) {
        requirePositiveId(shopId);
        return blogMapper.selectList(new LambdaQueryWrapper<Blog>()
                .select(Blog::getId, Blog::getTitle)
                .eq(Blog::getShopId, shopId).orderByDesc(Blog::getId).last("LIMIT 5"));
    }

    public ShopAnalysis analyzeShop(Long shopId) {
        requirePositiveId(shopId);
        Shop shop = shopMapper.selectById(shopId);
        if (shop == null) throw new IllegalArgumentException("商户不存在");
        List<Blog> blogs = blogMapper.selectList(new LambdaQueryWrapper<Blog>()
                .eq(Blog::getShopId, shopId).orderByDesc(Blog::getCreateTime)
                .orderByDesc(Blog::getId).last("LIMIT 10"));
        if (blogs == null || blogs.isEmpty()) {
            ShopAnalysis empty = new ShopAnalysis();
            empty.setEmpty(true);
            empty.setSummary("该商户暂无探店笔记");
            empty.setHighlights(Collections.emptyList());
            empty.setCautions(Collections.emptyList());
            empty.setSourceBlogIds(Collections.emptyList());
            return empty;
        }
        ShopAnalysisContext context = new ShopAnalysisContext();
        context.setShopId(shopId);
        context.setShopName(limit(shop.getName(), 200));
        context.setBlogs(blogs.stream().map(blog -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", blog.getId());
            item.put("title", limit(blog.getTitle(), 200));
            item.put("content", limit(StrUtil.nullToDefault(blog.getContent(), "").replaceAll("<[^>]*>", " "), 2000));
            return item;
        }).collect(Collectors.toList()));
        String fingerprint = DigestUtil.sha256Hex("shop-summary-v1:" + JSONUtil.toJsonStr(context)
                + properties.getProvider() + properties.getBaseUrl() + properties.getModel());
        String key = "ai:shop:analysis:" + shopId;
        String cachedJson = redis.opsForValue().get(key);
        if (StrUtil.isNotBlank(cachedJson)) {
            try {
                CachedShopAnalysis cached = JSONUtil.toBean(cachedJson, CachedShopAnalysis.class);
                if (fingerprint.equals(cached.getFingerprint())) {
                    OpenAiCompatibleProvider.validateShopAnalysis(cached.getResult());
                    cached.getResult().setEmpty(false);
                    cached.getResult().setSampleCount(blogs.size());
                    cached.getResult().setSourceBlogIds(blogs.stream().map(Blog::getId).collect(Collectors.toList()));
                    return cached.getResult();
                }
            } catch (RuntimeException ignored) {
                // Invalid cached values are regenerated.
            }
        }
        ShopAnalysis result = provider.analyzeShop(context);
        OpenAiCompatibleProvider.validateShopAnalysis(result);
        result.setEmpty(false);
        result.setSampleCount(blogs.size());
        result.setSourceBlogIds(blogs.stream().map(Blog::getId).collect(Collectors.toList()));
        CachedShopAnalysis cached = new CachedShopAnalysis();
        cached.setFingerprint(fingerprint);
        cached.setResult(result);
        redis.opsForValue().set(key, JSONUtil.toJsonStr(cached),
                Math.max(1, properties.getAnalysisTtlSeconds()), TimeUnit.SECONDS);
        return result;
    }

    public ChatResult chat(ChatRequest request) {
        if (UserHolder.getUser() == null) {
            throw new IllegalArgumentException("请先登录");
        }
        if (request == null || StrUtil.isBlank(request.getMessage()) || request.getMessage().length() > 2000) {
            throw new IllegalArgumentException("消息不能为空且不能超过 2000 字");
        }
        String conversationId = request.getConversationId();
        if (StrUtil.isBlank(conversationId)) {
            conversationId = UUID.randomUUID().toString();
        }
        if (!conversationId.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("会话 ID 格式错误");
        }
        if (request.getShopId() != null) {
            requirePositiveId(request.getShopId());
        }
        ChatContext context = new ChatContext();
        context.setConversationId(conversationId);
        context.setShopId(request.getShopId());
        context.setQuestion(request.getMessage().trim());
        context.setShopContext("未指定商户，请先选择商户；无法查询附近商户或判断距离。");
        context.setVoucherContext("未指定商户，无优惠券上下文。");
        // 会话隔离到登录用户和所选商户，猜到别人的会话 ID 也无法读取历史。
        String historyKey = AI_CHAT_HISTORY_KEY + UserHolder.getUser().getId() + ":"
                + conversationId + ":" + (request.getShopId() == null ? 0 : request.getShopId());
        int maxMessages = Math.max(2, Math.min(100, properties.getMaxHistoryMessages()));
        maxMessages -= maxMessages % 2;
        context.setHistory(redis.opsForList().range(historyKey, -maxMessages, -1));
        ChatResult result = provider.chat(context);
        if (result == null || StrUtil.isBlank(result.getAnswer())) {
            throw new AiProviderException("AI 客服返回结果为空");
        }
        result.setConversationId(conversationId);
        redis.execute(APPEND_HISTORY, Collections.singletonList(historyKey),
                JSONUtil.toJsonStr(new ChatMessage("user", context.getQuestion())),
                JSONUtil.toJsonStr(new ChatMessage("assistant", result.getAnswer())),
                String.valueOf(maxMessages), String.valueOf(Math.max(1, properties.getHistoryTtlSeconds())));
        return result;
    }

    private static void requirePositiveId(Long id) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("ID 必须大于 0");
        }
    }

    private static String limit(String value, int max) {
        return value == null ? "" : value.substring(0, Math.min(max, value.length()));
    }
}
