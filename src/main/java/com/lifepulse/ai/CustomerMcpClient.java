package com.lifepulse.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifepulse.config.McpProperties;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
@Slf4j
public class CustomerMcpClient {
    private static final Set<String> ALLOWED = Set.of("find_shop_by_id", "list_shop_vouchers");
    private final McpProperties properties;
    private final ObjectMapper objectMapper;

    public String call(String name, Long requestedShopId, Long selectedShopId) {
        if (!ALLOWED.contains(name) || requestedShopId == null || requestedShopId <= 0
                || !requestedShopId.equals(selectedShopId)) {
            throw new AiProviderException("工具参数无效，请先选择需要查询的商户");
        }
        if (properties.getInternalToken() == null || properties.getInternalToken().isBlank()) {
            throw new AiProviderException("MCP 服务缺少内部令牌配置");
        }
        try {
            var transport = HttpClientSseClientTransport.builder(properties.getBaseUrl())
                    .sseEndpoint("/mcp")
                    .customizeRequest(request -> request.header("X-MCP-Token", properties.getInternalToken()))
                    .build();
            try (McpSyncClient client = McpClient.sync(transport)
                    .initializationTimeout(Duration.ofSeconds(5))
                    .requestTimeout(Duration.ofSeconds(10)).build()) {
                client.initialize();
                McpSchema.CallToolResult result = client.callTool(
                        new McpSchema.CallToolRequest(name, Map.of("shopId", requestedShopId)));
                if (Boolean.TRUE.equals(result.isError())) {
                    throw new AiProviderException("商户信息查询失败，请稍后重试");
                }
                // 只记录工具名称，避免把请求内容、商户数据或令牌写入日志。
                log.info("客服 MCP 工具调用成功: {}", name);
                return objectMapper.writeValueAsString(result.content());
            }
        } catch (AiProviderException e) {
            throw e;
        } catch (Exception e) {
            throw new AiProviderException("MCP 服务或商户查询暂时不可用，请稍后重试");
        }
    }
}
