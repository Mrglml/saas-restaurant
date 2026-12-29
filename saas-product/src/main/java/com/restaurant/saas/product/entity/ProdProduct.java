package com.restaurant.saas.product.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName(value = "prod_product", autoResultMap = true)
public class ProdProduct {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private String source;
    private Long storeId;
    private Long categoryId;
    private String name;
    private String spec;
    private String unit;
    private String image;
    private String itemCode;
    private BigDecimal costPrice;
    @com.baomidou.mybatisplus.annotation.TableField(typeHandler = com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler.class)
    private com.restaurant.saas.api.product.ProductApiDtos.MenuRules menuRules;
    private BigDecimal suggestPrice;
    private Integer joinMemberDiscount;
    private Integer status;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
