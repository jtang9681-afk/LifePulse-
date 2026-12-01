package com.lifepulse;

import com.lifepulse.ai.AiProviderException;
import com.lifepulse.controller.AiController;
import com.lifepulse.dto.ai.ChatRequest;
import com.lifepulse.service.AiService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AiControllerFailureTest {
    @Test
    void chatProviderFailureIsAnExplicitFailureResponse() throws Exception {
        AiService service = mock(AiService.class);
        when(service.chat(any(ChatRequest.class)))
                .thenThrow(new AiProviderException("MCP 服务或商户查询暂时不可用，请稍后重试"));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new AiController(service)).build();

        mvc.perform(post("/ai/chat").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"营业时间\",\"shopId\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorMsg").value("MCP 服务或商户查询暂时不可用，请稍后重试"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }
}
