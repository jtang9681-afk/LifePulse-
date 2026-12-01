package com.lifepulse.controller;


import cn.hutool.core.bean.BeanUtil;
import com.lifepulse.dto.LoginFormDTO;
import com.lifepulse.dto.Result;
import com.lifepulse.dto.UserDTO;
import com.lifepulse.entity.User;
import com.lifepulse.entity.UserInfo;
import com.lifepulse.service.IUserInfoService;
import com.lifepulse.service.IUserService;
import com.lifepulse.utils.UserHolder;
import com.lifepulse.security.JwtTokenService;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpServletRequest;

@Slf4j
@RestController
@RequestMapping("/user")
public class UserController {

    @Resource
    private IUserService userService;

    @Resource
    private IUserInfoService userInfoService;

    @Autowired
    private StringRedisTemplate redisTemplate;
    @Resource
    private JwtTokenService jwtTokenService;

    /**
     * 发送手机验证码
     */
    @PostMapping("/code")
    public Result sendCode(@RequestParam("phone") String phone, HttpSession session) {
        return userService.sendCode(phone,session);
    }

    /**
     * 登录功能
     * @param loginForm 登录参数，包含手机号、验证码；或者手机号、密码
     */
    @PostMapping("/login")
    public Result login(@RequestBody LoginFormDTO loginForm, HttpSession session){
        return userService.login(loginForm,session);
    }

    /**
     * 登出功能
     * @return 无
     */
    @PostMapping("/logout")
    public Result logout(HttpServletRequest request){
        String jti = (String) request.getAttribute(JwtTokenService.JTI_ATTRIBUTE);
        String token = (String) request.getAttribute(JwtTokenService.ACCESS_TOKEN_ATTRIBUTE);
        if (jti != null && token != null) {
            try {
                long exp = jwtTokenService.parse(token).getExpiration().toInstant().getEpochSecond();
                jwtTokenService.revoke(jti, exp);
            } catch (RuntimeException ignored) {
                // 登出保持幂等，已过期令牌无需再次处理。
            }
        }
        UserHolder.removeUser();
        return Result.ok();
    }

    @PostMapping("/refresh")
    public Result refresh(@RequestParam("refreshToken") String refreshToken) {
        return Result.ok(jwtTokenService.refresh(refreshToken));
    }

    @GetMapping("/me")
    public Result me(){
        UserDTO user = UserHolder.getUser();
        return Result.ok(user);
    }

    @GetMapping("/info/{id}")
    public Result info(@PathVariable("id") Long userId){
        // 查询详情
        UserInfo info = userInfoService.getById(userId);
        if (info == null) {
            // 没有详情，应该是第一次查看详情
            return Result.ok();
        }
        info.setCreateTime(null);
        info.setUpdateTime(null);
        // 返回
        return Result.ok(info);
    }

    @GetMapping("/{id}")
    public Result queryUserById(@PathVariable("id") Long userId){
        //查询详情
        User user = userService.getById(userId);
        if(user==null){
            return Result.ok();
        }
        UserDTO userDTO = BeanUtil.copyProperties(user, UserDTO.class);
        return Result.ok(userDTO);
    }

    /**
     * 签到功能
     * @return
     */
    @PostMapping("/sign")
    public Result sign(){
        return userService.sign();
    }

    /**
     * 统计连续签到
     * @return
     */
    @GetMapping("/sign/count")
    public Result signCount(){
        return userService.signCount();
    }
}
