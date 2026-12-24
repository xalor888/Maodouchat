package com.maodouchat.server.plugins

/**
 * 维护模式的**全局写拦截**（本会话发现的一处系统性缺口）。
 *
 * ## 问题
 * 后台有「维护模式」开关（`maintenance_mode`），文案是"系统维护中"。但**实际只有 18 处路由**
 * 自己调了 `rejectIfMaintenance()`，而全仓有 143 条写路由（POST/PUT/PATCH/DELETE）。
 * 也就是说：打开维护模式后，**发动态、建会话、加好友照样成功**——开关承诺的"停写"不成立。
 *
 * 逐个路由补 `rejectIfMaintenance()` 是错的做法：143 处漏一处就又回到原点（本会话已因这类
 * 补漏花了好几轮）。正确做法是**在唯一入口拦一次**，并给出明确的放行清单。
 *
 * ## 放行清单（为什么这些必须放行）
 * - `/api/admin/`、`/admin/`：运维要用它把维护模式**关掉**；拦了等于自锁。
 * - `/api/auth/`：运维得先登录。
 * - `/health`、`/api/internal/`：探活与内部调度，不属于"用户写"。
 * - `/ap/`：联邦入站（对端不知道我们在维护；且它有自己的签名/重放防线）。
 *
 * ## 边界
 * 只管**写方法**；GET 一律放行（维护页、状态查询要能读）。
 * 已有的逐路由 `rejectIfMaintenance()` 保留——它们是"就算全局拦漏了也还有人守"的第二道，
 * 只是不再承担主要职责。
 */
internal object MaintenanceGate {

    private val WRITE_METHODS = setOf("POST", "PUT", "PATCH", "DELETE")

    /**
     * 放行前缀。**不带结尾斜杠**——判定时按「等于该前缀 或 以 `前缀/` 开头」，
     * 这样 `/api/admin` 与 `/api/admin/settings` 都能放行。
     * （早先写成 `/api/admin/` 加 `startsWith`，会让 `/api/admin` 本身被拦——
     * 目前恰好没有这条路由，但那是运气，不是设计。）
     *
     * **只列 `/api/` 或 `/admin/` 下的前缀**：`/health` 与 `/ap/` 早先也在这里，
     * 但它们根本不会进到这段判定（下面第一道就把非 `/api`、非 `/admin` 的路径放走了）。
     * 留着会让读代码的人以为"维护模式本来会拦健康检查/联邦入站"——那不是事实，
     * 而是**永远走不到的死配置**。
     */
    private val ALLOW_PREFIXES = listOf(
        "/api/admin",
        "/admin",
        "/api/auth",
        "/api/internal",
    )

    /**
     * 该请求是否应被维护模式拦下。
     *
     * [maintenanceOn] 是**惰性参数**（`() -> Boolean`）而不是 `Boolean`：
     * 传布尔值会让调用方在**每个请求**（包括 GET）都去读一次运行时配置——
     * `RuntimeConfigService.get` 虽快，但它是全站热路径上最高频的那一行。
     * 传 lambda 后，非写请求与 `/api/` 之外的请求**完全不碰配置**。
     */
    fun shouldBlock(method: String, path: String, maintenanceOn: () -> Boolean): Boolean {
        if (method.uppercase() !in WRITE_METHODS) return false
        if (!path.startsWith("/api/") && !path.startsWith("/admin/")) return false
        if (!maintenanceOn()) return false
        return ALLOW_PREFIXES.none { allowed ->
            path == allowed || path.startsWith("$allowed/")
        }
    }
}
