import 'vue-router'

declare module 'vue-router' {
  interface RouteMeta {
    /** 公开页面（无需登录） */
    public?: boolean
    title?: string
    /**
     * 访问该路由所需权限点，对应登录返回的 permissions（`*` 表示全部）。
     * 支持单个或数组（数组为任一满足即可，与后端 OR 语义一致）。
     */
    permission?: string | string[]
  }
}
