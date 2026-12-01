package com.lifepulse;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifepulse.ai.*;
import com.lifepulse.config.AiProperties;
import com.lifepulse.dto.ai.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.Collections;
import java.net.SocketTimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class AiProviderTest {
    private MockRestServiceServer server;
    private OpenAiCompatibleProvider provider;
    private final ObjectMapper json = new ObjectMapper();
    private AiProperties properties;
    private CustomerMcpClient mcp;

    @BeforeEach
    void setup() {
        RestTemplate rest = new RestTemplate();
        server = MockRestServiceServer.bindTo(rest).build();
        properties = new AiProperties();
        properties.setBaseUrl("https://provider.test/v1/");
        properties.setApiKey("test-placeholder");
        properties.setModel("test-model");
        mcp = org.mockito.Mockito.mock(CustomerMcpClient.class);
        provider = new OpenAiCompatibleProvider(rest, json, properties, mcp);
    }

    @Test
    void mockReturnsStableStructuredResults() {
        BlogContext context = new BlogContext();
        context.setTitle("测试笔记");
        context.setShopName("测试商户");
        MockAiProvider mock = new MockAiProvider();
        assertEquals(mock.analyzeBlog(context), mock.analyzeBlog(context));
        assertEquals("mock", mock.analyzeBlog(context).getProvider());
        assertNotNull(mock.analyzeBlog(context).getSuggestions());
    }

    @Test
    void compatibleEndpointParsesStructuredAnalysis() throws Exception {
        String analysis = "{\"summary\":\"内容摘要\",\"sentiment\":\"中性\",\"keywords\":[\"环境\"],\"suggestions\":[]}";
        server.expect(requestTo("https://provider.test/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-placeholder"))
                .andExpect(jsonPath("$.model").value("test-model"))
                .andRespond(withSuccess(response(analysis), MediaType.APPLICATION_JSON));
        BlogAnalysisResult result = provider.analyzeBlog(new BlogContext());
        assertEquals("内容摘要", result.getSummary());
        assertEquals("openai-compatible", result.getProvider());
        server.verify();
    }

    @Test
    void invalidModelJsonFailsInsteadOfFabricatingSuccess() throws Exception {
        server.expect(requestTo("https://provider.test/v1/chat/completions"))
                .andRespond(withSuccess(response("{\"summary\":\"missing fields\"}"), MediaType.APPLICATION_JSON));
        assertThrows(AiProviderException.class, () -> provider.analyzeBlog(new BlogContext()));
        server.verify();
    }

    @Test
    void upstreamFailureIsExplicitAndDoesNotLeakResponse() {
        server.expect(requestTo("https://provider.test/v1/chat/completions"))
                .andRespond(withServerError().body("private upstream details"));
        ChatContext context = new ChatContext();
        context.setHistory(Collections.emptyList());
        AiProviderException failure = assertThrows(AiProviderException.class, () -> provider.chat(context));
        assertFalse(failure.getMessage().contains("private"));
        assertFalse(failure.getMessage().contains("test-placeholder"));
        server.verify();
    }

    @Test
    void modelTimeoutReturnsFailureWithoutCallingMcp() {
        server.expect(requestTo("https://provider.test/v1/chat/completions"))
                .andRespond(withException(new SocketTimeoutException("private timeout detail")));
        AiProviderException failure = assertThrows(AiProviderException.class,
                () -> provider.chat(new ChatContext()));
        assertTrue(failure.getMessage().contains("超时"));
        assertFalse(failure.getMessage().contains("private"));
        org.mockito.Mockito.verifyNoInteractions(mcp);
        server.verify();
    }

    @Test
    void unavailableMcpServerReturnsExplicitFailure() {
        com.lifepulse.config.McpProperties config = new com.lifepulse.config.McpProperties();
        config.setBaseUrl("http://127.0.0.1:0");
        config.setInternalToken("test-token");
        CustomerMcpClient client = new CustomerMcpClient(config, json);
        AiProviderException failure = assertThrows(AiProviderException.class,
                () -> client.call("find_shop_by_id", 1L, 1L));
        assertTrue(failure.getMessage().contains("不可用"));
        assertFalse(failure.getMessage().contains("test-token"));
    }

    @Test
    void missingKeyFailsBeforeNetworkCall() {
        properties.setApiKey("");
        assertThrows(AiProviderException.class, () -> provider.chat(new ChatContext()));
        server.verify();
    }

    @Test
    void authenticationErrorReportsActionableMessageWithoutUpstreamBody() {
        server.expect(requestTo("https://provider.test/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("private upstream details"));
        AiProviderException failure = assertThrows(AiProviderException.class, () -> provider.chat(new ChatContext()));
        assertTrue(failure.getMessage().contains("认证失败"));
        assertFalse(failure.getMessage().contains("private"));
        server.verify();
    }

    @Test
    void toolResponseIsReturnedToModel() throws Exception {
        org.mockito.Mockito.when(mcp.call("find_shop_by_id", 1L, 1L)).thenReturn("真实查询结果");
        String call = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"id\":\"call-1\",\"type\":\"function\",\"function\":{\"name\":\"find_shop_by_id\",\"arguments\":\"{\\\"shopId\\\":1}\"}}]}}]}";
        server.expect(requestTo("https://provider.test/v1/chat/completions"))
                .andExpect(jsonPath("$.tools[0].function.name").value("find_shop_by_id"))
                .andRespond(withSuccess(call, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://provider.test/v1/chat/completions"))
                .andExpect(jsonPath("$.messages[3].role").value("tool"))
                .andExpect(jsonPath("$.messages[3].content").value("真实查询结果"))
                .andRespond(withSuccess(response("查询完成"), MediaType.APPLICATION_JSON));
        ChatContext context = new ChatContext();
        context.setQuestion("营业时间？");
        context.setShopId(1L);
        assertEquals("查询完成", provider.chat(context).getAnswer());
        server.verify();
    }

    @Test
    void clientRejectsUnapprovedToolAndDifferentShopBeforeConnecting() {
        CustomerMcpClient client = new CustomerMcpClient(new com.lifepulse.config.McpProperties(), json);
        assertThrows(AiProviderException.class, () -> client.call("list_my_orders", 1L, 1L));
        assertThrows(AiProviderException.class, () -> client.call("find_shop_by_id", 2L, 1L));
        assertThrows(AiProviderException.class, () -> client.call("find_shop_by_id", 1L, null));
    }

    @Test
    void malformedToolCallsAreRejected() {
        server.expect(requestTo("https://provider.test/v1/chat/completions"))
                .andRespond(withSuccess("{\"choices\":[{\"message\":{\"content\":\"猜测的时间\",\"tool_calls\":{}}}]}", MediaType.APPLICATION_JSON));
        assertThrows(AiProviderException.class, () -> provider.chat(new ChatContext()));
        org.mockito.Mockito.verifyNoInteractions(mcp);
    }

    @Test
    void toolFailureIsNotTurnedIntoAChatAnswer() {
        org.mockito.Mockito.when(mcp.call("find_shop_by_id", 1L, 1L))
                .thenThrow(new AiProviderException("商户查询失败"));
        server.expect(requestTo("https://provider.test/v1/chat/completions"))
                .andRespond(withSuccess(toolCallResponse(), MediaType.APPLICATION_JSON));
        ChatContext context = new ChatContext();
        context.setShopId(1L);
        assertEquals("商户查询失败", assertThrows(AiProviderException.class, () -> provider.chat(context)).getMessage());
        server.verify();
    }

    @Test
    void stopsBeforeExecutingFourthToolRound() {
        org.mockito.Mockito.when(mcp.call("find_shop_by_id", 1L, 1L)).thenReturn("查询结果");
        for (int i = 0; i < 4; i++) {
            server.expect(requestTo("https://provider.test/v1/chat/completions"))
                    .andRespond(withSuccess(toolCallResponse(), MediaType.APPLICATION_JSON));
        }
        ChatContext context = new ChatContext();
        context.setShopId(1L);
        assertThrows(AiProviderException.class, () -> provider.chat(context));
        org.mockito.Mockito.verify(mcp, org.mockito.Mockito.times(3)).call("find_shop_by_id", 1L, 1L);
        server.verify();
    }

    private String toolCallResponse() {
        return "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"id\":\"call-1\",\"type\":\"function\",\"function\":{\"name\":\"find_shop_by_id\",\"arguments\":\"{\\\"shopId\\\":1}\"}}]}}]}";
    }

    private String response(String content) throws Exception {
        return "{\"choices\":[{\"message\":{\"content\":" + json.writeValueAsString(content) + "}}]}";
    }
}
