package com.lifepulse.controller;

import com.lifepulse.ai.AiProviderException;
import com.lifepulse.dto.Result;
import com.lifepulse.dto.ai.ChatRequest;
import com.lifepulse.service.AiService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.web.bind.annotation.*;

/** Uses the existing login/token interceptors. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/ai")
public class AiController {
    private final AiService aiService;

    @PostMapping("/blog/{blogId}/analysis")
    public Result analyzeBlog(@PathVariable Long blogId) {
        return Result.ok(aiService.analyzeBlog(blogId));
    }

    @GetMapping("/shop/{shopId}/blogs")
    public Result shopBlogs(@PathVariable Long shopId) {
        return Result.ok(aiService.shopBlogs(shopId));
    }

    @PostMapping("/shop/{shopId}/analysis")
    public Result analyzeShop(@PathVariable Long shopId) {
        return Result.ok(aiService.analyzeShop(shopId));
    }

    @PostMapping("/chat")
    public Result chat(@RequestBody ChatRequest request) {
        return Result.ok(aiService.chat(request));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public Result invalidRequest(IllegalArgumentException e) {
        return Result.fail(e.getMessage());
    }

    @ExceptionHandler(AiProviderException.class)
    public Result providerFailure(AiProviderException e) {
        return Result.fail(e.getMessage());
    }

    @ExceptionHandler(DataAccessException.class)
    public Result dataFailure(DataAccessException e) {
        return Result.fail("业务数据或会话存储暂时不可用，请稍后重试");
    }
}
