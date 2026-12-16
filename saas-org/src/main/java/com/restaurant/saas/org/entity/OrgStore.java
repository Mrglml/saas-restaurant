package com.restaurant.saas.org.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("org_store")
public class OrgStore {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long brandId;
    private String code;
    private String name;
    private String address;
    private String contactPhone;
    private Integer businessStatus;
    private Integer status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
