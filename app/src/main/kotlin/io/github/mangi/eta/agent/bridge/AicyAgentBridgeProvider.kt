package io.github.mangi.eta.agent.bridge

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import android.util.Log
import io.github.mangi.eta.agent.runtime.archive.AgentExternalArchivePayload
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeClient
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking

/**
 * Aicy 进程（UID=1000）与 Eta Agent Runtime 之间的安全桥接 ContentProvider。
 *
 * - 安全边界：不使用 manifest permission（Aicy 未声明对应 uses-permission 会被 AMS 拦截），
 *   严格在 call() 第一行校验 Binder.getCallingUid() 必须是 SYSTEM_UID (1000) 或本应用自身 UID。
 * - 非阻塞：start 仅提交任务到后台线程池并立即返回 runId；Aicy 侧按 runId 轮询 poll 拉取增量文本，
 *   避免长任务占用 ContentProvider 的 Binder 线程池。
 */
class AicyAgentBridgeProvider : ContentProvider() {

    private class RunState(val conversationId: String) {
        val lock = Any()
        val chunks = ArrayList<String>()
        var done = false
        var error: String? = null
        var lastUpdatedMs: Long = SystemClock.elapsedRealtime()
    }

    companion object {
        const val AUTHORITY = "io.github.mangi.eta.aicy.bridge"
        const val METHOD_START = "aicy.start"
        const val METHOD_POLL = "aicy.poll"
        const val METHOD_CANCEL = "aicy.cancel"
        const val METHOD_RESET = "aicy.reset"
        const val METHOD_NEW_SESSION = "aicy.new_session"
        const val EXTRA_PROMPT = "prompt"
        const val EXTRA_CONVERSATION_ID = "conversation_id"
        const val EXTRA_RUN_ID = "run_id"
        const val EXTRA_SINCE_INDEX = "since_index"
        const val EXTRA_OK = "ok"
        const val EXTRA_TEXT = "text"
        const val EXTRA_NEXT_INDEX = "next_index"
        const val EXTRA_DONE = "done"
        const val EXTRA_ERROR = "error"

        private const val MAX_HISTORY_TURNS = 6
        private const val STATE_TTL_MS = 5 * 60 * 1000L

        private val executor = Executors.newCachedThreadPool { r -> Thread(r, "Eta-AicyBridge") }

        @Volatile
        private var appContext: Context? = null

        private val states = ConcurrentHashMap<String, RunState>()

        /** 当前 Aicy 会话 ID：每次 Aicy 浮窗启动（onCreate）或清空对话时轮换新 ID */
        @Volatile
        private var activeConversationId: String = "aicy-" + UUID.randomUUID().toString()

        /** 每个 Aicy 会话保存最近若干轮纯文本历史，避免跨进程大对象历史膨胀 */
        private data class TurnPair(val user: String, val assistant: String)

        private val conversationHistory = object : LinkedHashMap<String, MutableList<TurnPair>>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableList<TurnPair>>?): Boolean =
                size > 32
        }

        private const val VOICE_AGENT_GUIDANCE =
            "\n\n【当前对话渠道】你正在通过魅族 Aicy 语音助手的界面与用户对话（文字已实时展示给 Aicy 并流式朗读）。" +
                "要求：1) 回答简洁口语化，像真人语音对话一样直接给结论，避免长篇 Markdown 表格、复杂标题或代码块（确需列举时简短分点）；" +
                "2) 需要跨应用操作、查资料、查日程便签时直接调用工具执行（优先后台虚拟屏跨应用操作），执行完毕后给出结果总结，不要只口头描述步骤而不调用工具；" +
                "3) 工具执行中途如需插入简短说明，一句话带过即可。"

        private fun buildHistory(conversationId: String): List<AgentModelClient.ConversationMessage> {
            synchronized(conversationHistory) {
                val turns = conversationHistory[conversationId] ?: return emptyList()
                return turns.flatMap { listOf(
                    AgentModelClient.ConversationMessage(role = "user", content = it.user),
                    AgentModelClient.ConversationMessage(role = "assistant", content = it.assistant),
                ) }
            }
        }

        private fun recordHistory(conversationId: String, prompt: String, answer: String) {
            synchronized(conversationHistory) {
                val list = conversationHistory.getOrPut(conversationId) { mutableListOf() }
                list.add(TurnPair(prompt, answer))
                while (list.size > MAX_HISTORY_TURNS) list.removeAt(0)
            }
        }

        private fun runAgent(app: Context, state: RunState, runId: String, prompt: String) {
            try {
                val baseConfig = runBlocking {
                    RuntimeConfigRepository.assistantOverlayRuntimeConfig()
                        ?: RuntimeConfigRepository.currentRuntimeConfig()
                } ?: run {
                    synchronized(state.lock) {
                        state.done = true
                        state.error = "请先在 Eta 中配置并启用一个模型服务商"
                    }
                    return
                }
                val config = baseConfig.copy(
                    systemPrompt = baseConfig.systemPrompt + VOICE_AGENT_GUIDANCE,
                    terminalTools = Prefs.isEnabled(Prefs.Keys.AGENT_TERMINAL_TOOLS),
                    browserTools = Prefs.isEnabled(Prefs.Keys.AGENT_BROWSER_TOOLS),
                    deviceDirectTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_DIRECT_TOOLS),
                    deviceSensitiveReadTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_READ_TOOLS),
                    deviceSensitiveActionTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_ACTION_TOOLS),
                    autoCompactionEnabled = Prefs.isEnabled(Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED),
                    subagentTools = Prefs.isEnabled(Prefs.Keys.AGENT_SUBAGENT_ENABLED),
                )

                val client = AgentRuntimeClient(app, AndroidAgentLogger)
                val history = buildHistory(state.conversationId)
                val conversationKey = "aicy-${state.conversationId}"
                Log.d("EtaAicyBridge", "start run=$runId conversation=$conversationKey history=${history.size}")
                val archivePayload = AgentExternalArchivePayload(
                    userText = prompt,
                    conversationKey = conversationKey,
                    title = "Aicy：" + prompt.take(36),
                )
                val request = AgentRuntimeWire.RunRequest(
                    runId = runId,
                    prompt = prompt,
                    config = config,
                    images = emptyList(),
                    history = history,
                    handoff = AgentRuntimeWire.EntryHandoff(
                        id = runId,
                        source = AgentRuntimeWire.AICY_BRIDGE_HANDOFF_SOURCE,
                        payload = archivePayload.toJson(),
                    ),
                    modelSessionId = conversationKey,
                )

                // 按工具大类去重的简短进度提示，让用户在等待跨应用操作时了解 Agent 正在工作
                val announcedCategories = HashSet<String>()
                val answerText = StringBuilder()

                val outcome = client.run(request) { event ->
                    when (event) {
                        is AgentEvent.AssistantBlockDelta -> {
                            if (event.kind == AgentEvent.AssistantBlockKind.TEXT && event.delta.isNotBlank()) {
                                synchronized(state.lock) {
                                    answerText.append(event.delta)
                                    state.chunks.add(event.delta)
                                    state.lastUpdatedMs = SystemClock.elapsedRealtime()
                                }
                            }
                        }
                        is AgentEvent.ToolStarted -> {
                            val label = progressLabelForTool(event.name) ?: return@run
                            synchronized(state.lock) {
                                if (announcedCategories.add(label)) {
                                    val hint = "\n$label…\n"
                                    answerText.append(hint)
                                    state.chunks.add(hint)
                                    state.lastUpdatedMs = SystemClock.elapsedRealtime()
                                }
                            }
                        }
                        else -> Unit
                    }
                }

                synchronized(state.lock) {
                    state.done = true
                    state.lastUpdatedMs = SystemClock.elapsedRealtime()
                    when (outcome) {
                        is AgentRuntimeClient.RunOutcome.Completed -> {
                            runCatching { client.ackResult(runId) }
                            val result = outcome.result
                            if (!result.ok) {
                                state.error = result.error?.ifBlank { null } ?: "Agent 执行未成功"
                            } else {
                                // 兜底：流式增量未包含最终回答时（如仅输出了进度提示或工具轮文本），补发 result.content
                                val finalContent = result.content.trim()
                                if (finalContent.isNotEmpty()) {
                                    val streamed = answerText.toString()
                                    if (!streamed.contains(finalContent)) {
                                        val prefix = if (streamed.isNotEmpty() && !streamed.endsWith("\n")) "\n\n" else ""
                                        state.chunks.add(prefix + finalContent)
                                        answerText.append(prefix).append(finalContent)
                                    }
                                }
                            }
                            val answerClean = result.content.ifBlank { answerText.toString() }.trim()
                            if (answerClean.isNotBlank()) {
                                recordHistory(state.conversationId, prompt, answerClean.take(2000))
                            }
                        }
                        AgentRuntimeClient.RunOutcome.Detached -> {
                            state.error = "任务已中断"
                        }
                    }
                }
            } catch (t: Throwable) {
                synchronized(state.lock) {
                    state.done = true
                    state.error = t.message ?: t.javaClass.simpleName
                    state.lastUpdatedMs = SystemClock.elapsedRealtime()
                }
            }
        }

        private fun progressLabelForTool(name: String): String? = when (name) {
            "launch_app", "open_uri" -> "正在打开应用"
            "tap", "tap_element", "click", "click_element", "swipe", "input_text", "type_text",
            "scroll", "press_back", "press_home", "gui_action", "agent_act" -> "正在操作界面"
            "observe_screen", "screenshot", "get_screen" -> null // 看屏操作高频且无声无息更合适
            "web_search", "search_web", "fetch_url" -> "正在联网检索"
            else -> null
        }

        private fun cleanupOldStates() {
            val now = SystemClock.elapsedRealtime()
            states.entries.removeIf { now - it.value.lastUpdatedMs > STATE_TTL_MS }
        }
    }

    override fun onCreate(): Boolean {
        appContext = context?.applicationContext
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val uid = Binder.getCallingUid()
        if (uid != Process.SYSTEM_UID && uid != Process.myUid()) {
            return errorBundle("Unauthorized caller uid=$uid")
        }
        return when (method) {
            METHOD_START -> handleStart(arg ?: extras?.getString(EXTRA_PROMPT).orEmpty(), extras)
            METHOD_POLL -> handlePoll(arg ?: extras?.getString(EXTRA_RUN_ID).orEmpty(), extras)
            METHOD_CANCEL -> handleCancel(arg ?: extras?.getString(EXTRA_RUN_ID).orEmpty())
            METHOD_RESET -> {
                val convId = arg ?: extras?.getString(EXTRA_CONVERSATION_ID).orEmpty()
                synchronized(conversationHistory) { conversationHistory.remove(convId) }
                Bundle().apply { putBoolean(EXTRA_OK, true) }
            }
            METHOD_NEW_SESSION -> {
                val oldId = activeConversationId
                activeConversationId = "aicy-" + UUID.randomUUID().toString()
                synchronized(conversationHistory) { conversationHistory.remove(oldId) }
                Bundle().apply {
                    putBoolean(EXTRA_OK, true)
                    putString(EXTRA_CONVERSATION_ID, activeConversationId)
                }
            }
            else -> errorBundle("Unknown method: $method")
        }
    }

    private fun handleStart(prompt: String, extras: Bundle?): Bundle {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) return errorBundle("Empty prompt")
        val app = context?.applicationContext ?: appContext ?: return errorBundle("Context unavailable")

        // 确保 Prefs 初始化（ContentProvider.onCreate 可能早于自定义 Application 初始化路径的懒加载）
        Prefs.initLocal(app)

        cleanupOldStates()
        val runId = "aicy-" + UUID.randomUUID().toString()
        val conversationId = extras?.getString(EXTRA_CONVERSATION_ID)?.ifBlank { null } ?: activeConversationId
        val state = RunState(conversationId)
        states[runId] = state

        executor.execute {
            runAgent(app, state, runId, cleanPrompt)
        }

        return Bundle().apply {
            putBoolean(EXTRA_OK, true)
            putString(EXTRA_RUN_ID, runId)
        }
    }

    private fun handlePoll(runId: String, extras: Bundle?): Bundle {
        val state = states[runId] ?: return Bundle().apply {
            putBoolean(EXTRA_OK, false)
            putBoolean(EXTRA_DONE, true)
            putString(EXTRA_ERROR, "Run not found: $runId")
        }
        val since = (extras?.getInt(EXTRA_SINCE_INDEX, 0) ?: 0).coerceAtLeast(0)
        return synchronized(state.lock) {
            val end = state.chunks.size
            val text = if (since in 0..end) state.chunks.subList(since, end).joinToString("") else ""
            Bundle().apply {
                putBoolean(EXTRA_OK, true)
                putString(EXTRA_TEXT, text)
                putInt(EXTRA_NEXT_INDEX, end)
                putBoolean(EXTRA_DONE, state.done)
                putString(EXTRA_ERROR, state.error)
            }
        }
    }

    private fun handleCancel(runId: String): Bundle {
        val app = context?.applicationContext ?: appContext
        states[runId]?.let { state ->
            synchronized(state.lock) {
                state.done = true
                state.lastUpdatedMs = SystemClock.elapsedRealtime()
            }
            if (app != null) {
                runCatching { AgentRuntimeClient(app, AndroidAgentLogger).cancelRun(runId) }
            }
        }
        return Bundle().apply { putBoolean(EXTRA_OK, true) }
    }

    private fun errorBundle(msg: String): Bundle = Bundle().apply {
        putBoolean(EXTRA_OK, false)
        putString(EXTRA_ERROR, msg)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
