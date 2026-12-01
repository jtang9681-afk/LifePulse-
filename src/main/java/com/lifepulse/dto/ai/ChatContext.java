package com.lifepulse.dto.ai;

import lombok.Data;

import java.util.List;

@Data
public class ChatContext {
    private String conversationId;
    private Long shopId;
    private String question;
    private String shopContext;
    private String voucherContext;
    private List<String> history;
}
