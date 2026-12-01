package com.lifepulse.dto.ai;

import lombok.Data;
import java.util.List;
import java.util.Map;

@Data
public class ShopAnalysisContext {
    private Long shopId;
    private String shopName;
    private List<Map<String, Object>> blogs;
}
