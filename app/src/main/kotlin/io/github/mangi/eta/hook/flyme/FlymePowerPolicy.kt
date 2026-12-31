package io.github.mangi.eta.hook.flyme

import io.github.mangi.eta.core.ModuleConfig

internal object FlymePowerPolicy {
    fun isPowerAssistantEntrance(entrance: Any?): Boolean =
        entrance == "power_long_press"
}

internal class FlymePowerDispatchGate(
    private val dedupWindowMs: Long = ModuleConfig.INTERCEPT_DEDUP_WINDOW_MS,
) {
    private var lastLaunchUptimeMs: Long? = null

    @Synchronized
    fun shouldSuppressDuplicate(nowUptimeMs: Long): Boolean {
        val last = lastLaunchUptimeMs ?: return false
        return nowUptimeMs - last in 0L..dedupWindowMs
    }

    @Synchronized
    fun markLaunched(nowUptimeMs: Long) {
        lastLaunchUptimeMs = nowUptimeMs
    }

    @Synchronized
    fun reset() {
        lastLaunchUptimeMs = null
    }
}
