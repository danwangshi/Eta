package io.github.mangi.eta.hook.aicy

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.ModuleConfig
import io.github.mangi.eta.core.ModuleLogger
import io.github.mangi.eta.hook.support.HookInstallation
import io.github.mangi.eta.hook.support.HookRegistrar
import io.github.mangi.eta.hook.support.HookSupport
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Aicy 大脑接管（仅在「接管 Aicy 大脑」开关开启时生效）：
 * - 在 `BizHandlerManager.d` 处按 [AicyRoutingPolicy] 分流：
 *   - 本地白名单技能（系统开关、闹钟、电话、短信、快捷指令等）原样交给 Aicy 原生 Handler；
 *   - 其余问题/跨 App 任务包装为 `SearchModel`（biz=SEARCH）进入 Aicy 原生 `SearchHandler`（混淆类 `a2`）。
 * - 在 `SearchHandler.M`（onHandleBiz）处初始化气泡数据模型后直接走原生 `c1()`（内部仅调 `BigModelManager.E`），
 *   跳过魅族账号 OAuth 鉴权、大模型灰度白名单与隐私弹窗。
 * - 拦截 `BigModelManager.E` 与停止/清空方法，将流式任务桥接到 Eta 的 `AicyAgentBridgeProvider`，
 *   把 Eta Agent 的增量文本通过原生 listener 回调给 `a2$b`，由 Aicy 原生完成气泡打字机、分句 TTS 与收尾。
 */
internal object AicyBrainHooks {
    private const val BIZ_MANAGER_CLASS = "com.meizu.ai.voiceplatform.bizframework.c"
    private const val ENGINE_MODEL_CLASS = "com.meizu.ai.voiceplatformcommon.engine.model.EngineModel"
    private const val SEARCH_MODEL_CLASS = "com.meizu.ai.voiceplatformcommon.engine.model.SearchModel"
    private const val BIG_MODEL_MANAGER_CLASS = "com.meizu.voiceassistant.business.bigmodel.BigModelManager"
    private const val SEARCH_HANDLER_CLASS = "com.meizu.voiceassistant.business.bizhandler.a2"
    private const val FLOAT_WINDOW_SERVICE_CLASS = "com.meizu.voiceassistant.service.FloatWindowService"

    private const val BRIDGE_AUTHORITY = "io.github.mangi.eta.aicy.bridge"
    private const val METHOD_START = "aicy.start"
    private const val METHOD_POLL = "aicy.poll"
    private const val METHOD_CANCEL = "aicy.cancel"
    private const val METHOD_RESET = "aicy.reset"
    private const val METHOD_NEW_SESSION = "aicy.new_session"

    private val mainHandler by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { Handler(Looper.getMainLooper()) }

    @Volatile
    private var activeRunCancelFlag: AtomicBoolean? = null

    @Volatile
    private var activeEtaRunId: String? = null

    @Volatile
    private var localWorkerThread: Thread? = null

    fun install(module: XposedModule, rootLogger: ModuleLogger, classLoader: ClassLoader): HookInstallation {
        val hooks = HookRegistrar(module, rootLogger, "AicyBrain")
        return hooks.install {
            hookRouting(hooks, classLoader)
            hookSearchHandler(hooks, classLoader)
            hookBigModelManager(hooks, classLoader)
            hookFloatWindowSession(hooks, classLoader)
        }
    }

    private fun hookRouting(hooks: HookRegistrar, classLoader: ClassLoader) {
        val managerClass = HookSupport.findClassOrNull(classLoader, BIZ_MANAGER_CLASS) ?: run {
            hooks.missing("aicy.route-dispatch", "BizHandlerManager", "Aicy: 未找到 bizframework.c")
            return
        }
        val engineModelClass = HookSupport.findClassOrNull(classLoader, ENGINE_MODEL_CLASS) ?: return
        val searchModelClass = HookSupport.findClassOrNull(classLoader, SEARCH_MODEL_CLASS) ?: return
        val v7eClass = HookSupport.findClassOrNull(classLoader, "v7.e") ?: return
        val sessionClass = HookSupport.findClassOrNull(classLoader, "com.meizu.ai.voiceplatform.bizframework.j") ?: return

        val dMethod = HookSupport.findMethod(managerClass, "d", sessionClass, engineModelClass, v7eClass)

        if (dMethod == null) {
            hooks.missing("aicy.route-dispatch", "BizHandlerManager.d", "Aicy: 未找到 bizframework.c.d 分发入口")
            return
        }

        val searchFromMethod = searchModelClass.methods.firstOrNull {
            it.name == "from" && java.lang.reflect.Modifier.isStatic(it.modifiers)
        }
        val searchContentField = HookSupport.findField(searchModelClass, "searchContent")

        fun wrapToSearchModel(model: Any, cleanText: String): Any? = runCatching {
            val created = if (searchFromMethod != null) {
                (searchFromMethod.invoke(null, model) as Any).also {
                    searchContentField?.set(it, cleanText)
                }
            } else {
                searchModelClass.getDeclaredConstructor().newInstance().also { inst ->
                    HookSupport.findField(inst.javaClass, "speakContent")?.set(inst, cleanText)
                    searchContentField?.set(inst, cleanText)
                }
            }
            HookSupport.findField(created.javaClass, "source")?.set(created, "chat")
            val isVoice = model.javaClass.getField("isVoiceQuery").getBoolean(model)
            HookSupport.findField(created.javaClass, "isVoiceQuery")?.setBoolean(created, isVoice)
            created
        }.getOrNull()

        // 主分发入口 d(session, model, callback)
        hooks.intercept("aicy.route-dispatch", dMethod, "BizHandlerManager.d") { chain ->
            val enabled = Prefs.isEnabled(Prefs.Keys.AICY_BRAIN_TAKEOVER)
            val model = chain.getArg(1)
            val bizName = model?.let { HookSupport.getFieldValue(it, "biz")?.toString() }
            val source = model?.let { HookSupport.getFieldValue(it, "source") as? String }
            val speak = model?.let { HookSupport.getFieldValue(it, "speakContent") as? String }
            val query = if (!speak.isNullOrBlank()) speak else model?.let { HookSupport.getFieldValue(it, "searchContent") as? String }
            if (!enabled || model == null || query.isNullOrBlank()) {
                if (enabled) hooks.logger.warn("AicyBrain route d: enabled=$enabled, biz=$bizName, query=$query (pass)")
                return@intercept chain.proceed()
            }
            if (AicyRoutingPolicy.decide(bizName, source, query) == AicyRouteDecision.LOCAL_SKILL) {
                hooks.logger.warn("AicyBrain route d: LOCAL [$bizName] $query")
                return@intercept chain.proceed()
            }
            val clean = query
            val wrapped = wrapToSearchModel(model, clean)
            hooks.logger.warn("AicyBrain route d: -> ETA AGENT [$bizName] $clean (wrapped=${wrapped != null})")
            if (wrapped != null) {
                chain.proceed(chain.args.toMutableList().apply { this[1] = wrapped }.toTypedArray())
                null
            } else chain.proceed()
        }

        // 多轮追问入口 f(j, int, Object, EngineModel)：非白名单改走 d 交给 Eta Agent，避免落入原技能或网页搜索
        val fMethod = HookSupport.findMethod(
            managerClass, "f",
            sessionClass, Int::class.javaPrimitiveType!!, Object::class.java, engineModelClass,
        )
        if (fMethod != null) {
            hooks.intercept("aicy.route-followup", fMethod, "BizHandlerManager.f") { chain ->
                if (!Prefs.isEnabled(Prefs.Keys.AICY_BRAIN_TAKEOVER)) return@intercept chain.proceed()
                val model = chain.getArg(3) ?: return@intercept chain.proceed()
                val bizName = HookSupport.getFieldValue(model, "biz")?.toString()
                val source = HookSupport.getFieldValue(model, "source") as? String
                val query = HookSupport.getFieldValue(model, "speakContent") as? String
                if (query.isNullOrBlank()) return@intercept chain.proceed()
                if (AicyRoutingPolicy.decide(bizName, source, query) == AicyRouteDecision.LOCAL_SKILL) {
                    hooks.logger.warn("AicyBrain followup f: LOCAL [$bizName] $query")
                    return@intercept chain.proceed()
                }
                val clean = query
                val wrapped = wrapToSearchModel(model, clean)
                hooks.logger.warn("AicyBrain followup f: redirect -> d (ETA AGENT) $clean")
                runCatching {
                    dMethod.invoke(chain.getThisObject(), chain.getArg(0), wrapped ?: model, null)
                }
                false
            }
        }
    }

    private fun hookSearchHandler(hooks: HookRegistrar, classLoader: ClassLoader) {
        val handlerClass = HookSupport.findClassOrNull(classLoader, SEARCH_HANDLER_CLASS) ?: run {
            hooks.skipped("aicy.search-handler", "SearchHandler", "非 Aicy 环境，跳过 SearchHandler Hook")
            return
        }

        // 让原生 M(EngineModel) 完整初始化字段与气泡观察器（G/C/ne.i/A），
        // 仅拦截 OAuth 成功后的公开回调 a1() -> 跳过 llm_grant 隐私弹窗检查直接进入 c1()
        val a1Method = HookSupport.findMethod(handlerClass, "a1")
        if (a1Method != null) {
            hooks.intercept(
                id = "aicy.search-handler-a1",
                executable = a1Method,
                description = "SearchHandler.a1() (OAuth success)",
                priority = XposedInterface.PRIORITY_HIGHEST,
            ) { chain ->
                if (!Prefs.isEnabled(Prefs.Keys.AICY_BRAIN_TAKEOVER)) {
                    return@intercept chain.proceed()
                }
                val handler = chain.getThisObject()
                val invoked = runCatching {
                    val c1 = HookSupport.findMethod(handler.javaClass, "c1") ?: error("找不到 c1()")
                    c1.isAccessible = true
                    c1.invoke(handler)
                    true
                }.getOrElse { t ->
                    hooks.logger.error("AicyBrain: 调用 c1() 失败，回落 a1() 原逻辑", t as? Exception ?: Exception(t))
                    false
                }
                if (invoked) null else chain.proceed()
            }
        } else {
            hooks.missing("aicy.search-handler-a1", "a2.a1()", "Aicy: 未找到 SearchHandler.a1() 方法")
        }
    }

    private fun hookBigModelManager(hooks: HookRegistrar, classLoader: ClassLoader) {
        val managerClass = HookSupport.findClassOrNull(classLoader, BIG_MODEL_MANAGER_CLASS) ?: run {
            hooks.skipped("aicy.bigmodel-manager", "BigModelManager", "非 Aicy 环境，跳过 BigModelManager Hook")
            return
        }
        val listenerClass = HookSupport.findClassOrNull(classLoader, "$BIG_MODEL_MANAGER_CLASS\$a") ?: run {
            hooks.missing("aicy.listener-class", "BigModelManager\$a", "Aicy: 未找到 BigModelManager.a 接口")
            return
        }

        // 0. 大模型资格检查 B()：接管模式下恒 true，确保 SearchHandler.M 不会降级跳浏览器网页搜索
        HookSupport.findMethod(managerClass, "B")?.let { methodB ->
            hooks.intercept("aicy.bigmodel-b", methodB, "BigModelManager.B()") { chain ->
                if (Prefs.isEnabled(Prefs.Keys.AICY_BRAIN_TAKEOVER)) true else chain.proceed()
            }
        }

        // 1. 大模型请求主入口 E(String, boolean, BigModelManager$a)
        val methodE = HookSupport.findMethod(
            managerClass, "E",
            String::class.java, Boolean::class.javaPrimitiveType!!, listenerClass,
        )
        if (methodE != null) {
            val listenerMethodD = listenerClass.getMethod("d", String::class.java, String::class.java, Boolean::class.javaPrimitiveType!!)
            val listenerMethodFinish = listenerClass.getMethod("onFinish")
            val listenerMethodError = listenerClass.getMethod("c", Exception::class.java)

            hooks.intercept(
                id = "aicy.bigmodel-e",
                executable = methodE,
                description = "BigModelManager.E(String,boolean,a)",
                priority = XposedInterface.PRIORITY_HIGHEST,
            ) { chain ->
                val enabled = Prefs.isEnabled(Prefs.Keys.AICY_BRAIN_TAKEOVER)
                hooks.logger.warn("AicyBrain BigModel.E enter: enabled=$enabled")
                if (!enabled) {
                    return@intercept chain.proceed()
                }
                val prompt = (chain.getArg(0) as? String).orEmpty()
                val listener = chain.getArg(2) ?: return@intercept chain.proceed()

                cancelActiveEtaRun(hooks.logger)
                val cancelFlag = AtomicBoolean(false)
                activeRunCancelFlag = cancelFlag

                // 同步原引擎内部字段，保持 Aicy 状态栏/打断状态一致
                setStaticBooleanField(managerClass, "f28279r", false)
                setStaticObjectField(managerClass, "f28267f", listener)
                runCatching { HookSupport.findMethod(managerClass, "I", Boolean::class.javaPrimitiveType!!)?.invoke(null, true) }

                val thread = Thread({
                    executeEtaBridgeAndStream(prompt, listener, listenerMethodD, listenerMethodFinish, listenerMethodError, cancelFlag, hooks.logger)
                }, "Eta-AicyStream")
                localWorkerThread = thread
                thread.start()
                null
            }
        } else {
            hooks.missing("aicy.bigmodel-e", "BigModelManager.E", "Aicy: 未找到 BigModelManager.E 方法")
        }

        // 2. 停止/打断总闸 j()
        HookSupport.findMethod(managerClass, "j")?.let { methodJ ->
            hooks.intercept("aicy.bigmodel-j", methodJ, "BigModelManager.j()") { chain ->
                if (Prefs.isEnabled(Prefs.Keys.AICY_BRAIN_TAKEOVER)) {
                    cancelActiveEtaRun(hooks.logger)
                    // 清理原引擎 listener 字段，避免下次 l()/j() 重入
                    setStaticObjectField(managerClass, "f28267f", null)
                    runCatching { HookSupport.findMethod(managerClass, "I", Boolean::class.javaPrimitiveType!!)?.invoke(null, false) }
                }
                chain.proceed()
            }
        }

        // 3. 新建/清空会话 l() 与切换模式 H(int) 同步清空 Eta 桥历史
        HookSupport.findMethod(managerClass, "l")?.let { methodL ->
            hooks.intercept("aicy.bigmodel-l", methodL, "BigModelManager.l()") { chain ->
                if (Prefs.isEnabled(Prefs.Keys.AICY_BRAIN_TAKEOVER)) {
                    resetBridgeHistory()
                    cancelActiveEtaRun(hooks.logger)
                }
                chain.proceed()
            }
        }
        HookSupport.findMethod(managerClass, "H", Int::class.javaPrimitiveType!!)?.let { methodH ->
            hooks.intercept("aicy.bigmodel-h", methodH, "BigModelManager.H(int)") { chain ->
                if (Prefs.isEnabled(Prefs.Keys.AICY_BRAIN_TAKEOVER)) {
                    resetBridgeHistory()
                }
                chain.proceed()
            }
        }
    }

    private fun executeEtaBridgeAndStream(
        prompt: String,
        listener: Any,
        methodD: Method,
        methodFinish: Method,
        methodError: Method,
        cancelFlag: AtomicBoolean,
        logger: ModuleLogger,
    ) {
        try {
            val context = resolveAppContext()
            if (context == null) {
                postError(listener, methodError, "Eta 应用上下文不可用", cancelFlag)
                return
            }
            val resolver = context.contentResolver
            val uri = Uri.parse("content://$BRIDGE_AUTHORITY")

            // 发起任务
            val startBundle = Bundle().apply { putString("prompt", prompt) }
            val startResult = resolver.call(uri, METHOD_START, prompt, startBundle)
            val runId = startResult?.getString("run_id")
            if (runId.isNullOrEmpty()) {
                val err = startResult?.getString("error") ?: "启动 Eta Agent 失败"
                postError(listener, methodError, err, cancelFlag)
                return
            }
            activeEtaRunId = runId

            var since = 0
            val msgId = "eta-" + System.currentTimeMillis()
            while (!cancelFlag.get()) {
                val pollExtras = Bundle().apply { putInt("since_index", since) }
                val poll = resolver.call(uri, METHOD_POLL, runId, pollExtras)
                if (poll == null) {
                    Thread.sleep(300)
                    continue
                }
                since = poll.getInt("next_index", since)
                val textChunk = poll.getString("text").orEmpty()
                val done = poll.getBoolean("done", false)
                val err = poll.getString("error")

                if (textChunk.isNotEmpty() && !cancelFlag.get()) {
                    // 注意：进度提示行与正式文本一起送入原生气泡，原生按标点分句 TTS 朗读
                    mainHandler.post {
                        if (!cancelFlag.get()) {
                            runCatching { methodD.invoke(listener, textChunk, msgId, false) }
                        }
                    }
                }
                if (done) {
                    if (!cancelFlag.get()) {
                        if (err != null && since == 0) {
                            postError(listener, methodError, err, cancelFlag)
                        } else {
                            mainHandler.post {
                                if (!cancelFlag.get()) {
                                    setStaticObjectFieldFor(managerClassField, null)
                                    runCatching { methodFinish.invoke(listener) }
                                }
                            }
                        }
                    }
                    return
                }
                Thread.sleep(180)
            }
        } catch (t: Throwable) {
            logger.error("AicyBrain: Eta 桥接异常", t as? Exception ?: Exception(t))
            postError(listener, methodError, t.message ?: "Agent 执行异常", cancelFlag)
        }
    }

    private var managerClassField: Class<*>? = null

    private fun postError(listener: Any, methodError: Method, msg: String, cancelFlag: AtomicBoolean) {
        if (cancelFlag.get()) return
        mainHandler.post {
            if (!cancelFlag.get()) {
                runCatching { methodError.invoke(listener, Exception(msg)) }
            }
        }
    }

    private fun cancelActiveEtaRun(logger: ModuleLogger) {
        activeRunCancelFlag?.set(true)
        activeRunCancelFlag = null
        localWorkerThread?.interrupt()
        localWorkerThread = null
        val rid = activeEtaRunId
        activeEtaRunId = null
        if (rid != null) {
            Thread({
                runCatching {
                    resolveAppContext()?.contentResolver?.call(
                        Uri.parse("content://$BRIDGE_AUTHORITY"),
                        METHOD_CANCEL,
                        rid,
                        null,
                    )
                }
            }, "Eta-AicyCancel").start()
        }
    }

    private fun resetBridgeHistory() {
        startNewBridgeSession()
    }

    /** 通知 Eta 桥接轮换新会话 ID（每次 Aicy 浮窗启动/清空对话时调用） */
    private fun startNewBridgeSession() {
        Thread({
            runCatching {
                resolveAppContext()?.contentResolver?.call(
                    Uri.parse("content://$BRIDGE_AUTHORITY"),
                    METHOD_NEW_SESSION,
                    null,
                    null,
                )
            }
        }, "Eta-AicyNewSession").start()
    }

    /** Hook FloatWindowService.onCreate：每次 Aicy 浮窗启动开启新的 Eta 归档会话 */
    private fun hookFloatWindowSession(hooks: HookRegistrar, classLoader: ClassLoader) {
        val serviceClass = HookSupport.findClassOrNull(classLoader, FLOAT_WINDOW_SERVICE_CLASS) ?: return
        val onCreate = HookSupport.findMethod(serviceClass, "onCreate") ?: return
        hooks.intercept("aicy.float-session", onCreate, "FloatWindowService.onCreate()") { chain ->
            startNewBridgeSession()
            chain.proceed()
        }
    }

    private fun resolveAppContext(): Context? = runCatching {
        Class.forName("android.app.ActivityThread")
            .getMethod("currentApplication").invoke(null) as? Context
    }.getOrNull()

    private fun setStaticBooleanField(clazz: Class<*>, name: String, value: Boolean) {
        runCatching {
            HookSupport.findField(clazz, name)?.apply { isAccessible = true; setBoolean(null, value) }
        }
    }

    private fun setStaticObjectField(clazz: Class<*>, name: String, value: Any?) {
        runCatching {
            HookSupport.findField(clazz, name)?.apply { isAccessible = true; set(null, value) }
        }
    }

    private fun setStaticObjectFieldFor(@Suppress("UNUSED_PARAMETER") clazz: Class<*>?, value: Any?) {
        runCatching {
            val c = Class.forName(BIG_MODEL_MANAGER_CLASS)
            HookSupport.findField(c, "f28267f")?.apply { isAccessible = true; set(null, null) }
            HookSupport.findField(c, "f28279r")?.apply { isAccessible = true; setBoolean(null, true) }
        }
    }
}
