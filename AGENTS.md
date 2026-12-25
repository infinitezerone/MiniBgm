# MiniBgm AI Agent & Developer Guidelines

MiniBgm：Bangumi（bgm.tv）追番排期与收藏管理客户端。模块化 Clean Architecture，仿 Google *Now in Android*。本文只写"删了会改变行为"的内容；细节一律以代码、测试与钩子为准。

## 版本控制

仓库与 jj colocate，历史操作用 `jj commit` / `jj git push`；提交摘要遵循 Conventional Commits。git 只读——写子命令被 `tools/githooks` 硬拒，新 clone 跑其 `setup.sh` 接线，`tools/jgate` 自愈补配；jj 不跑 git 钩子。

- 一个提交一个目的；同一文件别混两个目的——事后 `jj split` 拆不出可编译的中间态。
- 同一时刻只允许一条 Gradle 命令在跑（长构建后台 + 足够超时防 daemon 互踩）。
- OAuth 令牌交换/刷新代理在独立的私有 Cloudflare Workers 项目，本仓库搜不到；业务 API 直连 api.bgm.tv。

## 构建与验证

提交前唯一入口：`.\tools\jgate.ps1`（Linux/CI `bash tools/jgate`）；提交用 `tools/jcommit.ps1 -m "feat: ..."`（强制先验后提）。门禁细节、白名单跳过、`--fast` 与诊断产物由 `.\tools\jgate.ps1 --help` 自述（用法规格，改行为必同 commit 改 help）。

- `--fast` 只是本机减负：本机绿 != CI 绿，提交前必须复跑一次不带 `--fast` 的。
- 单元测试配置唯一真源 `configureAndroidUnitTests()`，禁止手抄 `tasks.withType<Test>`；依赖图变更后 `./gradlew graphUpdate`，Lint 基线用 `updateLintBaseline`，质量门 `./gradlew :core:testing:crapCheck`（CRAP ≤ 30）。
- Rust 原生库：ABI 集合唯一真源 `native/abis.txt`（构建脚本与 release workflow 全与它对齐）；Gradle 绝不跨界调度 Cargo/NDK，只经 `registerPrebuiltJniLibs` 挂载 `libminibgm_ech.so` 并在缺库时硬失败。

编码中间态用 `.\tools\quick-check.ps1` 秒级自查。

## 硬红线

机械执行：源语义由 `:core:testing` 的 ArchitectureRulesTest，依赖图由 build-logic 的 ModuleBoundaryConventionPlugin（配置期断言）。**本文件自身也受机械预算约束**（总字数与单行长度，见 `agents_doc_must_stay_an_index_under_context_budget`）：新行为约束的落点永远是测试，这里只留一句索引，要加文字必须先删等量文字（确需扩写须显式上调常量并说明理由）。

1. feature 互不依赖；UI 只经 `:core:data` 仓库；`:core:model` 纯 Kotlin。
   - feature 无原始 IO、无颜色字面量；不外露可变状态（MutableStateFlow 一律禁止；对外只暴露只读 StateFlow，或 Compose State 持有者的只读类型；多字段原子更新用 `Snapshot.withMutableSnapshot`，不用 `update { it.copy(…) }`）。
   - Flow 算子（`map` / `onEach` / `filter` / `transform` 等）lambda 内严禁 `launch` 副作用协程（会堆积无界协程）；持续刷新改用单条收集协程串行执行（StateFlow 自带 conflate 背压）。
   - 路由密封于 `BgmRoute` 并声明堆叠层。
   - 修饰符严禁 `Modifier.composed`，微交互基于 `Modifier.Node` 且 Element 必须为 data class（`custom_modifiers_must_never_use_legacy_modifier_composed`、`modifier_node_elements_must_be_data_classes_or_implement_value_equality`）。
2. 瞬态交互收敛：
   - UI 浮层统一由 `BgmOverlayHost` + `overlayHostState.await(...)` 挂起承接，严禁散落 `var showDialog`；通用登录提示收口 `BgmLoginPromptDialog`。
   - 一次性事件严禁裸 `collect`，须 `ObserveAsEvents`（STARTED）；禁 VM 内联文案，须语义事件或 `@StringRes` 下发、UI 解析（服务端消息透传）。
   - Composable 内禁止 `LocalContext.current.getString(...)`：静态文案用 `stringResource`，非 Composable 上下文经 `resources.getString`。
   - 分集选择经 `SubjectEpisodeOverlay` 进入选集抽屉；多按钮横排显式 `contentPadding`；跳外部界面经 `runAfterDismiss` / `onDismissAndRun`。
3. 一切写操作止于 PENDING_CONFIRMATION 提案卡，用户确认才落库。
4. 凭据只存在于 `AuthTokensDataSource`；不绕过/削弱 `BgmPkce`；不剥离或覆盖 `User-Agent`；关键写操作包 `withContext(NonCancellable)`。
5. DI 真实性与契约闭环：底层平台模块与 feature ViewModel 保持定义闭环；经 AppModuleTest 断言全量可解析，禁构造器新增依赖后漏注册引发运行时 NoDefinitionFoundException。手工 `viewModel { XxxViewModel(...) }` 块必须把目标类**全部带 `= null` 默认值的可选依赖**显式传上，避免漏传在真机上静默退化（红线 `manual_view_model_blocks_must_inject_every_optional_dependency` 把关）。

## 领域规则

每条规则的完整复盘都在同名红线测试的 KDoc 里（`ArchitectureRulesTest`）；这里只留可执行的约束。动手前按 `.agents/skills/minibgm-playbooks/` 路由表只打开命中任务的 1-2 个 `references/` 剧本，禁止通读。

- 装饰性功能 fail-open：光晕/动效/横幅内部异常一律 `runCatching` 降级为「没有装饰」，绝不崩宿主页面；读硬件位图像素前先 `copy` 成软件位图。
- 排期真值只来自 AniList 已验证播出事件；禁止算术预测与合成剧集；bangumi-data 只做元数据与平台映射（`schedule_repository_uses_anilist_as_the_only_roster_source`）；7 天回看窗内刚播完的条目不得隐藏或清除；快照同步失败必须 Error 且不得写节流时间戳。
- 复用 `BgmHttpClient.jsonConfig`，不手写 `Json {}`（`json_instances_have_a_single_home_per_scope`）。
- Ktor 401 自动刷新、彻底失败自动登出——调用方永远看不到 401。
- 评论区共用排序偏好（`SettingsRepository.setCommentSortOrder` + `CommentSortOrder.fromKey`；`comment_sort_order_must_be_a_shared_persisted_preference`）。
- 图床与富文本：未知图床 Fail-Open 直连（后台异步探 ECH），BBCode 图片块必须有加载占位；带链接图片与畸形嵌套必须归一化并提取纯净直链（`image_loader_routing_must_fail_open_for_unknown_third_party_hosts`）。
- 详情页二级 Tab 用 HorizontalPager（每页独立滚动；头部 nestedScroll 收合）；禁共享 LazyColumn 换 items 假吸顶——瞬时矮内容会被滚动钳制弹回（`subject_detail_tabs_must_use_pager`）。
- 网络：明文/回环走 CIO（禁 ECH 引擎全量缓冲）；`EchHttpClientEngine` 只在真实请求超时时记失败。
- WebView：`onConsoleMessage` 必须透传 Logcat；改写 HTML 资源时必须同步改写 CSP 响应头。
- 资产下载：面向请求作用域冷流，禁止单例全局状态；同一 `destinationPath` 落盘受路径级 `Mutex` 保护。
- 应用内更新：必须消费真实进度与取消入口，未知总量不得显示成 0%，进度与终态提示合并为单一 effect（`update_flow_must_surface_real_progress_and_cancel`）。
- 开发面板：每个开关必须有真实生产消费方（`developer_panel_settings_must_have_a_real_consumer`）。
- 数据库：不写 Migration、`exportSchema = false`、`fallbackToDestructiveMigration` 重建；任何实体/DAO 变更必须同步加版本号。
- 播放、找源与种子下载已移除，不得回潮（`playback_scraping_and_torrent_stack_must_stay_removed`）。

## 规范先例与协同流

新模式的唯一入口，不适配就停下提决策，勿发明新模式：只读特性 → `:feature:schedule`；带参详情 → `:feature:subject`；写操作 → `CollectionRepository`；认证 → `AuthRepository` + `BgmPkce`；新红线 → 先写 ArchitectureRulesTest。剧本详见其 `SKILL.md`。

AI 协同流水线（机械执行，严禁甩锅排错）：

1. **前置反诘（Spec 对齐与发射架）**：编码前反查硬红线与先例，输出 Mini-Spec 与改动栈；多 Agent 接力或跨切面任务暂存根目录 `.task.md`（发射架，结构模板与验收契约见 `.agents/templates/task-launchpad.md`；受 .gitignore 保护不入库，完工过门禁即删），用户确认后开工。
2. **原子切片（Task Stacks）**：自底向上分层实现（model/data → ViewModel → UI），单次提交单一目的；中间态用 `.\tools\quick-check.ps1` 自查红线。
3. **经验固化（Flywheel 飞轮，跑 `jgate` 前前置必检）**：凡完成缺陷修复、审查整改或架构重构，跑 `jgate` 终验前必须主动执行《MiniBgm 飞轮协议》（固化入 `ArchitectureRulesTest`、`AGENTS.md` 与 `.agents/skills/minibgm-playbooks`，不留纯文本日记，详见 `.agents/skills/minibgm-flywheel/SKILL.md`），严禁等用户提醒才补跑飞轮。
4. **自愈验证（Autonomous Loop）**：连同飞轮新增的红线单测一起自主运行 `.\tools\jgate.ps1`（或 `bash tools/jgate`），若未通过必须自行抓取日志修复直至全绿，严禁让用户试跑。

## 发布

tag 是版本唯一真源：推 `vX.Y.Z` 经 `-Pminibgm.versionName/-Pminibgm.versionCode` 注入构建；发布门禁在 release.yml（缺签名密钥直接失败）。勿为发版手改 build-logic 的默认版本——那是 v0.2.8 事故的根源。

ABI 分包：debug/日常构建**只产 1 个 APK**（`app/build.gradle.kts` 的 `enableAbiSplits` 默认 `false`——开着它每次 `assembleDebug` 都白写 363MB 重复产物）。发版必须产出分 ABI + universal 产物，由 release.yml 传 `-Pminibgm.abiSplits=true` 开启，并有产物断言步骤判死；**勿把仓库默认值改回 `true`**。
