# Eta Flyme 适配版使用与适配说明

本仓库是 [Eta](https://github.com/Mangi-11/Eta) 的社区 Fork，专门针对 **魅族 Flyme 系统** 做了深度系统级适配，并在原能力基础上修复了本机 Magpie 自签 HTTPS 下语音识别的连接问题。所有适配代码只在 Fork 的 `main` 分支维护，**不推送到上游**。

> 本文档面向 **手机端使用者** 和 **适配代码维护者**；关于 GitHub Actions 如何自动合并上游、冲突隔离与签名 Secrets 配置，请参阅 [Flyme Fork 自动同步与构建说明](FLYME_FORK_SYNC.md)。

---

## 1. 测试与适用环境

| 项目 | 说明 |
| --- | --- |
| 已实机验证机型 | 魅族 20（MEIZU 20） |
| 已实机验证系统 | Flyme 10.5.5.1A（Android 14 / SDK 34） |
| Root / 注入环境 | KernelSU / Magisk Root + LSPosed（libxposed API 102） |
| LSPosed 必需作用域 | `system`（即 system_server）与 `com.android.systemui` |
| 上游原版限制 | 上游 Eta 4.x 仅对 ColorOS 与 HyperOS 做了系统级 LSPosed 适配，Flyme 长按电源键绕过标准 `launchAssistAction`，原版在 Flyme 上无法接管 |

> **其他 Flyme 版本兼容性提示**：适配目标类名与方法签名均基于 Flyme 10.5（Android 14）逆向核实（如 `PhoneWindowManager.powerLongPress`、`NavBarActionsConfig.helpStartAI`）。在 Flyme 11 / Flyme AIOS 等高版本上 Hook 安装器带 `PROTECTIVE` 异常隔离，找不到目标方法时只会跳过对应功能并在 LSPosed 日志中记录 `MISSING/SKIPPED`，不会导致系统崩溃；但具体入口类名若有变动，需要对应调整。

---

## 2. 下载与安装升级

- 固定发布页：<https://github.com/danwangshi/Eta/releases/tag/flyme-latest>
- 固定下载直链（文件名固定为 `Eta-flyme-latest.apk`）：
  <https://github.com/danwangshi/Eta/releases/download/flyme-latest/Eta-flyme-latest.apk>

本 Fork 构建的 Release 包（包名 `io.github.mangi.eta`，不带 `.debug` 后缀）使用固定的自签名证书签名：

- **正常升级**：直接在原包基础上覆盖安装（系统内点 APK 安装即可），应用数据、聊天记录、模型配置全部保留，无需重启手机（仅 App 内功能生效）；若更新了 Hook 代码或升级了 Root/LSPosed 路径变动，重启一次手机即可让 system_server 与 SystemUI 加载最新 Hook。
- **首次从官方版切换到本适配版**：签名与上游官方版不同，必须先卸载官方版才能安装。
  - ⚠️ **卸载前务必完整备份数据**！Android 卸载应用会同时清除该应用的 AndroidKeystore 加密密钥（导致加密保存的 API Key / 语音凭据无法解密），并在重装后因 UID 变化重置悬浮窗权限、桌面快捷方式与默认助理绑定。有 Root 时可先 `tar` 备份 `/data/data/io.github.mangi.eta` 与 `/data/user_de/0/io.github.mangi.eta`。

---

## 3. 首次启用配置步骤（Flyme 必做）

1. **LSPosed 激活并勾选作用域**
   - 在 LSPosed 管理器中找到 `Eta`，确认开启模块。
   - 作用域勾选 **`系统框架（system）`**、**`系统界面（com.android.systemui）`** 和 **`Aicy（com.meizu.voiceassistant）`**（勾选 Aicy 才能在 Aicy 界面里接管大脑）。
   - 重启手机。
2. **授予系统权限（重点检查「悬浮窗」）**
   - 进入 Eta「权限管理」，确认授予：**悬浮窗显示（`SYSTEM_ALERT_WINDOW`）**、无障碍、通知读取、麦克风、通知权限。
   - **悬浮窗权限尤为关键**：若未授予悬浮窗权限，长按电源键唤起的 Eta 浮窗面板会在创建后瞬间自毁（表现为屏幕一闪而过）。可通过下面命令检查/恢复：
     ```powershell
     adb shell appops get io.github.mangi.eta SYSTEM_ALERT_WINDOW
     # 若显示 ignore，执行：
     adb shell appops set io.github.mangi.eta SYSTEM_ALERT_WINDOW allow
     ```
3. **设置电源键助理目标与识屏问答**
   - 打开 Eta「设置」：
     - 将「长按电源按钮」选为 **Eta**（也可选 Gemini，选「系统默认」则关闭电源键拦截）。
     - 建议打开「自动设置默认助理」，Eta 会在开机/解锁时自动维持默认数字助理绑定，并拦截 Aicy（`com.meizu.voiceassistant`）抢回 `assistant` / `voice_interaction_service` 设置。
     - 打开「**长按导航栏识屏问答**」（该开关在 Flyme 设备上替代了原版的「手势条长按一圈即搜」），电源键助理目标需先选为 Eta 或 Gemini 才会生效。
   - **Flyme 的 Aicy 电源键开关不需要打开**：保持 Flyme 设置里 Aicy「长按电源键唤醒」关闭（`power_long_press_voice = 0`）或打开均可，我们的双段交互完全独立于 Aicy 开关工作。

---

## 4. 交互与使用说明

### 4.1 电源键官方双段长按交互

适配后完整还原魅族原生的「短长按唤醒助手、继续长按进关机」手感，且不依赖 Aicy：

| 操作 | 触发时机 | 效果 |
| --- | --- | --- |
| 短按电源键（< 0.5s 松手） | 抬起时 | 正常息屏（走 Flyme 原生短按逻辑） |
| 长按约 0.5s 后松手 | 约 0.5s 触发 | 弹出所选助理（Eta 悬浮问答界面 / Gemini）；松手不会触发息屏，也不会弹出关机菜单 |
| 持续长按约 2.8s 不松手 | 0.5s 之后再按住约 2.3s | 自动关闭 Eta 会话与浮窗，并弹出 Flyme 原生关机菜单（关闭电源 / 重新启动） |

**实现原理（供维护者参考）**：
- Flyme 在 `PhoneWindowManager.powerLongPress` 中因自定义 `getResolvedLongPressOnPowerBehavior()` 逻辑（以及用户关闭 Aicy 唤醒后 `voicePowerLongPressEnabled()` 返回 false），长按可能直接弹关机菜单（behavior=1）或调 `PhoneWindowManagerInjectImpl.startVoiceActivity` 向 Aicy 发定向广播（behavior=4），均绕过标准 Android 助理接口。
- 本适配在 `hook/flyme/FlymePowerHooks.kt` 中：
  - 以 `PRIORITY_HIGHEST` 拦截 `PhoneWindowManager.powerLongPress(long)`，命中托管目标时调 `AssistantManager.showAssistantSession`（自动附带 `SHOW_WITH_ASSIST` + 屏幕截图/视图树上下文），并置 `mPowerKeyHandled = true`，同时挂起一个 `2300ms` 的关机菜单延时任务。
  - 拦截 `interceptPowerKeyUp(KeyEvent, boolean)`：手指抬起时取消关机菜单延时任务，保留已弹出的 Eta 面板。
  - 延时任务到期时：通过 `IVoiceInteractionManagerService.hideCurrentSession` + 停止/广播隐藏 `EtaAssistantOverlayService` 清理面板，再调用原生 `showGlobalActions()` 弹出关机菜单。
  - 同时兜底拦截 `PhoneWindowManagerInjectImpl.startVoiceActivity(Context, "power_long_press")`（带去重窗口 `1s`），覆盖 `behavior=4` 路径并防止重复弹出。

### 4.2 长按小横条 / 导航栏识屏问答

- Flyme 10.5 中，长按底部手势小横条、Home 键长按、mBack 重压等识屏入口，在 SystemUI 中统一汇聚到静态方法：
  `com.flyme.systemui.navigationbar.actions.NavBarActionsConfig.helpStartAI(Context context, String fromWhere)`
- 本适配（`hook/flyme/FlymeScreenSearchHooks.kt`）拦截该方法：当「长按导航栏识屏问答」开关开启且电源键助理目标非「系统默认」时，改为调用 `AssistantManager.showAssistantSession` 唤起所选助理进行屏幕问答；失败时兜底通过 `ACTION_ASSIST` 启动助理界面，仍失败才回落原 Aicy 识屏。
- **为什么不做原版 Google 一圈即搜（Circle to Search）**：
  Flyme 的 `services.jar` 裁剪了 `com.android.server.contextualsearch.ContextualSearchManagerService`（不存在 `contextual_search` 系统服务），且依赖 Google App 的识屏生态与 Flyme 不符。因此改为直接利用 Eta 自带的截图 + AssistStructure 屏幕上下文问答。`ContextualSearchHooks` 也在检测不到该服务类时主动跳过补启动兜底。

### 4.3 已在 Flyme 验证兼容的通用 LSPosed 能力

以下系统级能力不依赖 ColorOS/HyperOS 专属类，在 Flyme 10.5 上已正常加载运行：
- **默认助理守护（AssistantManager）**：开机完成、用户切换/解锁时检查并恢复托管的默认助理设置；拦截 Aicy 覆写。
- **无障碍后台防杀（AccessibilityServiceEnforcer）**：基于 `SystemServer.startOtherServices` 挂钩，Flyme 签名一致，可保持 Eta 无障碍服务在后台/重启后不被系统回收关闭。
- **后台受信任虚拟屏增强（VirtualDisplaySystemHooks）**：Flyme 的 `DisplayManagerService$BinderService` 与 `ActivityTaskManagerService` 签名兼容，支持 GUI Agent 在后台虚拟屏中跨应用静默运行。

### 4.4 接管 Aicy 大脑（Aicy 外壳 + Eta 执行）

在设置页「系统助手接管」卡片中打开「**接管 Aicy 大脑（Aicy 界面 + Eta 干活）**」开关后（仅 Flyme 设备显示，默认关闭）：

- **语音收音、对话气泡、语音播报（TTS）全部使用 Aicy 内置能力**，不调用外部 ASR/TTS 接口；
- **本地白名单分流**：系统开关（手电筒、WiFi、蓝牙等 `CMD`）、闹钟/日程（`CALENDAR`/`SCHEDULE`）、定时器（`TIMER`）、电话/联系人/短信、打开 App、快捷指令（`OPEN_ACTION`）等单一明确指令仍由 **Aicy 原生 Handler 毫秒级本地执行**；
- **其余请求全部交给 Eta Agent Runtime**：问答、闲聊、联网搜索、跨 App 复杂任务由 Eta 在后台虚拟屏静默执行，执行进度（「正在打开应用…」等）和最终回答以流式文字显示在 Aicy 原生气泡中，并由 Aicy 内置 TTS 朗读；
- **绝不落入网页搜索**：Aicy 原生会降级到网页搜索的意图（`source=search` / `search_va`）以及多步复合长句（含「然后」「接着」「顺便」等连接词或超过 45 字）一律改道交给 Eta；
- **免魅族账号**：跳过 Aicy 的 OAuth 账号鉴权、大模型灰度资格检查与隐私授权弹窗；
- **停止与清空同步**：点击 Aicy 的停止生成会同步取消 Eta 正在执行的任务；新建/清空对话会同步清空 Eta 侧多轮上下文；
- **任务记录归档**：Aicy 发起的每一轮 Eta 任务都会以 `aicy_bridge` 来源归档到 Eta 的「会话历史」（标题取用户原话），可回 Eta 查看完整思考与工具轨迹；
- **Eta 悬浮进度卡保持显示**：Aicy 气泡与 Eta 悬浮进度卡同时可见，方便随时回到 Eta 查看详情。

**实现要点（供维护者参考）**：
- 在 `com.meizu.voiceassistant` 进程中安装 `hook/aicy/AicyBrainHooks.kt`：
  - 拦截 `com.meizu.ai.voiceplatform.bizframework.c.d`（新话题分发）与 `f`（多轮追问）：白名单 Biz 原样放行，其余构造 `SearchModel` 并改道交给 Eta；
  - 拦截 `SearchHandler.a1()`（OAuth 成功回调）直接调用其私有 `c1()`，跳过 `llm_grant` 隐私弹窗；拦截 `BigModelManager.B()` 在接管开启时恒返回 `true`，避免 `SearchHandler.M` 降级进网页搜索；
  - 拦截 `BigModelManager.E(String, boolean, a)`：不执行魅族大模型请求，改为通过 `ContentProvider`（`content://<applicationId>.aicy.bridge`，仅放行 `SYSTEM_UID`/自身 UID）调用 Eta 主进程的 `AicyAgentBridgeProvider`，后者在 Eta 进程内用 `AgentRuntimeClient` 运行 Agent Loop，Aicy 侧轮询拉取增量文本并回调原生 `listener.d()` / `onFinish()` / `c()`，复用 Aicy 原生打字机气泡与分句 TTS；
  - 拦截 `BigModelManager.j()`（停止）取消 Eta 运行中的 run，拦截 `l()` / `H(int)` 清空 Eta 侧对话历史；
  - 所有 Hook 均做版本兼容保护：找不到目标方法时自动跳过并回落 Aicy 原生大脑，不闪退。

### 4.5 不适用的 ColorOS 专属能力（在 Flyme 上保持关闭/不可用）

- **小布记忆与 DMP（系统数据聚合服务）**：`AgentToolCapabilities.isColorOsDevice()` 只对 `oppo` / `oneplus` / `realme` 返回 true，在魅族设备上自动隐藏小布记忆与 DMP 聚合账单/行程等工具，不会误调用。
- **系统原生闹钟/便签私有 Provider（ColorOS 地址）**：ColorOS 专属 Provider（如 `com.oplus.alarmclock.ai`）在 Flyme 上不可用；日历、闹钟等标准 Android Intent/日历权限接口不受影响。

---

## 5. 本机 Magpie 自签 HTTPS 语音识别修复说明

### 5.1 问题现象与根因

在手机 Eta 的 Alpine 环境里运行本机 Magpie 网关（`magpie-gateway-serve`）并开启 HTTPS（`settings.json` 中 `"https": true`）时：
- 服务地址填 `https://127.0.0.1:3425/v1`、模型为 `workbuddy/workbuddy-transcribe`，点击「测试识别」提示「**无法连接语音服务，请检查网络**」或「语音凭据无法解密」。
- 根因有两层：
  1. **TLS 证书链不兼容（主因）**：本机 Magpie 自签 CA（`mtls/local-ca.pem`）带有 Android 底层 TLS 库（BoringSSL）不支持的 `NameConstraints` 扩展类型，系统默认 SSL 握手直接抛出 `SSLException: unsupported name constraint type`（curl 同样报此错）。Eta 原版语音客户端 `SpeechHttp` 使用标准系统信任库，因此把该异常统一归类为「网络连接失败」。
  2. **凭据加密随卸载丢失**：卸载重装会清空 AndroidKeystore 中 `eta_speech_credentials_v1` 密钥，老密文无法解密会报「语音凭据无法解密」，需在语音识别页**重新填写 API Key 并点保存**。

### 5.2 修复方案（本 Fork 已内置）

代码位于 `app/src/main/kotlin/io/github/mangi/eta/agent/voice/audio/MagpieLocalTrust.kt` 与 `SpeechHttp.kt`：

- `SpeechHttp` 为语音请求客户端配置了自定义 `SSLSocketFactory` 和 `HostnameVerifier`：
  1. 首先走 Android 系统默认 CA 信任链与标准主机名校验；
  2. **仅当请求目标为回环地址（`127.0.0.1` / `localhost` / `::1`）且系统校验失败时**，回退到手动校验：读取本机 Magpie 本地 CA 证书，验证服务器证书确实由该 CA 签名（直接公钥验签）、证书在有效期内、证书 SAN（SubjectAlternativeName）包含目标主机名（`127.0.0.1` / `::1` / `localhost`）。
- **安全性保证**：任何非回环的公网/局域网域名一律严格执行系统默认 HTTPS CA 与 HostnameVerifier 校验，不放宽任何外部安全边界；也不会直接信任明文 HTTP 语音接口（原版 `speechBaseUrl` 强制 HTTPS 的规则保持不变）。

### 5.3 使用配置

在 Eta「设置 → 语音识别」中选择 `OpenAI 兼容`（OpenAI 兼容接口）：

- **服务地址**：`https://127.0.0.1:3425/v1`（末尾不要加 `/audio/transcriptions`，代码会自动拼接）
- **API Key**：本机 Magpie 默认 Key `magpie`（如果你改过本机 Magpie 访问密钥，则填修改后的 Key）
- **识别模型**：`workbuddy/workbuddy-transcribe`（或其他本机 Magpie 支持的转写模型）
- 点「保存」后再点「测试识别」。

> 注意：本机 Magpie 网关进程在**手机重启后不会自动随系统后台启动**。如果重启手机后发现语音连不上，请先打开 Eta「Linux 工具环境 / Magpie」页面把本机 Magpie 网关拉起（或在 Alpine 终端运行 `magpie-gateway-serve`）。

---

## 6. 常见问题排查（FAQ）

### Q1：长按电源键只闪一下光效，不弹 Eta 界面
按顺序检查：
1. 悬浮窗权限是否被重置为 `ignore`（运行 `adb shell appops get io.github.mangi.eta SYSTEM_ALERT_WINDOW`，应为 `allow`）。
2. LSPosed 中 Eta 模块是否开启且勾选了 `system` 和 `com.android.systemui`（重勾选后需要重启手机）。
3. Eta「设置」里「长按电源按钮」是否选为了 `Eta` 或 `Gemini`（若是「系统默认」则 Hook 主动放行）。
4. 是否刚从官方版覆盖/替换安装过而没有重启手机？替换安装后建议重启一次以确保 LSPosed 加载的是新包路径中的 dex。
5. 查看 LSPosed 日志中 `FlymePower` 分组的输出（在最新 `modules_*.log` 中检索 `[FlymePower]`）。

### Q2：继续长按没有弹出关机菜单
- 请确认**手指一直没有松开**，从按下起算持续按住约 **2.8 秒**（0.5s 弹 Eta + 再按 2.3s）。按到 1~2 秒就松手会保留 Eta 面板，不会弹关机菜单（这是设计预期，防止误关机）。

### Q3：长按小横条没有反应或弹出的还是 Aicy 识屏
- 确认电源键助理目标不是「系统默认」（OEM 模式下识屏接管也会放行给原逻辑）。
- 确认「长按导航栏识屏问答」开关已打开。
- 确认导航栏模式：Flyme 在全屏手势（小白条）与 mBack/经典导航栏下都会走 `NavBarActionsConfig.helpStartAI`；若你在系统设置中自定义了导航栏手势动作，需要将该动作设回 AI 识屏。

### Q4：以后怎么接收上游新版本？
- 本仓库的 GitHub Action（`Sync Upstream & Build Flyme APK`）每 6 小时自动检查上游 `Mangi-11/Eta` 的新提交，自动合并并打包签名 APK 到 `flyme-latest` Release。
- 你在手机上直接下载固定链接 `https://github.com/danwangshi/Eta/releases/download/flyme-latest/Eta-flyme-latest.apk` 覆盖安装即可（同签名不丢数据）。若上游改动到了我们 Flyme Hook 冲突的文件导致合并冲突，工作流会把冲突分支推为 `sync-conflict-*` 并停止发布，需要手动解冲突后推送，不会把不可编译的代码推上 `main`。
