package com.restaurant.saas.insight.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.insight.entity.InsightPatrolSubscription;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface InsightPatrolSubscriptionMapper extends BaseMapper<InsightPatrolSubscription> {

    /**
     * 原子抢占某天的巡检资格：仅当订阅开启且当天尚未巡检成功时更新成功（返回 1），
     * 多实例 / 重复调度下同一用户同一天最多只巡检一次。
     */
    @Update("UPDATE insight_patrol_subscription SET last_patrol_date = #{date}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND enabled = 1 AND (last_patrol_date IS NULL OR last_patrol_date <> #{date})")
    int claimDaily(@Param("id") Long id, @Param("date") String date);
}
