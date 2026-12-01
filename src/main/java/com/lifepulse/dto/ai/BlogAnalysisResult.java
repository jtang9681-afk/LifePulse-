package com.lifepulse.dto.ai;

import lombok.Data;

import java.util.List;

@Data
public class BlogAnalysisResult {
    private String summary;
    private String sentiment;
    private List<String> keywords;
    private List<String> suggestions;
    private String provider;
}
