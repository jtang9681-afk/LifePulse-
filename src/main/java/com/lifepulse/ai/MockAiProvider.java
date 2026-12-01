package com.lifepulse.ai;

import com.lifepulse.dto.ai.BlogAnalysisResult;
import com.lifepulse.dto.ai.BlogContext;
import com.lifepulse.dto.ai.ChatContext;
import com.lifepulse.dto.ai.ChatResult;
import com.lifepulse.dto.ai.ShopAnalysis;
import com.lifepulse.dto.ai.ShopAnalysisContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONUtil;
import java.math.BigDecimal;

@Component
@ConditionalOnProperty(name = "lifepulse.ai.provider", havingValue = "mock", matchIfMissing = true)
public class MockAiProvider implements AiProvider {

    @Override
    public ShopAnalysis analyzeShop(ShopAnalysisContext context) {
        ShopAnalysis result = new ShopAnalysis();
        result.setSummary("【Mock 示例】未调用模型，以下内容不代表实际用户体验。");
        result.setHighlights(Arrays.asList("示例亮点"));
        result.setCautions(Arrays.asList("示例注意事项"));
        result.setProvider("mock");
        return result;
    }

    @Override
    public BlogAnalysisResult analyzeBlog(BlogContext context) {
        BlogAnalysisResult result = new BlogAnalysisResult();
        result.setSummary("【Mock 示例】已读取「" + safe(context.getTitle()) + "」及商户「"
                + safe(context.getShopName()) + "」上下文。以下是固定演示结构，不代表真实内容分析。");
        result.setSentiment("未评估（Mock）");
        result.setKeywords(Arrays.asList("探店", "环境", "菜品"));
        result.setSuggestions(Arrays.asList("示例建议：补充价格信息", "示例建议：补充排队与服务信息"));
        result.setProvider("mock");
        return result;
    }

    @Override
    public ChatResult chat(ChatContext context) {
        ChatResult result = new ChatResult();
        result.setConversationId(context.getConversationId());
        StringBuilder answer = new StringBuilder("【Mock 演示】未调用模型或 MCP 工具，以下为固定示例。\n");
        if (context.getShopContext() != null && context.getShopContext().startsWith("{")) {
            JSONObject shop = JSONUtil.parseObj(context.getShopContext());
            answer.append("商户：").append(shop.getStr("name", "未提供")).append("\n")
                    .append("地址：").append(shop.getStr("address", "未提供")).append("\n")
                    .append("营业时间：").append(shop.getStr("openHours", "未提供")).append("\n");
            JSONArray vouchers = JSONUtil.parseArray(context.getVoucherContext());
            if (vouchers.isEmpty()) {
                answer.append("平台暂未查到该店优惠券记录。");
            } else {
                answer.append("店内优惠券：\n");
                for (int i = 0; i < vouchers.size(); i++) {
                    JSONObject voucher = vouchers.getJSONObject(i);
                    answer.append("• ").append(voucher.getStr("title", "未命名优惠券"));
                    Long price = voucher.getLong("payValueFen");
                    if (price != null) {
                        answer.append("，售价 ¥").append(BigDecimal.valueOf(price, 2).toPlainString());
                    }
                    answer.append("\n");
                }
                answer.append("请在优惠券页面核对使用规则、时间和库存，不保证可购买。");
            }
        } else {
            answer.append(context.getShopId() == null
                    ? "请先从商户详情进入客服，才可查询该店营业时间、地址和优惠券。"
                    : "已选择商户；Mock 模式不会查询真实商户或优惠券，请切换真实模型后使用。");
        }
        result.setAnswer(answer.toString());
        result.setProvider("mock");
        return result;
    }

    private String safe(String value) {
        return value == null || value.trim().isEmpty() ? "该商户" : value;
    }
}
