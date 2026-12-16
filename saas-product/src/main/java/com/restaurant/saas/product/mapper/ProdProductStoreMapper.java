package com.restaurant.saas.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.product.entity.ProdProductStore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ProdProductStoreMapper extends BaseMapper<ProdProductStore> {

    /** 条件扣减库存：stock >= qty 才扣，返回 0 表示库存不足/未铺货。M1 无 Redis，DB 行锁兜底。 */
    @Update("UPDATE prod_product_store SET stock = stock - #{qty}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND store_id = #{storeId} AND product_id = #{productId} AND stock >= #{qty}")
    int deductStock(@Param("tenantId") Long tenantId, @Param("storeId") Long storeId,
                    @Param("productId") Long productId, @Param("qty") int qty);

    @Update("UPDATE prod_product_store SET stock = stock + #{qty}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND store_id = #{storeId} AND product_id = #{productId}")
    int addStock(@Param("tenantId") Long tenantId, @Param("storeId") Long storeId,
                 @Param("productId") Long productId, @Param("qty") int qty);
}
