# Flyme Fork 自动同步与 APK 构建说明

本 Fork（`origin`：`danwangshi/Eta`）的 `main` 分支在 `upstream`（`Mangi-11/Eta`）基础上维护 **魅族 Flyme 10.5 / Android 14 适配代码**。
`.github/workflows/sync-upstream-flyme.yml` 负责自动合并上游更新、运行单元测试、签名并发布可直接安装的 APK。

---

## 1. Fork 机制与触发方式

### 为什么合并成功后直接在同一个 workflow 里构建？

- 上游 `android-release.yml` 由 push / `v*` tag / `workflow_dispatch` 触发，且 **必须配置完整的 4 个 `ETA_RELEASE_*` Secrets** 才会签名成功。
- GitHub 安全限制：**由 `GITHUB_TOKEN` 推送的分支提交默认不会再触发其他 workflow 的 `push` 事件**。
- 因此本 workflow 在 `sync` job 合并并 push 到 `origin main` 后，通过 job 输出 `built_sha`（合并后的最新 commit SHA）交给同一 workflow 内的 `build-flyme` job（`needs: sync`）直接构建，绕过 `GITHUB_TOKEN` 不触发下游 workflow 的限制。

### 触发条件

| 触发方式 | 行为 |
| --- | --- |
| 定时任务 `cron: '17 */6 * * *'` | 每 6 小时（UTC 0/6/12/18 点第 17 分）检查一次上游 `main`。上游有新提交则合并并构建；无新提交则跳过构建 |
| 手动 `workflow_dispatch` | 可在 Actions 页面点击 **Run workflow**，勾选 `force` 后即使上游无新提交也强制构建一次（默认 `false`） |
| `push` 到 `main` | 只要 push 提交信息未包含 `[skip ci]`，就会触发一次同步检查 + 构建 |

防循环与并发保护：

- 同步 job 生成的合并提交信息为 `chore(sync): merge upstream/main into flyme fork [skip ci]`，包含 `[skip ci]`，不会再次触发本 workflow 的 `push` 构建。
- 整个 workflow 配置了 `concurrency: group: flyme-sync`（不取消正在跑的任务，排队串行执行），避免两个任务同时 push `main` 或同时覆盖 Release。

---

## 2. 合并冲突处理（保护 `main`）

同步使用普通三方合并（`git merge FETCH_HEAD -m "chore(sync): merge upstream/main into flyme fork [skip ci]"`），**绝不使用 `git merge -X theirs` 自动覆盖冲突**，以免直接丢失 Flyme 适配代码。

若发生冲突：

1. `origin/main` **保持不变**，不强行 push 坏代码。
2. workflow 将含冲突标记的现场保存为独立远端分支 `sync-conflict-<UTC时间戳>`（若推送失败会在日志中提示）。
3. Job 以失败退出（`exit 1`），在 Step Summary 列出冲突文件与处理指引，本次不执行构建。

手动解冲突步骤（本地执行）：

```bash
git fetch origin
git checkout main && git pull origin main
git merge origin/sync-conflict-YYYYMMDD-HHMMSS
# 编辑冲突文件（重点检查 app/src/main/kotlin/io/github/mangi/eta/hook/flyme/ 等适配代码），解决后：
git add <已解决的文件>
git commit
git push origin main
```

推送后（提交信息不带 `[skip ci]`）会自动触发一次构建。

---

## 3. 构建与签名方案

### 执行流程（`build-flyme`）

1. 按 `sync` 输出的 `built_sha` 检出代码，调用上游 `./.github/actions/setup-build` 配置 JDK 25、Gradle、Android SDK 37.2。
2. 运行 `./gradlew --no-configuration-cache :app:testReleaseUnitTest`（包含 `FlymePowerPolicyTest` 等 Flyme 测试），失败则上传测试报告并终止。
3. 运行 `./gradlew --no-configuration-cache :app:assembleRelease`。
   - 未配置签名环境变量时，`app/build.gradle.kts` 生成的 release 包是**未签名的**，无法安装，因此下一步统一用 Android SDK `build-tools` 中的 `zipalign` + `apksigner` 签名并 `verify` 校验。
4. 上传 APK 到 GitHub Actions **Artifacts**（保留 30 天）。
5. 更新固定 tag **`flyme-latest`** 的 Rolling Release（`flyme-latest` 不匹配上游 `android-release.yml` 的 `v*` 标签，不会触发上游发版流），附带：
   - `Eta-flyme-v<versionName>-<shortSha>.apk`（带版本与短提交号，便于区分）
   - `Eta-flyme-latest.apk`（固定文件名，手机端可用固定链接下载最新版）
   - 本次构建 commit SHA、版本号、已合并的上游 commit 链接

手机端固定下载地址（将 `danwangshi/Eta` 替换为你的仓库路径）：

```
https://github.com/danwangshi/Eta/releases/tag/flyme-latest
https://github.com/danwangshi/Eta/releases/download/flyme-latest/Eta-flyme-latest.apk
```

### 签名优先级（三级回退，兼容未配置 Secrets 的情况）

| 优先级 | 条件 | 签名来源 | 特点 |
| --- | --- | --- | --- |
| 1 | 配置了 `ETA_RELEASE_KEYSTORE_BASE64` | 上游 4 个 `ETA_RELEASE_*` Secrets 解码出的 keystore（通过 `apksigner` 签名） | **最推荐**：长期固定，跨工作流一致 |
| 2 | 未配置上面，但配置了 `FLYME_KEYSTORE_BASE64` | 自定的 4 个 `FLYME_KEYSTORE_*` Secrets 解码出的 keystore | 适合 Fork 使用独立证书、不占用上游证书名的情况 |
| 3 | 两组 keystore Secrets 都没配 | 首次运行时自动 `keytool -genkeypair` 生成自签名证书，并用 `actions/cache@v4`（key 为 `flyme-keystore-signing-v1`）缓存 `~/.flyme-keystore` 复用 | **零配置即可用**；只要缓存还在，后续升级签名一致可覆盖安装 |

> ⚠️ **重要提醒（缓存证书的可靠性边界）**：
> - GitHub Actions Cache 不是永久存储（分支合并后缓存范围、7 天未访问清理、容量驱逐策略等都可能导致缓存丢失或被清理）。
> - 一旦缓存丢失，回退方案会重新生成新证书，导致手机上 **签名不一致无法覆盖安装**（需先备份数据、卸载重装）。
> - 如果你打算长期使用此 Flyme 版本，**务必在第 3 级回退首次构建后**，下载并妥善备份 keystore（或直接自己生成一个 keystore），然后按下面方式配置到 Secrets 中。

`ETA_RELEASE_*` Secrets 配置方法（共 4 个，缺一不可）：

```bash
# Linux / macOS / Git Bash：生成 base64（去掉换行）
base64 -w 0 your-keystore.jks

# Windows PowerShell：
[Convert]::ToBase64String([IO.File]::ReadAllBytes("your-keystore.jks"))
```

| Secret 名称 | 说明 |
| --- | --- |
| `ETA_RELEASE_KEYSTORE_BASE64` | keystore 文件的 Base64 字符串 |
| `ETA_RELEASE_STORE_PASSWORD` | keystore 密码 |
| `ETA_RELEASE_KEY_ALIAS` | key 别名 |
| `ETA_RELEASE_KEY_PASSWORD` | key 密码 |

如使用 `FLYME_KEYSTORE_*` 方案，对应替换为：`FLYME_KEYSTORE_BASE64`、`FLYME_KEYSTORE_STORE_PASSWORD`、`FLYME_KEYSTORE_KEY_ALIAS`、`FLYME_KEYSTORE_KEY_PASSWORD`。

---

## 4. 首次在 GitHub 上需要做的配置

Fork 仓库默认很多 Actions 是关闭的，第一次使用前请按顺序检查：

1. **开启 Actions**
   - 打开仓库页面 `Settings` → `Actions` → `General`。
   - 在 `Actions permissions` 选择 **Allow all actions and reusable workflows**（或至少允许 GitHub 官方 Actions、本地 `./.github/actions` 以及 `gradle/actions`、`android-actions`）。
   - 如果是新 Fork，在 `Actions` 标签页顶部点击 **"I understand my workflows, go ahead and enable them"** 启用 workflow。
2. **授予写权限（推送 `main` 和发布 Release）**
   - 路径：`Settings` → `Actions` → `General` → `Workflow permissions`。
   - 选择 **Read and write permissions**。
   - 本 workflow 自身也已显式声明 `permissions: contents: write`（`sync` 和 `build-flyme` job 级别均声明），两层保险；若仓库全局设为只读且未放开组织限制，job 级声明才会生效。
3. **（可选但强烈建议）配置签名 Secrets**
   - 路径：`Settings` → `Secrets and variables` → `Actions` → `New repository secret`。
   - 添加第 3 节列出的 4 个 `ETA_RELEASE_*` Secrets。未配置时前几次构建也能正常出包（使用回退签名证书），记得留意 Actions 中的 `::warning::` 日志。
4. **（建议）关闭上游 `Eta Build` 在 `main` push 时的失败噪音（可选）**
   - 由于无法修改上游 `android-release.yml`，当你向 `main` push 代码（且未配置 `ETA_RELEASE_*` Secrets）时，上游 `Eta Build` workflow 会因“缺少 Release 签名 Secrets”而报错失败。
   - 这是预期行为，**不影响**本 Flyme 构建产物。如果不希望它运行，可在 `Actions` 页面左侧选择 **Eta Build**，点击右上角 `...` → **Disable workflow**（只会禁用 `main` push 触发；禁用后标签发版也不会触发，按个人需求选择）。不要删除上游文件，避免后续 merge 产生额外冲突。

---

## 5. 手动触发方式

网页操作：

1. 打开仓库 `Actions` → 左侧选择 **Sync Upstream & Build Flyme APK**。
2. 点击右侧 **Run workflow**，分支选 `main`。
3. 勾选 `force`（强制构建，即使上游无新提交），点击 **Run workflow**。

命令行（`gh` CLI）操作：

```bash
# 普通同步检查（上游无新提交则不构建）
gh workflow run sync-upstream-flyme.yml --ref main -f force=false

# 强制构建一次
gh workflow run sync-upstream-flyme.yml --ref main -f force=true
```
