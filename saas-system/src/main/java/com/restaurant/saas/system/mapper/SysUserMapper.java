package com.restaurant.saas.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.restaurant.saas.system.entity.SysUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

@Mapper
public interface SysUserMapper extends BaseMapper<SysUser> {

    @Select("SELECT r.code, r.data_scope AS dataScope, r.brand_id AS brandId "
            + "FROM sys_role r JOIN sys_user_role ur ON ur.role_id = r.id AND ur.tenant_id = r.tenant_id "
            + "WHERE ur.tenant_id = #{tenantId} AND ur.user_id = #{userId} AND r.status = 1")
    List<RoleBrief> selectRoleBriefs(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    @Select("SELECT store_id FROM sys_user_store WHERE tenant_id = #{tenantId} AND user_id = #{userId}")
    List<Long> selectStoreIds(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /** 登录聚合同户角色菜单上的权限点（去重；空权限行忽略）。 */
    @Select("SELECT DISTINCT m.permission FROM sys_menu m "
            + "JOIN sys_role_menu rm ON rm.menu_id = m.id AND rm.tenant_id = #{tenantId} "
            + "JOIN sys_role r ON r.id = rm.role_id AND r.tenant_id = rm.tenant_id "
            + "JOIN sys_user_role ur ON ur.role_id = r.id AND ur.tenant_id = r.tenant_id "
            + "WHERE ur.tenant_id = #{tenantId} AND ur.user_id = #{userId} "
            + "AND r.status = 1 AND m.status = 1 AND m.permission <> ''")
    List<String> selectPermissions(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    class RoleBrief {
        private String code;
        private String dataScope;
        private Long brandId;
        public String getCode() { return code; }
        public void setCode(String code) { this.code = code; }
        public String getDataScope() { return dataScope; }
        public void setDataScope(String dataScope) { this.dataScope = dataScope; }
        public Long getBrandId() { return brandId; }
        public void setBrandId(Long brandId) { this.brandId = brandId; }
    }
}
