package com.lifepulse.dto.ai;

import lombok.Data;
import java.util.List;

@Data
public class ShopAnalysis {
    private String summary;
    private List<String> highlights;
    private List<String> cautions;
    private int sampleCount;
    private List<Long> sourceBlogIds;
    private String provider;
    private boolean empty;
}
