package com.lifepulse.mcp;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lifepulse.dto.ai.BlogAnalysisResult;
import com.lifepulse.entity.Blog;
import com.lifepulse.entity.Shop;
import com.lifepulse.entity.Voucher;
import com.lifepulse.entity.VoucherOrder;
import com.lifepulse.service.AiService;
import com.lifepulse.service.IVoucherOrderService;
import com.lifepulse.service.IShopService;
import com.lifepulse.utils.UserHolder;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import com.lifepulse.mapper.BlogMapper;
import com.lifepulse.mapper.ShopMapper;
import com.lifepulse.mapper.VoucherMapper;

import java.util.*;
import java.util.stream.Collectors;

import static com.lifepulse.utils.RedisConstants.SHOP_GEO_KEY;

@Component
public class LifePulseMcpTools {
    private final ShopMapper shopMapper;
    private final VoucherMapper voucherMapper;
    private final BlogMapper blogMapper;
    private final IShopService shopService;
    private final IVoucherOrderService orderService;
    private final AiService aiService;
    private final StringRedisTemplate redis;

    public LifePulseMcpTools(ShopMapper shopMapper, VoucherMapper voucherMapper,
                             BlogMapper blogMapper, IShopService shopService,
                             IVoucherOrderService orderService, AiService aiService,
                             StringRedisTemplate redis) {
        this.shopMapper = shopMapper;
        this.voucherMapper = voucherMapper;
        this.blogMapper = blogMapper;
        this.shopService = shopService;
        this.orderService = orderService;
        this.aiService = aiService;
        this.redis = redis;
    }

    @Tool(name = "find_shop_by_id", description = "查询一个商户的公开摘要信息")
    public Map<String, Object> findShopById(
            @ToolParam(description = "商户 ID") Long shopId) {
        Shop shop = shopMapper.selectById(requireId(shopId));
        return shop == null ? Map.of("found", false) : shopSummary(shop);
    }

    @Tool(name = "search_nearby_shops", description = "按经纬度查询附近公开商户，最多返回 20 条")
    public List<Map<String, Object>> searchNearbyShops(
            @ToolParam(description = "经度") Double x,
            @ToolParam(description = "纬度") Double y,
            @ToolParam(description = "商户类型 ID，可选") Integer typeId,
            @ToolParam(description = "半径，单位米，最大 5000") Double radiusMeters) {
        if (x == null || y == null || !Double.isFinite(x) || !Double.isFinite(y)) {
            throw new IllegalArgumentException("坐标无效");
        }
        double radius = radiusMeters == null ? 5000 : Math.max(1, Math.min(5000, radiusMeters));
        if (typeId != null) {
            return searchGeo(SHOP_GEO_KEY + typeId, x, y, radius);
        }
        // 旧数据按店铺类型拆分 GEO key，没有统一的 all key；合并各类型结果后再排序。
        Set<Long> typeIds = shopMapper.selectList(null).stream()
                .map(Shop::getTypeId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, Map<String, Object>> merged = new HashMap<>();
        for (Long id : typeIds) {
            for (Map<String, Object> item : searchGeo(SHOP_GEO_KEY + id, x, y, radius)) {
                merged.putIfAbsent((Long) item.get("shopId"), item);
            }
        }
        return merged.values().stream()
                .sorted(Comparator.comparingDouble(item -> ((Number) item.get("distanceMeters")).doubleValue()))
                .limit(20)
                .collect(Collectors.toList());
    }

    @Tool(name = "list_shop_vouchers", description = "查询商户当前公开优惠券摘要")
    public List<Map<String, Object>> listShopVouchers(
            @ToolParam(description = "商户 ID") Long shopId) {
        requireId(shopId);
        return Optional.ofNullable(voucherMapper.queryVoucherOfShop(shopId))
                .orElseGet(Collections::emptyList).stream().limit(20)
                .map(v -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", v.getId());
                    item.put("title", v.getTitle());
                    item.put("payValueFen", v.getPayValue());
                    item.put("actualValueFen", v.getActualValue());
                    item.put("status", v.getStatus());
                    item.put("rules", v.getRules());
                    return item;
                })
                .collect(Collectors.toList());
    }

    @Tool(name = "get_blog_analysis", description = "获取探店笔记的结构化内容分析")
    public BlogAnalysisResult getBlogAnalysis(
            @ToolParam(description = "博客 ID") Long blogId) {
        return aiService.analyzeBlog(requireId(blogId));
    }

    @Tool(name = "list_my_orders", description = "查询当前登录用户的订单摘要")
    public List<Map<String, Object>> listMyOrders(
            @ToolParam(description = "最多返回条数，最大 20") Integer limit) {
        if (UserHolder.getUser() == null) {
            throw new IllegalArgumentException("需要登录后才能查询订单");
        }
        int size = Math.max(1, Math.min(20, limit == null ? 10 : limit));
        return orderService.query().eq("user_id", UserHolder.getUser().getId())
                .orderByDesc("create_time").last("LIMIT " + size).list().stream()
                .map(order -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("orderId", order.getId());
                    item.put("voucherId", order.getVoucherId());
                    item.put("status", order.getStatus());
                    item.put("createTime", order.getCreateTime());
                    return item;
                })
                .collect(Collectors.toList());
    }

    private List<Map<String, Object>> searchGeo(String key, double x, double y, double radius) {
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = redis.opsForGeo().search(
                key, GeoReference.fromCoordinate(x, y), new Distance(radius),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs()
                        .includeDistance().sortAscending().limit(20));
        if (results == null) {
            return Collections.emptyList();
        }
        return results.getContent().stream().map(result -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("shopId", Long.valueOf(result.getContent().getName()));
            item.put("distanceMeters", result.getDistance().getValue());
            return item;
        }).collect(Collectors.toList());
    }

    private static Long requireId(Long id) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("ID 必须大于 0");
        }
        return id;
    }

    private static Map<String, Object> shopSummary(Shop shop) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("found", true);
        result.put("id", shop.getId());
        result.put("name", shop.getName());
        result.put("typeId", shop.getTypeId());
        result.put("address", shop.getAddress());
        result.put("openHours", shop.getOpenHours());
        result.put("score", shop.getScore());
        result.put("avgPrice", shop.getAvgPrice());
        return result;
    }
}
