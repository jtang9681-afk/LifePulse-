package com.lifepulse.service;

import com.lifepulse.dto.Result;
import com.lifepulse.entity.ShopType;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;


public interface IShopTypeService extends IService<ShopType> {

    Result querySort();
}
