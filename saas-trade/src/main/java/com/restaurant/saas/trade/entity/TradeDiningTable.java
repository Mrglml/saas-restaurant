package com.restaurant.saas.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 门店桌台：一桌一码，qr_token 落在桌贴二维码中，顾客扫码建立点餐会话。 */
@Data
@TableName("trade_dining_table")
public class TradeDiningTable {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long storeId;
    /** 桌号（门店内唯一，如 A01） */
    private String tableNo;
    /** 桌台展示名（如 大厅 A01） */
    private String name;
    /** 座位数 */
    private Integer capacity;
    /** 点餐二维码凭证（随机不可枚举；可重置使旧桌贴失效） */
    private String qrToken;
    /** 1 启用 / 0 停用（停用后扫码提示联系服务员） */
    private Integer status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
