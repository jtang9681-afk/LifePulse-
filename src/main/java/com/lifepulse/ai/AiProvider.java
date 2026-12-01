package com.lifepulse.ai;

import com.lifepulse.dto.ai.BlogAnalysisResult;
import com.lifepulse.dto.ai.BlogContext;
import com.lifepulse.dto.ai.ChatContext;
import com.lifepulse.dto.ai.ChatResult;
import com.lifepulse.dto.ai.ShopAnalysis;
import com.lifepulse.dto.ai.ShopAnalysisContext;

public interface AiProvider {
    BlogAnalysisResult analyzeBlog(BlogContext context);

    ChatResult chat(ChatContext context);

    ShopAnalysis analyzeShop(ShopAnalysisContext context);
}
