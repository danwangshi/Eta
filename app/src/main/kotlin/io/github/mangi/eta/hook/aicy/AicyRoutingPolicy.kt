package io.github.mangi.eta.hook.aicy

internal enum class AicyRouteDecision {
    /** 交给 Aicy 原生本地业务 Handler 毫秒执行（系统开关、闹钟、电话等） */
    LOCAL_SKILL,
    /** 交给 Eta Agent Runtime 执行（问答、跨 App 复杂任务） */
    ETA_AGENT,
}

/**
 * Aicy 接管模式下的本地技能分流策略。
 *
 * 目标：
 * - 手电筒、WiFi、闹钟、电话等明确单一系统指令继续由 Aicy 原生本地执行，零大模型延迟；
 * - 问答、闲聊、网页检索类意图（包括 Aicy 原生会降级到网页搜索的 `source=search`）与跨 App
 *   复杂任务全部交给 Eta Agent，绝不让问题掉进网页搜索。
 */
internal object AicyRoutingPolicy {
    /** Aicy Biz 枚举中的本地确定性系统指令白名单 */
    private val LOCAL_SYSTEM_BIZ = setOf(
        "CMD",          // 系统开关：手电筒、WiFi、蓝牙、飞行模式、GPS、截图、音量、亮度等
        "CALENDAR",     // 闹钟、日历日程提醒
        "TIMER",        // 倒计时、计时器
        "SCHEDULE",     // 日程提醒
        "TELEPHONE",    // 拨打电话、接听/挂断
        "CONTACTS",     // 联系人查询/拨号
        "MESSAGE",      // 发送短信
        "APP",          // 打开/关闭应用
        "OPEN_ACTION",  // 快捷指令（如微信扫一扫、付款码）
        "OPERATION",    // 系统级操作指令
    )

    /** 复杂多步/复合意图连接词：即使 NLU 命中了本地白名单，含这些特征也说明需要多步推理 */
    private val COMPLEX_INTENT_MARKERS = listOf(
        "然后", "接着", "顺便", "同时", "并且", "然后再", "之后再",
        "帮我查一下", "搜索一下并", "总结一下并", "查一查再",
    )

    private const val COMPLEX_QUERY_LENGTH_THRESHOLD = 45

    fun decide(biz: String?, source: String?, rawQuery: String?): AicyRouteDecision {
        val query = rawQuery?.trim().orEmpty()
        if (query.isEmpty()) return AicyRouteDecision.LOCAL_SKILL

        // Aicy 原生会降级为网页搜索的意图（source=search / search_va），全部转交 Eta Agent
        if (source == "search" || source == "search_va") return AicyRouteDecision.ETA_AGENT

        if (biz !in LOCAL_SYSTEM_BIZ) return AicyRouteDecision.ETA_AGENT

        // 本地白名单内，但属于长文本或明显多步复合指令时交给 Eta 处理
        if (query.length > COMPLEX_QUERY_LENGTH_THRESHOLD) return AicyRouteDecision.ETA_AGENT
        if (COMPLEX_INTENT_MARKERS.any { query.contains(it) }) return AicyRouteDecision.ETA_AGENT

        return AicyRouteDecision.LOCAL_SKILL
    }
}
