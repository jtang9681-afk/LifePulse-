package com.lifepulse.dto.ai;

import lombok.Data;

@Data
public class ChatResult {
    private String conversationId;
    private String answer;
    private String provider;
}
