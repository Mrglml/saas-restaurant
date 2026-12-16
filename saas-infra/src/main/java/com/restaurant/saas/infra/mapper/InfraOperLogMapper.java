package com.restaurant.saas.infra.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.infra.entity.InfraOperLog;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface InfraOperLogMapper extends BaseMapper<InfraOperLog> {
}
