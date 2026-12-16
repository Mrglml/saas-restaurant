package com.restaurant.saas.org.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("org_brand")
public class OrgBrand {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private String name;
    private String logo;
    private Integer status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
