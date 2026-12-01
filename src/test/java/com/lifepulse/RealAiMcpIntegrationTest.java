package com.lifepulse;

import com.lifepulse.ai.CustomerMcpClient;
import com.lifepulse.ai.OpenAiCompatibleProvider;
import com.lifepulse.config.McpProperties;
import com.lifepulse.dto.ai.ChatContext;
import com.lifepulse.dto.ai.ChatResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;

/** Opt-in: this test calls the configured real AI provider and incurs API usage. */
@EnabledIfEnvironmentVariable(named = "RUN_REAL_AI_TEST", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT,
        properties = {"lifepulse.mcp.internal-token=local-test-only-token", "spring.rabbitmq.listener.simple.auto-startup=false"})
class RealAiMcpIntegrationTest {
    @Autowired McpProperties mcpProperties;
    @Autowired OpenAiCompatibleProvider provider;
    @SpyBean CustomerMcpClient mcpClient;

    @Test
    void modelRequestsShopDataThroughMcp() {
        mcpProperties.setBaseUrl("http://localhost:8081");
        ChatContext context = new ChatContext();
        context.setShopId(1L);
        context.setQuestion("请调用商户查询工具，告诉我当前选中商户的名称；查不到就明确说明。");
        ChatResult result = provider.chat(context);
        assertNotNull(result.getAnswer());
        assertFalse(result.getAnswer().isBlank());
        verify(mcpClient).call(eq("find_shop_by_id"), eq(1L), eq(1L));
    }
}
