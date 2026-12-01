package com.lifepulse.service;

import com.lifepulse.dto.Result;
import com.lifepulse.entity.VoucherOrder;
import com.baomidou.mybatisplus.extension.service.IService;


public interface IVoucherOrderService extends IService<VoucherOrder> {

    Result seckillVoucher(Long voucherId);
}
