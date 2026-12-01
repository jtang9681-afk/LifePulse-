package com.lifepulse.security;

import com.lifepulse.dto.UserDTO;
import com.lifepulse.utils.UserHolder;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    private final JwtTokenService tokens;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String raw = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (raw != null && !raw.isBlank()) {
            try {
                Claims claims = tokens.parse(raw);
                String jti = claims.getId();
                if (!tokens.isBlacklisted(jti)
                        && "access".equals(claims.get("tokenType", String.class))) {
                    UserDTO user = new UserDTO();
                    user.setId(Long.valueOf(claims.getSubject()));
                    user.setNickName(claims.get("nickName", String.class));
                    user.setIcon(claims.get("icon", String.class));
                    UserHolder.saveUser(user);
                    request.setAttribute(JwtTokenService.ACCESS_TOKEN_ATTRIBUTE, raw);
                    request.setAttribute(JwtTokenService.JTI_ATTRIBUTE, jti);
                    SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(
                                    user.getId(), null, AuthorityUtils.NO_AUTHORITIES));
                }
            } catch (RuntimeException ignored) {
                // 认证失败交给 MVC 登录拦截器/业务接口返回 401，不泄露解析细节。
            }
        }
        try {
            filterChain.doFilter(request, response);
        } finally {
            UserHolder.removeUser();
            SecurityContextHolder.clearContext();
        }
    }
}
