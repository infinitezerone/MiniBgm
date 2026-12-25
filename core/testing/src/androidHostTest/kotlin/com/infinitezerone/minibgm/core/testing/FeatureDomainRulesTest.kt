package com.infinitezerone.minibgm.core.testing

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/** 域规则文件：从 ArchitectureRulesTest 拆出（测试名即规则名，复盘在各测试 KDoc）。 */
class FeatureDomainRulesTest : ArchitectureRuleTestSupport() {
    /**
     * 排期单一真源红线：时刻表仓库不得再依赖官方日历、bangumi-data 固定窗口或算术预测。
     * 这三者正是历史上“漏番 / 假集数”的来源；AniList 周排期是名单与时间的唯一真源。
     */
    @Test
    fun schedule_repository_uses_anilist_as_the_only_roster_source() {
        val repoFile =
            File(
                projectRoot,
                "core/data/src/commonMain/kotlin/com/infinitezerone/minibgm/core/data/repository/ScheduleRepository.kt",
            )
        assertTrue(repoFile.isFile, "ScheduleRepository.kt 未找到: ${repoFile.absolutePath}")

        val forbidden =
            listOf(
                "getCalendar(" to "官方日历已废弃：名单/排期真值只能来自 AniList 周排期",
                "getRecentBangumiData(" to "bangumi-data 固定窗口已废弃：只能按 startDate/begin 月按需拉取单月切片",
                "AirEventKind.PREDICTED" to "禁止生成算术预测事件（PREDICTED）",
            )
        val violations = mutableListOf<String>()
        val scanner = KotlinSourceScanner.fromFile(repoFile)
        for ((needle, reason) in forbidden) {
            scanner.containsToken(needle).forEach { match ->
                violations.add("${repoFile.name}:${match.lineNumber} $reason -> ${match.lineContent}")
            }
        }

        if (violations.isNotEmpty()) {
            fail("违反排期单一真源红线（AniList 为名单+时间唯一真源）：\n" + violations.joinToString("\n"))
        }
    }

    /**
     * WebView 可观测性红线（见 AGENTS.md 领域规则）：
     * 生产代码中声明 WebChromeClient 必须实现 onConsoleMessage。
     * 严禁静默吞掉前端控制台与 JS 报错，导致排查陷入盲区。
     */
    @Test
    fun webChromeClient_must_implement_onConsoleMessage() {
        val violations = mutableListOf<String>()
        projectRoot
            .walkTopDown()
            .onEnter { it.name !in NON_SOURCE_DIR_NAMES && !it.name.startsWith(".") }
            .filter { it.isFile && it.extension == "kt" && !it.path.replace(File.separatorChar, '/').contains("/build/") }
            .forEach { file ->
                val content = file.readText()
                if (content.contains("WebChromeClient()") || content.contains(": WebChromeClient")) {
                    if (!content.contains("onConsoleMessage")) {
                        val relPath = file.relativeTo(projectRoot).path.replace(File.separatorChar, '/')
                        violations.add("$relPath 实现了 WebChromeClient 但未重写 onConsoleMessage")
                    }
                }
            }
        assertTrue(
            violations.isEmpty(),
            "违反 WebView 可观测性红线（见 AGENTS.md 领域规则）：\n" + violations.joinToString("\n"),
        )
    }

    /**
     * 开发者面板「开关必须真实生效」红线（见 AGENTS.md 领域规则 & 剧本 13）：
     *
     * 面板里能拨的每一个开关都必须至少有一个**生产消费方**——只能写设置、只能读设置、
     * 但没人拿它做事，就是"装饰性开关"：用户拨完以为配置生效，实际行为毫无变化，
     * 且全程没有任何提示。历史上同一次审查里连中两例：
     *   - `customMirrorPrefixOverride`（自定义加速镜像前缀）：更新包下载从未读过它，
     *     填了前缀照样走默认公共镜像；
     *   - `verboseLoggingEnabled`（详细网络与引擎日志）：日志门限只在启动期按 BuildConfig
     *     决定一次，Release 包里打开开关依旧只有 Warn 以上日志，真机排查形同盲人摸象。
     *
     * 机械判据：每个开关名在「消费方白名单」之外的源码里至少出现一次，
     * 且白名单文件本身必须真的把它接进行为（读设置 → 传参 / 调门限）。
     */
    @Test
    fun developer_panel_settings_must_have_a_real_consumer() {
        val violations = mutableListOf<String>()

        fun raw(relativePath: String): String {
            val file = File(projectRoot, relativePath)
            assertTrue(file.isFile, "$relativePath 未找到")
            return file.readText()
        }

        fun code(relativePath: String): String = KotlinSourceScanner.sanitize(raw(relativePath))

        val downloaderPath =
            "core/data/src/androidMain/kotlin/com/infinitezerone/minibgm/core/data/download/AndroidAssetDownloader.kt"
        val downloaderDiPath =
            "core/data/src/androidMain/kotlin/com/infinitezerone/minibgm/core/data/di/DataModule.android.kt"
        val appPath = "app/src/main/kotlin/com/infinitezerone/minibgm/MiniBgmApp.kt"

        // 1. 自定义加速镜像前缀：下载器必须暴露读取器，且 DI 必须把它接到 DeveloperSettings 上
        if (!code(downloaderPath).contains("customMirrorPrefixProvider")) {
            violations.add(
                "$downloaderPath 未暴露 customMirrorPrefixProvider：开发者面板配的前缀进不了下载器，只会静默走默认镜像",
            )
        }
        if (!code(downloaderPath).contains("customMirrorPrefixProvider()")) {
            violations.add("$downloaderPath 声明了 customMirrorPrefixProvider 却从未在解析候选地址前读取（死参数）")
        }
        if (!code(downloaderDiPath).contains("customMirrorPrefixProvider") ||
            !code(downloaderDiPath).contains("developerSettings") ||
            !code(downloaderDiPath).contains("customMirrorPrefixOverride")
        ) {
            violations.add(
                "$downloaderDiPath 未把 AssetDownloader 的镜像前缀读取器接到 SettingsRepository.developerSettings.customMirrorPrefixOverride",
            )
        }

        // 2. 详细调试日志：门限必须由开关驱动，而不是只在启动期按 BuildConfig 定死一次
        val appCode = code(appPath)
        if (!appCode.contains("verboseLoggingEnabled")) {
            violations.add("$appPath 未消费 verboseLoggingEnabled：详细调试日志开关在真机上不改变任何日志门限")
        }
        if (!appCode.contains("setMinSeverity")) {
            violations.add("$appPath 未按开关调整 Logger 门限（setMinSeverity）")
        }
        if (!appCode.contains("distinctUntilChanged")) {
            violations.add("$appPath 收集 developerSettings 时缺少 distinctUntilChanged：每次都重设全局日志门限")
        }

        assertTrue(
            violations.isEmpty(),
            "违反开发者面板开关生效红线（见 AGENTS.md 领域规则 & 剧本 13）：\n" + violations.joinToString("\n"),
        )
    }

    /**
     * 条目页分集入口必须经统一 Overlay 打开选集抽屉，而不是把分集重新塞回主 Pager。
     * SubjectEpisodeOverlay 仍可作为分集选择器存在。
     */
    @Test
    fun subject_detail_episode_click_must_route_to_unified_sources_sheet() {
        val screenPath =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/SubjectDetailScreen.kt"
        val overlayPath =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/components/SubjectEpisodeOverlay.kt"
        val pickerPath =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/components/SubjectEpisodesBottomSheet.kt"
        val viewModelPath =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/SubjectDetailViewModel.kt"
        val contentPath =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/components/SubjectDetailContent.kt"
        val headerActionPath =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/components/SubjectHeaderActionRow.kt"
        val screen = KotlinSourceScanner.sanitize(File(projectRoot, screenPath).readText())
        val overlay = KotlinSourceScanner.sanitize(File(projectRoot, overlayPath).readText())
        val picker = KotlinSourceScanner.sanitize(File(projectRoot, pickerPath).readText())
        val viewModel = KotlinSourceScanner.sanitize(File(projectRoot, viewModelPath).readText())
        val content = KotlinSourceScanner.sanitize(File(projectRoot, contentPath).readText())
        val headerAction = KotlinSourceScanner.sanitize(File(projectRoot, headerActionPath).readText())

        val overlayRequestCheck =
            Regex(
                """overlayHostState\.await\s*\(\s*SubjectEpisodeOverlayRequest""",
            )
        assertTrue(
            overlayRequestCheck.containsMatchIn(screen),
            "$screenPath 的分集入口必须经 BgmOverlayHost 发起单一 OverlayRequest",
        )
        assertTrue(
            screen.contains("SubjectEpisodeOverlay("),
            "$screenPath 的 BgmOverlayHost 必须渲染统一分集 Overlay",
        )
        assertTrue(
            picker.contains("BgmSourcesBottomSheet(") && picker.contains("EpisodesTabPage("),
            "$pickerPath 必须复用统一 Bottom Sheet 容器与分集工作区",
        )
        assertTrue(
            overlay.contains("SubjectEpisodesBottomSheet(") || overlay.contains("EpisodesTabPage("),
            "$overlayPath 必须渲染分集选择器",
        )
        assertTrue(
            headerAction.contains("if (onOpenEpisodePicker != null)"),
            "$headerActionPath 的章节入口不得只对影视条目显示：书籍卷册、音乐曲目与游戏章节同样需要入口",
        )
        assertTrue(
            overlay.contains("onOpenEpisodeDetails"),
            "$overlayPath 必须能打开分集/章节详情",
        )
        assertTrue(
            !viewModel.contains("EPISODES") && !content.contains("EpisodesTabPage("),
            "分集列表不得重新进入 SubjectDetailTab 或主详情 Pager",
        )
    }

    /**
     * 应用内更新 APK 必须经 FileProvider 暴露；官方流媒体跳转仍走 StreamingAppLauncher。
     */
    @Test
    fun external_media_sharing_and_gallery_export_must_satisfy_security_and_system_specs() {
        val filePathsXml = File(projectRoot, "app/src/main/res/xml/file_paths.xml")
        assertTrue(filePathsXml.isFile, "file_paths.xml 未找到")
        val filePathsContent = filePathsXml.readText()
        assertTrue(
            filePathsContent.contains("path=\"updates/\""),
            "file_paths.xml 必须包含 updates/ 路径映射以支持应用内更新 APK 的 FileProvider 安全共享",
        )

        val launcherFile =
            File(projectRoot, "core/navigation/src/main/kotlin/com/infinitezerone/minibgm/core/navigation/StreamingAppLauncher.kt")
        assertTrue(launcherFile.isFile, "StreamingAppLauncher.kt 未找到")
        val launcherContent = launcherFile.readText()
        assertTrue(
            launcherContent.contains("StreamingIntentResolver"),
            "StreamingAppLauncher 必须经 StreamingIntentResolver 唤起官方流媒体客户端",
        )
    }

    /**
     * 详情页二级 Tab 结构红线（切 tab 抖动复盘）：
     * 旧实现是「单个共享 LazyColumn 换 items + stickyHeader 假吸顶 + 尾部自适应留白 +
     * requestScrollToItem 重锚 + 72dp 阈值手势假滑动」。切到瞬时矮内容的 tab（讨论页
     * loading 占位）时，列表总高度突然小于「当前滚动位置 + 视口」，共享滚动被钳制弹回——
     * Robolectric 最小复现实测吸顶 tab 栏 offset 从 0 掉到 1920px，且头部随弹回重新入视口、
     * headerScrolledPast 翻 false，顶栏标题折叠进度错误归零（用户看到「标题不见了」）；
     * 尾部留白只会在底部追加空间、无法恢复被钳掉的滚动，弹回后永不自愈。
     * 根治结构：HorizontalPager 每页独立滚动 + 头部 nestedScroll 收合 + Tab 栏常驻，
     * 「瞬时矮内容」在结构上不可表达。回退到共享容器换 items 即为本测试绊线。
     */
    @Test
    fun subject_detail_tabs_must_use_pager() {
        val violations = mutableListOf<String>()
        val contentRelPath =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/components/SubjectDetailContent.kt"
        val screenRelPath =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/SubjectDetailScreen.kt"
        val content = KotlinSourceScanner.sanitize(File(projectRoot, contentRelPath).readText())
        val screen = KotlinSourceScanner.sanitize(File(projectRoot, screenRelPath).readText())

        for (required in listOf("HorizontalPager(", "rememberPagerState", "SubjectHeaderCollapseState")) {
            if (!content.contains(required)) {
                violations.add("$contentRelPath 丢失 `$required`：二级 Tab 必须是 Pager + 每页独立滚动结构")
            }
        }
        for (banned in listOf("stickyHeader", "requestScrollToItem", "detectHorizontalDragGestures")) {
            if (content.contains(banned)) {
                violations.add("$contentRelPath 违规出现 `$banned`：禁止共享 LazyColumn 换 items 假吸顶/假滑动")
            }
        }
        if (screen.contains("SUBJECT_TABS_ITEM_KEY") || screen.contains("SUBJECT_HEADER_ITEM_KEY")) {
            violations.add("$screenRelPath 仍按列表 key 定位吸顶栏/头部：吸顶已由收合结构承担，禁止回退")
        }
        if (!screen.contains("widthIn(max = 840.dp)")) {
            violations.add("$screenRelPath 详情内容缺少 840dp 宽屏上限：平板/折叠屏会被过度拉伸")
        }

        assertTrue(
            violations.isEmpty(),
            "详情页二级 Tab 必须保持 Pager 结构（共享滚动容器切 tab 会被瞬时矮内容钳制弹回）：\n" +
                violations.joinToString("\n"),
        )
    }

    /**
     * 详情页信息架构必须按用户意图而非数据类型分栏：
     * 1. 「概览」先用评分、收藏分布与题材标签回答值不值得看，再讲剧情、关联与创作；
     * 2. 「讨论」只承载短评和讨论帖，禁止重复概览页的评分决策面板；
     * 3. Tab 文案用「概览/讨论」表达任务，不能退回「资料/评价」的数据分类。
     */
    @Test
    fun subject_detail_intent_tabs_must_keep_decision_context_in_overview() {
        val overviewPath =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/components/SubjectOverviewTab.kt"
        val communityPath =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/components/SubjectCommunityTab.kt"
        val stringsPath = "feature/subject/src/main/res/values/strings.xml"
        val overview = KotlinSourceScanner.sanitize(File(projectRoot, overviewPath).readText())
        val community = KotlinSourceScanner.sanitize(File(projectRoot, communityPath).readText())
        val strings = File(projectRoot, stringsPath).readText()

        val decisionIndex = overview.indexOf("RatingDistributionCard(")
        val summaryIndex = overview.indexOf("SubjectSummarySection(")
        assertTrue(
            decisionIndex >= 0 && summaryIndex > decisionIndex,
            "$overviewPath 必须先呈现评分/收藏/标签决策面板，再展开剧情简介",
        )
        assertTrue(
            !community.contains("RatingDistributionCard("),
            "$communityPath 不得重复概览页的评分决策面板：讨论页只承载他人观点",
        )
        assertTrue(
            strings.contains("<string name=\"feature_subject_tab_overview\">概览</string>") &&
                strings.contains("<string name=\"feature_subject_tab_community\">讨论</string>"),
            "$stringsPath 的二级分栏必须按用户任务命名（概览/讨论），而不是按数据类型命名（资料/评价）",
        )
    }

    /**
     * 概览决策面板必须以自然流坐在页面背景上，禁止退回「每段一个灰盒」的卡片堆叠：
     * 评分/收藏分布/热门标签是页面级分段内容，用分组标题与留白组织；
     * 整块容器只留给可独立点击的对象（角色摘要卡、关联摘要列表）。
     * 历史上方案定为自然流、实现却漂回整块 Surface，故以源码断言锁死。
     */
    @Test
    fun subject_overview_decision_panel_must_flow_on_background_without_card_container() {
        val path =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/components/SubjectRatingStatsCard.kt"
        val source = KotlinSourceScanner.sanitize(File(projectRoot, path).readText())
        val funStart = source.indexOf("fun RatingDistributionCard(")
        val funEnd = source.indexOf("fun ", funStart + 1)
        assertTrue(
            funStart >= 0 && funEnd > funStart,
            "$path 必须保留 RatingDistributionCard 定义",
        )
        // 从函数体首个 `{` 开始扫描，避免函数名里的 `Card(` 子串误伤断言
        val bodyStart = source.indexOf('{', funStart)
        val body = source.substring(bodyStart, funEnd)
        for (container in listOf("Surface(", "Card(")) {
            assertTrue(
                !body.contains(container),
                "$path 的评分/收藏/标签决策面板必须以自然流组织，禁止整块 `$container` 容器包裹；卡片只留给可独立点击的对象",
            )
        }
    }

    /**
     * 详情页参考信息必须默认紧凑且收起态优先给用户最想要的内容：
     * 1. 角色默认只展示有限数量的纵向摘要行，展开后才显示完整立绘卡；
     * 2. 关联作品收起态必须主线（前传/续集）优先，禁止裸 API 顺序截断——
     *    画集、原声集等边角类别不得挤掉用户最关心的承接关系；
     * 3. 编号上限必须是显式常量，避免后续把 `take(...)` 改回无限列表。
     */
    @Test
    fun subject_detail_reference_sections_must_default_to_compact_summary() {
        val path =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/components/SubjectCastSection.kt"
        val source = KotlinSourceScanner.sanitize(File(projectRoot, path).readText())

        for (
        required in
        listOf(
            "COLLAPSED_CHARACTER_COUNT",
            "COLLAPSED_RELATION_COUNT",
            "uniqueCharacters.take(COLLAPSED_CHARACTER_COUNT)",
            "prioritizedRelations.take(COLLAPSED_RELATION_COUNT)",
            "CharacterSummaryList(",
            "RelationSummaryList(",
            "isMainStoryRelation(",
        )
        ) {
            assertTrue(
                source.contains(required),
                "$path 的参考信息首屏必须保留紧凑摘要且主线优先：缺少 `$required`",
            )
        }
    }

    /**
     * 详情页跨状态连续性：
     * 1. 选集必须走同一个 Bottom Sheet 句柄，避免切换时重新弹入；
     * 2. 讨论分页角标与文案必须统一使用回退后的 reviewCount，禁止再出现「已显示 5 / 共 0」。
     */
    @Test
    fun subject_detail_sheet_switch_and_community_counts_must_use_single_resolved_state() {
        val overlayPath =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/components/SubjectEpisodeOverlay.kt"
        val communityPath =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/components/SubjectCommunitySection.kt"
        val overlay = KotlinSourceScanner.sanitize(File(projectRoot, overlayPath).readText())
        val community = KotlinSourceScanner.sanitize(File(projectRoot, communityPath).readText())

        assertTrue(
            overlay.contains("rememberBgmBottomSheetHandle(") && overlay.contains("sheetHandle"),
            "$overlayPath 的选集视图必须复用 Bottom Sheet 句柄",
        )

        val inconsistentCountPatterns =
            listOf(
                "comments.size > 5 || commentTotal > 5",
                "feature_subject_community_view_more_short_reviews, commentTotal",
                "comments.size >= commentTotal",
            )
        for (pattern in inconsistentCountPatterns) {
            assertTrue(
                !community.contains(pattern),
                "$communityPath 讨论分页仍混用原始 commentTotal（`$pattern`），会显示错误总数",
            )
        }
        assertTrue(
            community.contains("reviewCount"),
            "$communityPath 必须使用回退后的 reviewCount 统一角标与分页文案",
        )
    }

    /**
     * 跨页共用偏好必须只有一份真源：分集详情页与讨论帖详情页共用评论排序。
     * 一处改成「最新」另一处仍是「热门」、重启又双双回默认——排序必须写共用的设备侧偏好、
     * 由各页自己的投影回读，解析统一走 CommentSortOrder.fromKey。
     */
    @Test
    fun comment_sort_order_must_be_a_shared_persisted_preference() {
        val violations = mutableListOf<String>()
        val sharedConsumers =
            listOf(
                "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/EpisodeDetailViewModel.kt",
                "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/TopicDetailViewModel.kt",
            )
        sharedConsumers.forEach { path ->
            val code = KotlinSourceScanner.sanitize(File(projectRoot, path).readText())

            if (!code.contains("settingsRepository.setCommentSortOrder(") &&
                !code.contains("settingsRepository?.setCommentSortOrder(")
            ) {
                violations.add("$path 未调用 setCommentSortOrder：吐槽排序必须写在两页共用的设备侧偏好上")
            }

            if (Regex("""MutableStateFlow\s*\(\s*CommentSortOrder""").containsMatchIn(code) ||
                Regex("""\bcommentSortOrder\s*\.\s*value\s*=""").containsMatchIn(code)
            ) {
                violations.add("$path 仍持有评论排序的会话状态：唯一真源必须是与另一页共用的设备侧偏好")
            }

            if (!code.contains("CommentSortOrder.fromKey(")) {
                violations.add("$path 未经 CommentSortOrder.fromKey 解析持久化键：两页的默认值会各自漂移")
            }
        }

        val enumPath =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/components/CommentSortOrder.kt"
        if (!Regex("""val\s+sortKey\s*:\s*String""").containsMatchIn(
                KotlinSourceScanner.sanitize(File(projectRoot, enumPath).readText()),
            )
        ) {
            violations.add("$enumPath 缺少 sortKey：持久化键必须独立于枚举名（改名不得重置用户排序偏好）")
        }

        assertTrue(
            violations.isEmpty(),
            "违反「跨页共用偏好必须只有一份真源」红线（两页各持一份会话状态，改一处不动另一处，重启即回默认）：\n" +
                violations.joinToString("\n"),
        )
    }

    /**
     * 评分直方图数据可视化诚实性红线：
     * 严禁无条件给 0 票分段赋予最小正向高度（如 `coerceIn(0.08f, ...)`），
     * 柱体绘制必须受真实投票数守卫，确保 0 票客观归零（只留刻度基线，无立柱）。
     */
    @Test
    fun rating_histogram_must_not_render_bars_for_zero_votes() {
        val path =
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/components/SubjectRatingStatsCard.kt"
        val source = KotlinSourceScanner.sanitize(File(projectRoot, path).readText())
        val funStart = source.indexOf("fun RatingDistributionSection(")
        assertTrue(funStart >= 0, "$path 必须包含 RatingDistributionSection 实现")
        val sectionBody = source.substring(funStart)

        assertFalse(
            sectionBody.contains("coerceIn(0.08f") || sectionBody.contains("coerceIn(0.1f"),
            "$path 严禁给直方图高度使用包含正数下限的无条件 coerceIn，0 票分段不得伪造高度",
        )
        assertTrue(
            sectionBody.contains("count > 0") || sectionBody.contains("!isZero"),
            "$path 柱体绘制必须受真实投票数守卫（`count > 0` 或 `!isZero`），确保 0 票客观归零",
        )
    }

    /**
     * 产品边界红线：本仓库聚焦社区、收藏与访客优先体验。
     * 应用内播放、资源刮削、种子下载与蜜柑入口一旦回潮，会重新把播放器/原生库/找源工具拖回依赖图。
     * 机械判据：对应 crate、模块、路由与工具名不得再出现；ECH、InAppWeb、应用内更新与官方流媒体跳转必须保留。
     */
    @Test
    fun playback_scraping_and_torrent_stack_must_stay_removed() {
        val violations = mutableListOf<String>()

        listOf(
            "crates/minibgm-mpv",
            "crates/minibgm-torrent",
            "core/webview",
            "feature/subject/src/main/kotlin/com/infinitezerone/minibgm/feature/subject/player",
        ).forEach { relative ->
            if (File(projectRoot, relative).exists()) {
                violations.add("$relative 仍存在：播放/刮削/种子栈不得回潮")
            }
        }

        if (!File(projectRoot, "crates/minibgm-ech").isDirectory) {
            violations.add("crates/minibgm-ech 被误删：ECH 直连必须保留")
        }
        if (!File(
                projectRoot,
                "core/data/src/androidMain/kotlin/com/infinitezerone/minibgm/core/data/download/AndroidAssetDownloader.kt",
            ).isFile
        ) {
            violations.add("应用内更新下载器被误删")
        }

        val routes = File(projectRoot, "core/navigation/src/main/kotlin/com/infinitezerone/minibgm/core/navigation/BgmRoutes.kt")
        assertTrue(routes.isFile, "BgmRoutes.kt 未找到")
        val routesText = routes.readText()
        listOf("PlayerRoute", "PlaybackRulesRoute", "DownloadRoute", "HistoryRoute").forEach { token ->
            if (routesText.contains(token)) {
                violations.add("BgmRoutes.kt 仍声明 $token")
            }
        }
        if (!routesText.contains("InAppWebRoute")) {
            violations.add("BgmRoutes.kt 丢失 InAppWebRoute：OAuth/登录与应用内浏览必须保留")
        }

        val forbiddenNeedles =
            listOf(
                "findPlayableSources",
                "buildMikanUrl",
                "SubjectSourcesBottomSheet",
                "minibgm-mpv",
                "minibgm-torrent",
                "libminibgm_torrent",
                "libmpv",
                "sitesJson",
                "SiteLink",
                "stremio",
                "mikan",
                "PictureInPicture",
                "FOREGROUND_SERVICE",
                "librqbit",
                "kitsu.io",
                "isLoopbackHttpUrl",
            )
        val scanRoots = listOf("app", "core", "feature", "shared-presentation", "shared-ios", "iosApp", "settings.gradle.kts", "Cargo.toml")
        scanRoots.forEach { rootName ->
            val root = File(projectRoot, rootName)
            val files =
                when {
                    root.isFile -> listOf(root)
                    root.isDirectory ->
                        root
                            .walkTopDown()
                            .onEnter {
                                it.name !in NON_SOURCE_DIR_NAMES &&
                                    it.name != "build" &&
                                    it.name != "testing"
                            }.filter { it.isFile && it.extension in setOf("kt", "kts", "swift", "toml", "xml") }
                            .toList()
                    else -> emptyList()
                }
            files.forEach { file ->
                val text = file.readText()
                forbiddenNeedles.forEach { needle ->
                    if (text.contains(needle)) {
                        violations.add("${file.relativeTo(projectRoot).path} 仍引用 $needle")
                    }
                }
            }
        }

        assertTrue(
            violations.isEmpty(),
            "违反播放/刮削/种子移除红线：\n" + violations.joinToString("\n"),
        )
    }
}
