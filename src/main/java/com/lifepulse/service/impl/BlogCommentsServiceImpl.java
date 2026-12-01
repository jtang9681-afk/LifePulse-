package com.lifepulse.service.impl;

import com.lifepulse.entity.BlogComments;
import com.lifepulse.mapper.BlogCommentsMapper;
import com.lifepulse.service.IBlogCommentsService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;


@Service
public class BlogCommentsServiceImpl extends ServiceImpl<BlogCommentsMapper, BlogComments> implements IBlogCommentsService {

}
