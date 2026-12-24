package com.infinitezerone.minibgm.core.testing

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** 域规则文件：从 ArchitectureRulesTest 拆出（测试名即规则名，复盘在各测试 KDoc）。 */
class TorrentNetworkRulesTest : ArchitectureRuleTestSupport() {
    /**
     * ECH 引擎必须把「自有请求超时」翻译成 Ktor 的 `HttpRequestTimeoutException`（IOException）。
     *
     * 直接抛 `CancellationException` 的后果（详情页整页失败的复盘）：重试插件显式排除取消语义，
     * 一次超时就判死整次请求；调用方也无法区分「我们等超时了」与「用户取消了」。
     * 同一个文件里 body 读取处早就翻译成 IOException，请求阶段却原样抛取消——两套相反契约。
     */
    @Test
    fun ech_engine_must_translate_its_own_timeout() {
        val file =
            File(
                projectRoot,
                "core/network/src/androidMain/kotlin/com/infinitezerone/minibgm/core/network/ech/EchHttpClientEngine.kt",
            )
        if (!file.isFile) return

        val text = file.readText()
        assertTrue(
            text.contains("HttpRequestTimeoutException("),
            "EchHttpClientEngine 必须把自有超时翻译成 HttpRequestTimeoutException（IOException），" +
                "严禁直接 throw cancellation——重试插件会把它当成调用方取消",
        )
    }

    /**
     * 网络切换必须真的重置探测冷却与解析缓存，并且**真的被注册**。
     *
     * 平台契约：地址与可达性绑定在「当前网络」上。监听器写了却没接线，等于换网后仍要等满
     * 10 分钟冷却——这正是「明明有网却一直超时」的成因，而且静态上完全看不出来。
     */
    @Test
    fun ech_network_switch_must_be_wired_and_reset_state() {
        val monitor =
            File(
                projectRoot,
                "core/network/src/androidMain/kotlin/com/infinitezerone/minibgm/core/network/ech/EchNetworkMonitor.kt",
            )
        val app = File(projectRoot, "app/src/main/kotlin/com/infinitezerone/minibgm/MiniBgmApp.kt")
        if (!monitor.isFile || !app.isFile) return

        val monitorText = monitor.readText()
        assertTrue(
            monitorText.contains("registerDefaultNetworkCallback"),
            "网络监听必须走 ConnectivityManager.registerDefaultNetworkCallback（平台契约）",
        )
        assertTrue(
            monitorText.contains("CloudflareEdgeProbe.resetCooldown()"),
            "换网必须重置探测冷却，否则要等满 10 分钟才会重新发现边缘",
        )
        assertTrue(
            monitorText.contains("AdaptiveDnsResolver.invalidateCaches()"),
            "换网必须丢弃旧网络的 DNS 与候选缓存",
        )
        assertTrue(
            monitorText.contains("EchRuntime.clearConnectionPool()"),
            "换网必须清空底层长连接池，否则会在已失效的旧网络 Socket 上死等超时",
        )
        assertTrue(
            app.readText().contains("startNetworkMonitor("),
            "监听器写了却没在 App 启动时注册，等于没有——必须调用 EchRuntime.startNetworkMonitor",
        )
    }

    /**
     * ECH 边缘优选池防污染与明文/回环分流红线：
     * 1. `EchHttpClientEngine` 捕获 `CancellationException` 时必须区分真实请求超时（`TimeoutCancellationException`）
     *    与正常协程取消（如 Coil 列表滚动取消图片请求），严禁无条件调用 `recordFailure` 导致 `EchEdgePool` 黄金节点被误杀；
     * 2. 本地回环 HTTP 必须保留 `isLoopbackHttpUrl` 判定（用于放宽 socket 超时），
     *    但分流动作统一收敛到平台 `RoutingEngine`；`AssetDownloadService` 严禁自建 CIO client、
     *    也严禁把 `http://127.0.0.1` 送进仅支持 `https://` 的 `EchHttpClientEngine`。
     */
    @Test
    fun ech_and_torrent_stream_boundaries_prevent_pool_poisoning_and_loopback_failures() {
        val violations = mutableListOf<String>()

        val echEngineFile =
            File(
                projectRoot,
                "core/network/src/androidMain/kotlin/com/infinitezerone/minibgm/core/network/ech/EchHttpClientEngine.kt",
            )
        assertTrue(echEngineFile.isFile, "EchHttpClientEngine.kt 未找到")
        val echContent = KotlinSourceScanner.sanitize(echEngineFile.readText())
        if (!echContent.contains("TimeoutCancellationException")) {
            violations.add(
                "EchHttpClientEngine.kt 捕获 CancellationException 时未区分 TimeoutCancellationException，正常协程取消会误杀 EchEdgePool 节点",
            )
        }

        val assetServiceFile =
            File(
                projectRoot,
                "core/network/src/commonMain/kotlin/com/infinitezerone/minibgm/core/network/AssetDownloadService.kt",
            )
        assertTrue(assetServiceFile.isFile, "AssetDownloadService.kt 未找到")
        val assetContent = KotlinSourceScanner.sanitize(assetServiceFile.readText())
        if (!assetContent.contains("isLoopbackHttpUrl")) {
            violations.add(
                "AssetDownloadService.kt 丢失 isLoopbackHttpUrl 判定，回环流将无法放宽 socket 读取超时",
            )
        }
        if (assetContent.contains("HttpClient(CIO)")) {
            violations.add(
                "AssetDownloadService.kt 不得自建 CIO client：回环分流必须统一由 RoutingEngine 负责",
            )
        }
        val routingEngineFile =
            File(
                projectRoot,
                "core/network/src/commonMain/kotlin/com/infinitezerone/minibgm/core/network/transport/RoutingEngine.kt",
            )
        assertTrue(routingEngineFile.isFile, "RoutingEngine.kt 未找到")
        val routingContent = KotlinSourceScanner.sanitize(routingEngineFile.readText())
        if (!routingContent.contains("URLProtocol.HTTP") || !routingContent.contains("plainEngine")) {
            violations.add(
                "RoutingEngine.kt 未把 http 协议路由到 plain 引擎：回环/明文流会被 EchHttpClientEngine 拒绝",
            )
        }

        assertTrue(
            violations.isEmpty(),
            "违反 ECH 优选池防污染与明文/回环分流红线：\n" + violations.joinToString("\n"),
        )
    }

    /**
     * 应用内更新下载可见性红线（见 AGENTS.md 领域规则 & 剧本 12）：
     * 用户既看不到进度也无法中止，只能杀进程，而固定文案还在持续宣称一个假的 0%。
     *
     * 机械判据：
     * 1. 进度必须来自真实状态（`DownloadState.Downloading` + `percentage`），且未知总量
     *    （`isIndeterminate`，服务端未给 Content-Length）不得当成 0%；
     * 2. 必须提供取消入口（`cancelUpdateDownload(`）；
     * 3. 严禁把百分比硬编码成常量传给下载中文案（原始文本扫描，字符串字面量在 sanitize 后会被抹掉）。
     */
    @Test
    fun update_flow_must_surface_real_progress_and_cancel() {
        val relativePath = "feature/user/src/main/kotlin/com/infinitezerone/minibgm/feature/user/SettingsScreen.kt"
        val file = File(projectRoot, relativePath)
        assertTrue(file.isFile, "$relativePath 未找到")
        val raw = file.readText()
        val code = KotlinSourceScanner.sanitize(raw)
        val violations = mutableListOf<String>()

        if (!code.contains("DownloadState.Downloading")) {
            violations.add("$relativePath 未消费 DownloadState.Downloading：更新下载对用户无进度")
        }
        if (!code.contains("isIndeterminate")) {
            violations.add("$relativePath 未区分未知总量（isIndeterminate）：无 Content-Length 时会显示假的 0%")
        }
        if (!code.contains("percentage")) {
            violations.add("$relativePath 未使用进度百分比：更新下载进度不可见")
        }
        if (!code.contains("cancelUpdateDownload(")) {
            violations.add("$relativePath 未提供取消入口：后台大任务无法中止，用户只能杀进程")
        }
        val hardcodedPercent = Regex("feature_user_update_downloading[^)]*\"\\d+%\"")
        if (hardcodedPercent.containsMatchIn(raw)) {
            violations.add(
                "$relativePath 仍把更新下载进度硬编码成固定百分比：文案必须由 DownloadState.Downloading 驱动",
            )
        }

        assertTrue(
            violations.isEmpty(),
            "违反应用内更新下载可见性红线（见 AGENTS.md 领域规则 & 剧本 12）：\n" + violations.joinToString("\n"),
        )
    }

    /**
     * 隐私与安全隔离红线：
     * 开源仓库中严禁硬编码任何开发者个人私有域名、网关端点（如私有反代、私人 DDNS 域名）；
     * OAuth 令牌兑换等端点必须由 CI（GitHub Secrets）或本地 local.properties 注入，
     * 避免个人凭据与域名随开源代码泄漏。
     */
    @Test
    fun production_sources_must_not_hardcode_private_proxy_domains() {
        val violations = mutableListOf<String>()
        val checkedDirs = listOf("core", "feature", "app", "sync")
        val forbiddenDomains = listOf("zero" + "nex", "dpdns" + ".org")

        checkedDirs.forEach { dirPath ->
            val dir = File(projectRoot, dirPath)
            if (!dir.isDirectory) return@forEach
            dir
                .walkTopDown()
                .onEnter { it.name !in NON_SOURCE_DIR_NAMES }
                .filter { it.isFile && (it.extension == "kt" || it.extension == "kts") && it.name != "ArchitectureRulesTest.kt" }
                .forEach { file ->
                    val text = file.readText()
                    forbiddenDomains.forEach { domain ->
                        if (text.contains(domain, ignoreCase = true)) {
                            violations.add(
                                "${file.relativeTo(projectRoot).path} 违规硬编码私有代理域名 $domain，必须由 CI / local.properties 注入",
                            )
                        }
                    }
                }
        }
        assertTrue(
            violations.isEmpty(),
            "违反私有网关与域名隔离红线（严禁在源码中硬编码私有端点）：\n" + violations.joinToString("\n"),
        )
    }

    @Test
    fun image_loader_routing_must_fail_open_for_unknown_third_party_hosts() {
        val moduleFile =
            File(
                projectRoot,
                "app/src/main/kotlin/com/infinitezerone/minibgm/di/ImageLoaderModule.kt",
            )
        assertTrue(moduleFile.isFile, "ImageLoaderModule.kt 未找到")
        val content = KotlinSourceScanner.sanitize(moduleFile.readText())

        val violations = mutableListOf<String>()

        // 未知域名必须 fail-open：严禁在 execute 内同步阻塞调用 isEchSupported
        if (content.contains("EchCapabilityDetector.isEchSupported(host")) {
            violations.add("ImageRoutingEngine 在主请求路径违规同步调用了 isEchSupported，阻断了首图立即加载")
        }

        // 必须通过 probeAsyncIfUnknown 异步探测
        if (!content.contains("EchCapabilityDetector.probeAsyncIfUnknown(host)")) {
            violations.add("ImageRoutingEngine 缺少 probeAsyncIfUnknown(host) 异步探测，未知图床无法自愈升级走 ECH")
        }

        // 超时与异常必须降级且标记冷却，不能因通用 CancellationException 误抛导致断流
        if (!content.contains("TimeoutCancellationException")) {
            violations.add("ImageRoutingEngine 必须捕获 TimeoutCancellationException 降级至 fallbackEngine，避免将超时误当做外部取消而中断图片加载")
        }
        if (!content.contains("EchCapabilityDetector.markEchFailure(host)")) {
            violations.add("ImageRoutingEngine 降级时必须调用 EchCapabilityDetector.markEchFailure(host) 记录冷却，避免后续图片持续卡顿 4 秒")
        }

        assertTrue(
            violations.isEmpty(),
            "违反第三方图床 Fail-Open 路由红线：\n" + violations.joinToString("\n"),
        )
    }
}
