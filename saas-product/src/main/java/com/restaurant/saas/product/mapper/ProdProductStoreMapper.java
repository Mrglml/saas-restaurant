package com.restaurant.saas.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.product.entity.ProdProductStore;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ProdProductStoreMapper extends BaseMapper<ProdProductStore> {

    /** 条件扣减库存：stock >= qty 才扣，返回 0 表示库存不足或未铺货；以数据库行锁保证并发安全。 */
    @Update("UPDATE prod_product_store SET stock = stock - #{qty}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND store_id = #{storeId} AND product_id = #{productId} AND stock >= #{qty}")
    int deductStock(@Param("tenantId") Long tenantId, @Param("storeId") Long storeId,
                    @Param("productId") Long productId, @Param("qty") int qty);

    @Update("UPDATE prod_product_store SET stock = stock + #{qty}, updated_at = CURRENT_TIMESTAMP "
            + "WHERE tenant_id = #{tenantId} AND store_id = #{storeId} AND product_id = #{productId}")
    int addStock(@Param("tenantId") Long tenantId, @Param("storeId") Long storeId,
                 @Param("productId") Long productId, @Param("qty") int qty);

    @Insert("INSERT INTO prod_stock_release(tenant_id,store_id,biz_no,product_id,qty) "
            + "VALUES(#{tenant},#{store},#{biz},#{product},#{qty})")
    int recordRelease(@Param("tenant") Long tenant, @Param("store") Long store, @Param("biz") String biz,
                      @Param("product") Long product, @Param("qty") int qty);

    @Select("SELECT qty FROM prod_stock_release WHERE tenant_id=#{tenant} AND store_id=#{store} "
            + "AND biz_no=#{biz} AND product_id=#{product} FOR UPDATE")
    Integer releasedQty(@Param("tenant") Long tenant, @Param("store") Long store,
                        @Param("biz") String biz, @Param("product") Long product);

    @Delete("DELETE FROM prod_stock_release WHERE tenant_id=#{tenant} AND store_id=#{store} "
            + "AND biz_no=#{biz} AND product_id=#{product}")
    int discardRelease(@Param("tenant") Long tenant, @Param("store") Long store,
                       @Param("biz") String biz, @Param("product") Long product);
}
