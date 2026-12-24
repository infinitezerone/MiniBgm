package com.infinitezerone.minibgm.core.ai

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BgmAgentPromptTest {
    @Test
    fun `system prompt requires tool grounded facts and confirmation for writes`() {
        assertTrue(BGM_AGENT_SYSTEM_PROMPT.contains("searchAnime"), "官方渠道查询必须绑定到 searchAnime")
        assertTrue(BGM_AGENT_SYSTEM_PROMPT.contains("PENDING_CONFIRMATION"), "写操作必须交代待确认提案")
        assertFalse(BGM_AGENT_SYSTEM_PROMPT.contains("findPlayableSources"), "找源工具已移除，提示词不得再点名")
        assertFalse(BGM_AGENT_SYSTEM_PROMPT.contains("proposePlaybackRule"), "播放规则提案工具已移除")
        assertFalse(BGM_AGENT_SYSTEM_PROMPT.contains("recordPlaybackRuleFromStaticPage"), "静态直读工具已移除")
        assertFalse(BGM_AGENT_SYSTEM_PROMPT.contains("traceNetworkTraffic"), "动态审计工具已移除")
    }

    @Test
    fun `system prompt does not advertise removed subscription or source tools`() {
        assertFalse(
            BGM_AGENT_SYSTEM_PROMPT.contains("validateAndTestSubscription"),
            "订阅导入不得再以工具形式出现在提示词中",
        )
        assertFalse(
            BGM_AGENT_SYSTEM_PROMPT.contains("订阅导入"),
            "播放源订阅流程已移除，提示词不得再指引该入口",
        )
    }
}
