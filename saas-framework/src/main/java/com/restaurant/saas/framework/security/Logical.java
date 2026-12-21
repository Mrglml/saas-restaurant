package com.restaurant.saas.framework.security;

/** 多个权限点之间的组合逻辑。 */
public enum Logical {
    /** 任一满足即可。 */
    OR,
    /** 全部满足。 */
    AND
}
