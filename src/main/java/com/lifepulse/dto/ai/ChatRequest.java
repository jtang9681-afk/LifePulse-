package com.lifepulse.dto.ai;

import lombok.Data;

@Data
public class ChatRequest {
    private String conversationId;
    private String message;
    private Long shopId;
}
