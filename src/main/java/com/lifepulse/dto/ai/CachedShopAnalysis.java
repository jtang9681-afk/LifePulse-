package com.lifepulse.dto.ai;

import lombok.Data;

@Data
public class CachedShopAnalysis {
    private String fingerprint;
    private ShopAnalysis result;
}
