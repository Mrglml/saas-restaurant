package com.restaurant.saas.framework.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 接口级权限点校验（RBAC）：标注在 Controller 类或方法上，要求当前登录用户拥有指定权限点之一/全部。
 * 权限点来自 JWT 的 permissions（登录时按 sys_user_role → sys_role_menu → sys_menu.permission 聚合），
 * 支持通配：`*` 表示全部；`前缀:*`（如 member:*）匹配该前缀下任意权限点。
 * 未登录返回 40101；无权限返回 40301。
 */
@Documented
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequiresPermission {

    /** 需要的权限点，如 member:member:list；多个时按 logical 组合。 */
    String[] value();

    /** 多个权限点的组合方式，默认任一满足（OR）。 */
    Logical logical() default Logical.OR;
}
