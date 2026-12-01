package com.lifepulse.service.impl;

import com.lifepulse.entity.UserInfo;
import com.lifepulse.mapper.UserInfoMapper;
import com.lifepulse.service.IUserInfoService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

@Service
public class UserInfoServiceImpl extends ServiceImpl<UserInfoMapper, UserInfo> implements IUserInfoService {

}
