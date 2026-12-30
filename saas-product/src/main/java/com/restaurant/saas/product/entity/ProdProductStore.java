package com.restaurant.saas.product.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("prod_product_store")
public class ProdProductStore {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long storeId;
    private Long productId;
    private String localName;
    private String localCategory;
    private String localHours;
    private BigDecimal salePrice;
    private Integer priceOverride;
    private Integer status;
    private Integer stock;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
