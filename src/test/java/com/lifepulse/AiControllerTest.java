package com.lifepulse;

import com.lifepulse.ai.AiProviderException;
import com.lifepulse.ai.MockAiProvider;
import com.lifepulse.controller.AiController;
import com.lifepulse.dto.UserDTO;
import com.lifepulse.dto.ai.BlogContext;
import com.lifepulse.interceptor.LoginInterceptor;
import com.lifepulse.service.AiService;
import com.lifepulse.utils.UserHolder;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AiControllerTest {
    private AiService service;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        service = mock(AiService.class);
        mvc = MockMvcBuilders.standaloneSetup(new AiController(service))
                .addInterceptors(new LoginInterceptor()).build();
    }

    @AfterEach
    void cleanup() {
        UserHolder.removeUser();
    }

    @Test
    void analysisRequiresLogin() throws Exception {
        mvc.perform(post("/ai/blog/4/analysis")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void analysisReturnsStructuredResultForLoggedInUser() throws Exception {
        login();
        when(service.analyzeBlog(4L)).thenReturn(new MockAiProvider().analyzeBlog(new BlogContext()));
        mvc.perform(post("/ai/blog/4/analysis"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.provider").value("mock"))
                .andExpect(jsonPath("$.data.keywords").isArray());
    }

    @Test
    void providerErrorReturnsFailureWithoutSuccessData() throws Exception {
        login();
        when(service.analyzeBlog(4L)).thenThrow(new AiProviderException("服务暂时不可用"));
        mvc.perform(post("/ai/blog/4/analysis"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorMsg").value("服务暂时不可用"))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    private void login() {
        UserDTO user = new UserDTO();
        user.setId(1L);
        UserHolder.saveUser(user);
    }
}
