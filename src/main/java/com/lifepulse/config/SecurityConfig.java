package com.lifepulse.config;

import com.lifepulse.security.JwtAuthenticationFilter;
import com.lifepulse.security.JwtTokenService;
import com.lifepulse.security.McpAccessFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {
    private final JwtTokenService tokens;
    private final McpProperties mcpProperties;

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 业务层 LoginInterceptor 继续负责接口级登录约束，Security 负责解析和黑名单校验。
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .addFilterBefore(new McpAccessFilter(mcpProperties),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new JwtAuthenticationFilter(tokens),
                        UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /**
     * 本项目只使用 JWT 过滤器，不启用 Spring Security 的表单/Basic 登录。
     * 显式提供空的用户服务，避免 Boot 自动生成 development password 造成误导。
     */
    @Bean
    UserDetailsService jwtOnlyUserDetailsService() {
        return username -> {
            throw new UsernameNotFoundException("JWT authentication only");
        };
    }
}
