package com.lifepulse.dto.ai;

import lombok.Data;

@Data
public class BlogContext {
    private Long blogId;
    private String title;
    private String content;
    private String shopName;
    private String shopAddress;
    private Integer shopScore;
}
