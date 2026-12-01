package com.lifepulse;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifepulse.ai.CustomerMcpClient;
import com.lifepulse.config.McpProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

class CustomerMcpClientIntegrationTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "MCP_INTERNAL_TOKEN", matches = ".+")
    void readsPublicShopThroughRunningMcpServer() {
        McpProperties properties = new McpProperties();
        properties.setBaseUrl("http://localhost:8081");
        properties.setInternalToken(System.getenv("MCP_INTERNAL_TOKEN"));
        String result = new CustomerMcpClient(properties, new ObjectMapper()).call("find_shop_by_id", 1L, 1L);
        assertNotNull(result);
        assertFalse(result.isBlank());
    }
}
