package io.github.mangi.eta.hook.flyme

import android.content.Context
import android.content.Intent
import io.github.libxposed.api.XposedModule
import io.github.mangi.eta.config.PowerAssistantTarget
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.ModuleLogger
import io.github.mangi.eta.hook.support.HookInstallation
import io.github.mangi.eta.hook.support.HookRegistrar
import io.github.mangi.eta.hook.support.HookSupport
import io.github.mangi.eta.hook.system.AssistantManager

/**
 * Flyme 识屏统一入口：`NavBarActionsConfig.helpStartAI(Context, String)`。
 * SystemUI 的 Home 长按、mBack 长按与 mBack 重压均汇聚到该方法，再向 Aicy 发送 AI_BAR 服务请求。
 * 开关开启时拦截为唤起当前默认助理（Eta 屏幕问答 / Gemini），关闭或失败时回落 Aicy 原识屏。
 */
internal object FlymeScreenSearchHooks {
    private const val NAV_BAR_ACTIONS_CLASS = "com.flyme.systemui.navigationbar.actions.NavBarActionsConfig"

    fun install(module: XposedModule, rootLogger: ModuleLogger, classLoader: ClassLoader): HookInstallation {
        val hooks = HookRegistrar(module, rootLogger, "FlymeScreenSearch")
        return hooks.install {
            val type = HookSupport.findClassOrNull(classLoader, NAV_BAR_ACTIONS_CLASS)
            val method = type?.let {
                HookSupport.findMethod(it, "helpStartAI", Context::class.java, String::class.java)
            }
            if (type == null) {
                skipped(
                    "flyme.screen-search-help-start-ai",
                    "NavBarActionsConfig.helpStartAI",
                    "当前系统未提供 Flyme NavBarActionsConfig，跳过识屏接管",
                )
                return@install
            }
            if (method == null) {
                missing(
                    "flyme.screen-search-help-start-ai",
                    "NavBarActionsConfig.helpStartAI",
                    "Flyme: 未找到 NavBarActionsConfig.helpStartAI(Context, String)",
                )
                return@install
            }
            intercept(
                id = "flyme.screen-search-help-start-ai",
                executable = method,
                description = "NavBarActionsConfig.helpStartAI(Context,String)",
            ) { chain ->
                if (!Prefs.isEnabled(Prefs.Keys.GESTURE_BAR_CIRCLE_TO_SEARCH)) {
                    return@intercept chain.proceed()
                }
                val context = chain.getArg(0) as? Context
                if (context == null) return@intercept chain.proceed()
                val target = Prefs.powerAssistantTarget()
                if (target == PowerAssistantTarget.OEM) return@intercept chain.proceed()
                val shown = AssistantManager.showAssistantSession(
                    context = context,
                    target = target,
                    logger = hooks.logger,
                    source = "FlymeScreenSearch",
                    logFailures = true,
                ) || tryActivityFallback(context, target)
                if (shown) null else chain.proceed()
            }
        }
    }

    private fun tryActivityFallback(context: Context, target: PowerAssistantTarget): Boolean {
        val binding = io.github.mangi.eta.hook.system.assistantBindingFor(target) ?: return false
        val intent = Intent(Intent.ACTION_ASSIST)
            .setPackage(binding.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!HookSupport.resolvesActivity(context, intent)) return false
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
