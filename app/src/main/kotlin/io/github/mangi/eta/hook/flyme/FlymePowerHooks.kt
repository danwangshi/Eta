package io.github.mangi.eta.hook.flyme

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.mangi.eta.config.PowerAssistantTarget
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.ModuleLogger
import io.github.mangi.eta.hook.support.HookInstallation
import io.github.mangi.eta.hook.support.HookRegistrar
import io.github.mangi.eta.hook.support.HookSupport
import io.github.mangi.eta.hook.system.AssistantManager
import io.github.mangi.eta.hook.system.assistantBindingFor

/**
 * Flyme 官方双段电源键交互（不依赖 Aicy 开关）：
 * - 短按松开：走原生息屏。
 * - 长按约 0.5s：弹出 Eta / Gemini 会话，同时启动一个延时关机菜单计时任务。
 * - 在计时到期前松开电源键：取消关机任务，保留 Eta 会话（松手不触发息屏）。
 * - 继续长按至约 2.8s：关闭 Eta 会话与悬浮窗，调用原生 showGlobalActions() 弹出关机菜单。
 */
internal object FlymePowerHooks {
    private const val PWM_CLASS = "com.android.server.policy.PhoneWindowManager"
    private const val INJECT_IMPL_CLASS = "com.android.server.policy.PhoneWindowManagerInjectImpl"

    /** 自 0.5s 弹出助理后再持续按住 2.3s 触发关机菜单（累计约 2.8s）。 */
    private const val POWER_MENU_DELAY_AFTER_ASSISTANT_MS = 2_300L

    private val dispatchGate = FlymePowerDispatchGate()
    private val mainHandler by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        Handler(Looper.getMainLooper())
    }

    @Volatile
    private var pendingMenuRunnable: Runnable? = null

    fun install(module: XposedModule, logger: ModuleLogger, classLoader: ClassLoader): HookInstallation {
        val hooks = HookRegistrar(module, logger, "FlymePower")
        return hooks.install {
            hookPowerLongPress(hooks, classLoader)
            hookPowerKeyUp(hooks, classLoader)
            hookInjectStartVoiceActivity(hooks, classLoader)
        }
    }

    private fun hookPowerLongPress(hooks: HookRegistrar, classLoader: ClassLoader) {
        val method = HookSupport.findClassOrNull(classLoader, PWM_CLASS)?.let {
            HookSupport.findMethod(it, "powerLongPress", Long::class.javaPrimitiveType!!)
        }
        if (method == null) {
            hooks.missing("flyme.power-long-press", "PhoneWindowManager.powerLongPress", "Flyme: 未找到 powerLongPress(long)")
            return
        }
        hooks.intercept(
            id = "flyme.power-long-press",
            executable = method,
            description = "PhoneWindowManager.powerLongPress(long)",
            priority = XposedInterface.PRIORITY_HIGHEST,
        ) { chain ->
            val pwm = chain.getThisObject()
            if (Prefs.powerAssistantTarget() == io.github.mangi.eta.config.PowerAssistantTarget.OEM) {
                return@intercept chain.proceed()
            }
            val context = HookSupport.getFieldValue(pwm, "mContext") as? Context
            if (!handlePowerTrigger(context, "FlymePower.longPress", hooks.logger)) {
                return@intercept chain.proceed()
            }
            HookSupport.findField(pwm.javaClass, "mPowerKeyHandled")?.setBoolean(pwm, true)
            scheduleShutdownMenuIfStillPressed(pwm, hooks.logger)
            null
        }
    }

    private fun hookPowerKeyUp(hooks: HookRegistrar, classLoader: ClassLoader) {
        val method = HookSupport.findClassOrNull(classLoader, PWM_CLASS)?.let {
            HookSupport.findMethod(
                it,
                "interceptPowerKeyUp",
                KeyEvent::class.java,
                Boolean::class.javaPrimitiveType!!,
            )
        }
        if (method == null) {
            hooks.skipped("flyme.power-key-up", "PhoneWindowManager.interceptPowerKeyUp", "Flyme: 未找到 interceptPowerKeyUp，跳过取消计时")
            return
        }
        hooks.intercept(
            id = "flyme.power-key-up",
            executable = method,
            description = "PhoneWindowManager.interceptPowerKeyUp(KeyEvent,boolean)",
        ) { chain ->
            cancelPendingMenu(hooks.logger)
            chain.proceed()
        }
    }

    private fun scheduleShutdownMenuIfStillPressed(pwm: Any, logger: ModuleLogger) {
        cancelPendingMenu(logger)
        val runnable = Runnable {
            synchronized(this) {
                pendingMenuRunnable = null
            }
            try {
                dismissAssistantSession(pwm, logger)
                val showMethod = HookSupport.findMethod(pwm.javaClass, "showGlobalActions")
                if (showMethod != null) {
                    HookSupport.findField(pwm.javaClass, "mPowerKeyHandled")?.setBoolean(pwm, true)
                    showMethod.isAccessible = true
                    showMethod.invoke(pwm)
                    logger.debug { "FlymePower: 持续长按触发关机菜单" }
                } else {
                    logger.warn("FlymePower: 未找到 showGlobalActions()")
                }
            } catch (t: Throwable) {
                logger.error("FlymePower: 弹出关机菜单失败", t as? Exception ?: Exception(t))
            }
        }
        synchronized(this) {
            pendingMenuRunnable = runnable
        }
        mainHandler.postDelayed(runnable, POWER_MENU_DELAY_AFTER_ASSISTANT_MS)
    }

    private fun cancelPendingMenu(logger: ModuleLogger) {
        val runnable = synchronized(this) {
            val current = pendingMenuRunnable
            pendingMenuRunnable = null
            current
        }
        if (runnable != null) {
            mainHandler.removeCallbacks(runnable)
            logger.debug { "FlymePower: 电源键已松开，取消关机菜单计时" }
        }
    }

    private fun dismissAssistantSession(pwm: Any, logger: ModuleLogger) {
        runCatching {
            val context = HookSupport.getFieldValue(pwm, "mContext") as? Context ?: return
            // 1. 通过系统服务隐藏当前会话
            val serviceManager = Class.forName("android.os.ServiceManager")
            val binder = serviceManager.getMethod("getService", String::class.java)
                .invoke(null, "voiceinteraction") as? android.os.IBinder
            val stub = Class.forName("com.android.internal.app.IVoiceInteractionManagerService\$Stub")
            val service = stub.getMethod("asInterface", android.os.IBinder::class.java)
                .invoke(null, binder)
            service?.let {
                it.javaClass.getMethod("hideCurrentSession").invoke(it)
            }
            // 2. 强制结束 Eta 的 :voice 进程中的 OverlayService（用 killBackgroundProcesses 清掉 :voice 会重启会话，改用 stopService 对已运行的 Eta 组件生效）
            val etaPkg = assistantBindingFor(PowerAssistantTarget.ETA)?.packageName
            if (etaPkg != null) {
                context.stopService(
                    Intent().setClassName(
                        etaPkg,
                        "io.github.mangi.eta.agent.voice.EtaAssistantOverlayService",
                    )
                )
            }
            // 3. 通过显式广播通知浮窗直接 dismiss（即使 stopService 在不同进程生命周期下延迟销毁，广播也会立即 removeWindow）
            context.sendBroadcast(
                Intent("io.github.mangi.eta.agent.voice.HIDE_FOR_FOREGROUND_OPERATION")
                    .setPackage(etaPkg)
            )
        }.onFailure { logger.debug { "FlymePower: 关闭助理浮窗异常 ${it.javaClass.simpleName}" } }
    }

    private fun hookInjectStartVoiceActivity(hooks: HookRegistrar, classLoader: ClassLoader) {
        val type = HookSupport.findClassOrNull(classLoader, INJECT_IMPL_CLASS)
        val method = type?.let {
            HookSupport.findMethod(it, "startVoiceActivity", Context::class.java, String::class.java)
        }
        if (method == null) {
            hooks.missing(
                "flyme.power-start-voice",
                "PhoneWindowManagerInjectImpl.startVoiceActivity",
                "Flyme: 未找到 startVoiceActivity(Context, String)",
            )
            return
        }
        hooks.intercept(
            id = "flyme.power-start-voice",
            executable = method,
            description = "PhoneWindowManagerInjectImpl.startVoiceActivity(Context,String)",
            priority = XposedInterface.PRIORITY_HIGHEST,
        ) { chain ->
            if (Prefs.powerAssistantTarget() == io.github.mangi.eta.config.PowerAssistantTarget.OEM) {
                return@intercept chain.proceed()
            }
            if (!FlymePowerPolicy.isPowerAssistantEntrance(chain.getArg(1))) {
                return@intercept chain.proceed()
            }
            val context = (chain.getArg(0) as? Context)
                ?: HookSupport.getFieldValue(chain.getThisObject(), "mContext") as? Context
            if (handlePowerTrigger(context, "FlymePower.voiceActivity", hooks.logger)) {
                true
            } else {
                chain.proceed()
            }
        }
    }

    private fun handlePowerTrigger(
        context: Context?,
        source: String,
        logger: ModuleLogger,
    ): Boolean {
        val target = Prefs.powerAssistantTarget()
        if (target == PowerAssistantTarget.OEM || context == null) return false

        val now = SystemClock.uptimeMillis()
        if (dispatchGate.shouldSuppressDuplicate(now)) {
            logger.debug { "$source: 命中去重窗口，吞掉重复电源键助理触发" }
            return true
        }
        if (AssistantManager.showAssistantSession(context, target, logger, source, logFailures = true)) {
            dispatchGate.markLaunched(SystemClock.uptimeMillis())
            return true
        }
        if (target == PowerAssistantTarget.ETA && tryActivityFallback(context, logger)) {
            dispatchGate.markLaunched(SystemClock.uptimeMillis())
            scheduleRecoveryIfNeeded(context, target, logger)
            return true
        }
        scheduleRecoveryIfNeeded(context, target, logger)
        return false
    }

    private fun tryActivityFallback(context: Context, logger: ModuleLogger): Boolean {
        val binding = assistantBindingFor(PowerAssistantTarget.ETA) ?: return false
        val intent = Intent(Intent.ACTION_ASSIST)
            .setPackage(binding.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!HookSupport.resolvesActivity(context, intent)) return false
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            logger.warnThrottled("flyme_power_assist_activity_fallback_failed") { "FlymePower: ACTION_ASSIST 兜底失败" }
            false
        }
    }

    private fun scheduleRecoveryIfNeeded(
        context: Context,
        target: PowerAssistantTarget,
        logger: ModuleLogger,
    ) {
        if (target == PowerAssistantTarget.OEM ||
            !Prefs.isEnabled(Prefs.Keys.ASSISTANT_AUTO_CONFIG)
        ) {
            return
        }
        AssistantManager.scheduleAssistantRecovery(
            context = context,
            logger = logger,
            handler = mainHandler,
            forceRefresh = true,
        )
    }
}
