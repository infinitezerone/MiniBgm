package com.infinitezerone.minibgm.core.ai.tools

import com.infinitezerone.minibgm.core.ai.tool.BgmToolRegistry
import com.infinitezerone.minibgm.core.testing.repository.FakeCollectionRepository
import com.infinitezerone.minibgm.core.testing.repository.FakeScheduleRepository
import com.infinitezerone.minibgm.core.testing.repository.FakeSearchRepository
import com.infinitezerone.minibgm.core.testing.repository.FakeSubjectRepository
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ToolRegistryIntegrationTest {
    @Test
    fun toolRegistry_registers_all_tools_from_toolsets() {
        val scheduleTools = ScheduleTools(FakeScheduleRepository())
        val subjectTools = SubjectTools(FakeSearchRepository(), FakeSubjectRepository())
        val collectionTools = CollectionTools(FakeCollectionRepository())

        val registry =
            BgmToolRegistry(
                listOf(
                    scheduleTools.tools(),
                    subjectTools.tools(),
                    collectionTools.tools(),
                ).flatten(),
            )

        val toolNames = registry.tools.map { it.name }
        // Schedule tools
        assertTrue(toolNames.contains("getSchedule"))
        assertTrue(toolNames.contains("getNextEpisodeAiring"))

        // Subject tools
        assertTrue(toolNames.contains("searchAnime"))
        assertTrue(toolNames.contains("getSubjectDetail"))
        assertTrue(toolNames.contains("getSubjectEpisodes"))

        // Collection tools
        assertTrue(toolNames.contains("getCollection"))
        assertTrue(toolNames.contains("getWatchingList"))
        assertTrue(toolNames.contains("proposeUpdateCollection"))
        assertTrue(toolNames.contains("proposeUpdateEpisodeProgress"))

        val getScheduleTool = registry.getTool("getSchedule")
        assertNotNull(getScheduleTool)
        assertTrue(getScheduleTool.description.contains("broadcast schedule"))

        // 订阅导入已整体迁出智能体（设置页固定流程）：聊天路径不得存在任何订阅/社区源工具
        assertFalse(
            toolNames.contains("validateAndTestSubscription"),
            "订阅导入是确定性流水线，必须走设置页向导，不得经模型中转",
        )
        assertFalse(
            toolNames.contains("searchCommunitySubscriptions"),
            "模型不得自行检索社区源（目录属社区、机制属 App）",
        )
        assertFalse(
            toolNames.contains("discoverCommunityPlaybackSources"),
            "不得存在无参动态发现入口，缺地址时只能向用户索要",
        )

        assertFalse(toolNames.contains("findPlayableSources"), "找源工具已从智能体移除")
        assertFalse(toolNames.contains("testPlaybackRule"), "播放规则诊断工具已从智能体移除")
        assertFalse(toolNames.contains("proposePlaybackRule"), "播放规则提案工具已从智能体移除")
        assertFalse(toolNames.contains("inspectPageStructure"), "页面结构探测工具已从智能体移除")
        assertFalse(toolNames.contains("probeSiteAndFindSample"), "站点探测工具已从智能体移除")
        assertFalse(toolNames.contains("traceNetworkTraffic"), "网络审计工具已从智能体移除")
        assertFalse(toolNames.contains("recordPlaybackRuleFromStaticPage"), "静态直读工具已从智能体移除")
    }
}
