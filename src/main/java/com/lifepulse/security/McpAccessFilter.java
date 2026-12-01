package com.lifepulse.security;

import com.lifepulse.config.McpProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@RequiredArgsConstructor
public class McpAccessFilter extends OncePerRequestFilter {
    private final McpProperties properties;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (request.getRequestURI().startsWith("/mcp")) {
            String configured = properties.getInternalToken();
            String supplied = request.getHeader("X-MCP-Token");
            if (configured == null || configured.isBlank() || !configured.equals(supplied)) {
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "MCP internal token required");
                return;
            }
        }
        filterChain.doFilter(request, response);
    }
}
