package com.lifepulse.dto.ai;

import lombok.Data;

@Data
public class CachedBlogAnalysis {
    private String fingerprint;
    private BlogAnalysisResult result;
}
