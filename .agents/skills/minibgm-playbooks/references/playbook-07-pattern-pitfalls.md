## 剧本 7：模式级避坑暗礁（来自真机实战复盘）
1. **LaunchedEffect 组合重建重放陷阱**：
   * 需要“单次执行”语义的副作用（如回顶、单次曝光、代数重置），必须使用 `rememberSaveable` 记录已应用标记，严禁寄希望于 key 相同而不重放。
2. **Room 分步写与数据流闪跳**：
   * Room 数据库“一次写入 = DAO 流一次外推”。UI 若需要展示多源对齐的“最终态”，必须在 Repository 建立闸门（如 `scheduleHoldGate`）扣住对外流，管线聚合完成后再一并发射，防止 UI 闪变多次。
3. **平台容错窗口必须同尺度同源**：
   * 系统非精确闹钟投递窗口可达 1 小时，业务容错如果按分钟设计等于被直接架空；检索 SQL 的时间范围必须与业务容错范围同源（共用相同算法计算 lookback），防止条目在被容错判定前就被 SQL 提前过滤。
4. **长周期链式预约窗口**：
   * 周播番剧开播周期为 7 天，闹钟的 Next-Up 候选检索窗必须大于 14 天（防止单集开播后因下周超出检索窗口而被误清空闹钟导致链条断裂）。
5. **依赖约束先看契约源码，不看搜索摘要**：
   * 接口有没有端点、是否强制验证码、是否支持原生发帖（如 P-005 Turnstile 阻塞），必须查验 OpenAPI 或实测返回，不盲信模型搜索猜测。
6. **AGP 的 `splits` 是全局 DSL，没有"按变体开关"的公开 API（9.3.2 的 `Splits` 只在 `com.android.build.api.dsl`）**：
   * 所以"debug 单包 / release 分包"只能靠**项目属性 + 工作流保证**：`app/build.gradle.kts` 里 `val enableAbiSplits = (project.findProperty("minibgm.abiSplits") as? String)?.toBoolean() ?: false`，发版时由 `release.yml` 传 `-Pminibgm.abiSplits=true`。改这类"默认关、发版开"的开关时，**必须在发版链路补产物断言**（缺包直接 exit 1），否则一改就静默退化成 fat APK，下游的分 ABI 资产与 universal 别名全部变形。
7. **Flow 算子内 launch 副作用＝无界协程堆积**：
   * `map` / `onEach` / `filter` / `transform` 这类算子的 lambda 是「每次发射都要跑一遍」的位置，在里面 `launch` 等于每次发射都新起一个无人等待的协程。
   * 正确形态：需要「随流持续刷新」时用**单条收集协程串行执行**——StateFlow 自带 conflate，天然背压，扫描期间的发射被丢弃，始终只有一个任务在跑。
   * 红线：`ArchitectureRulesTest#flow_operators_never_launch_side_effect_coroutines` 对 `core/`、`feature/`、`app/`、`sync/` 全量源码静态闭锁（词法脱敏后按 `算子 {` … `launch {` 跨行匹配）。
8. **同一组件在多页各持一份偏好＝改一处不动另一处**：
   * 评论区组件同时挂在分集详情页与讨论帖详情页，但每边各持一份会话状态时，「改成最新」只影响当前那一页，切到另一页仍是热门/正序，重启又双双回默认。
   * 正确形态：跨页共用的稳定立场必须**只写一条设备侧偏好**（`SettingsRepository.setCommentSortOrder`），各页各自用 `map { CommentSortOrder.fromKey(it.commentSortOrder) }` 投影回读；解析统一走 `fromKey`（枚举名不参与持久化，`sortKey` 才是持久化键）。
   * `fromKey(sortKey, fallback)` 的 `fallback` 只在**用户从未表态（空串）**时生效，表达的是各页自己的阅读默认：视频吐槽默认「热门」、讨论帖回帖默认楼层正序（论坛按楼层读）。一旦在任何一处选过，各页共享同一个选择。
   * 红线：`ArchitectureRulesTest#comment_sort_order_must_be_a_shared_persisted_preference`（各页都必须调 `setCommentSortOrder`、都不得再留 `MutableStateFlow(CommentSortOrder...)`、都必须经 `fromKey` 解析）。
9. **LocalContext 资源获取与 LocalContextGetResourceValueCall 拦截**：
   * 在 Composable 视图渲染内部直接调用 `LocalContext.current.getString(...)` 会被 Compose 官方 Lint 规则 `LocalContextGetResourceValueCall` 拦截（因其不感知 `Configuration` 动态切换，在深色模式、屏幕旋转或语言切换时会返回陈旧资源）。
   * 正确形态：Composable 内部静态文案一律使用 `stringResource(...)`；状态模型（如诊断状态、错误卡片等）必须以 `@StringRes` 资源 ID 传递并在 UI 渲染层统一响应式解析；非 Composable 协程回调或一次性事件收集如需通过 Context 解析，必须经 `LocalContext.current.resources.getString(...)`。
   * 存量基线收敛：当依赖升级暴露大批量存量静态检查基线漂移时，经校验无误后通过 `./gradlew updateLintBaseline` 收敛更新各模块 `lint-baseline.xml`。
10. **CRAP 复杂度死锁（CC > 30 无论覆盖率多高必死）**：
    * CRAP 公式为 $CRAP(m) = CC^2 \times (1 - Cov)^3 + CC$。当圈复杂度 $CC > 30$ 时，即便测试覆盖率达到 99%，计算结果也必然大于 30.0 阈值而触发 CI 硬失败。
    * 正确形态：当复杂业务逻辑庞大时，切忌在一个方法体内堆叠 `when`/`for`/`if` 分支；必须拆解为职责单一的高内聚纯函数（使各个纯函数 $CC < 10$）。平台边界方法（如磁盘 IO、网络回退）必须编写单元测试，杜绝 $Cov = 0\%$ 导致的 CRAP 爆表（$Cov=0\%$ 时 $CC \ge 6$ 即超标）。验证命令：`./gradlew :core:testing:crapCheck`。
11. **suspend 不等于离开主线程（Main-thread parsing pitfall）**：
    * `viewModelScope.launch` 的续体固定在 `Dispatchers.Main`；仓库里的 `suspend` 函数不会自动切线程。`PageFetchService` 只把网络收包放到引擎线程，`readAvailable` 的续体与 `decodeToString` 仍回到调用方调度器，于是几百 KB 正文解码会落在 UI 线程上。
    * 正确形态：仓库/抓取层显式 `withContext(dispatchers.default)` 包住解码与 CPU 工作；`BgmDispatchers` 注入而非硬编码，测试可替换；debug 构建打开 StrictMode 兜底磁盘/网络。
    * 红线：`ArchitectureRulesTest#repository_cpu_work_must_leave_the_caller_thread`。
