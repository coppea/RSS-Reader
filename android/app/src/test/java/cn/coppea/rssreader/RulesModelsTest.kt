package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.FeedDto
import cn.coppea.rssreader.feature.rss.RuleActionsDto
import cn.coppea.rssreader.feature.rss.RuleConditionDto
import cn.coppea.rssreader.feature.rss.RuleDto
import cn.coppea.rssreader.feature.rss.RuleMatchDto
import cn.coppea.rssreader.feature.rss.buildRuleInputDto
import cn.coppea.rssreader.feature.rss.buildRuleRowModels
import cn.coppea.rssreader.feature.rss.validateRuleEditorInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RulesModelsTest {
    private fun feed(id: Long, title: String, siteUrl: String = "https://example.com/$id"): FeedDto =
        FeedDto(id = id, url = "https://example.com/$id.xml", siteUrl = siteUrl, title = title)

    @Test
    fun buildsRuleRowModelsWithFeedLookupConditionSummaryAndActionTagOverflow() {
        val feeds = listOf(
            feed(10L, "科技日报"),
            feed(20L, "   ", siteUrl = "https://blog.example.org/"),
        )
        val rules = listOf(
            RuleDto(
                id = 1L,
                name = "单源规则",
                scope = "feed",
                feedId = 10L,
                priority = 10,
                enabled = true,
                match = RuleMatchDto(
                    mode = "all",
                    conditions = listOf(
                        RuleConditionDto(field = "title", op = "contains", value = "AI"),
                        RuleConditionDto(field = "domain", op = "not_contains", value = "ads.test"),
                    ),
                ),
                actions = RuleActionsDto(
                    hide = true,
                    markRead = true,
                    label = " 屏蔽 ",
                    autoExtract = true,
                    skipAi = true,
                ),
            ),
            RuleDto(
                id = 2L,
                name = "分组空条件",
                scope = "group",
                groupName = "新闻",
                priority = 50,
                enabled = false,
                match = RuleMatchDto(mode = "any", conditions = emptyList()),
                actions = RuleActionsDto(star = true),
            ),
            RuleDto(
                id = 3L,
                name = "全局规则",
                scope = "global",
                feedId = 999L,
                match = RuleMatchDto(
                    mode = "any",
                    conditions = listOf(RuleConditionDto(field = "author", op = "equals", value = "Alice")),
                ),
            ),
        )

        val models = buildRuleRowModels(rules, feeds)
        assertEquals(3, models.size)

        assertEquals("科技日报", models[0].scopeLabel)
        assertEquals("标题包含“AI” 且 域名不包含“ads.test”", models[0].conditionSummary)
        assertEquals(listOf("隐藏", "标读", "屏蔽"), models[0].visibleActionTags)
        assertEquals(2, models[0].extraActionCount)

        assertEquals("新闻", models[1].scopeLabel)
        assertEquals("命中作用域内全部文章（优先级 50）", models[1].conditionSummary)
        assertEquals(listOf("星标"), models[1].visibleActionTags)
        assertEquals(0, models[1].extraActionCount)

        assertEquals("全局", models[2].scopeLabel)
        assertEquals("作者等于“Alice”", models[2].conditionSummary)
    }

    @Test
    fun validatesRuleEditorInputForSaveAndPreview() {
        assertEquals("请填写规则名称", validateRuleEditorInput("   ", "global", "", null, requireName = true))
        assertNull(validateRuleEditorInput("   ", "global", "", null, requireName = false))
        assertEquals("请选择生效分组", validateRuleEditorInput("规则", "group", " ", null, requireName = true))
        assertEquals("请先选择生效分组", validateRuleEditorInput("", "group", "", null, requireName = false))
        assertEquals("请选择生效订阅源", validateRuleEditorInput("规则", "feed", "", null, requireName = true))
        assertEquals("请先选择生效订阅源", validateRuleEditorInput("", "feed", "", null, requireName = false))
        assertNull(validateRuleEditorInput("规则", "feed", "", 12L, requireName = true))
    }

    @Test
    fun buildsTrimmedRuleInputDtoWithFilteredConditionsAndDefaultPriority() {
        val dto = buildRuleInputDto(
            name = "  测试规则  ",
            scope = "group",
            selectedFeedId = 99L,
            selectedGroup = " 科技 ",
            priorityText = "not-a-number",
            enabled = true,
            matchMode = "all",
            conditions = listOf(
                RuleConditionDto(field = "title", op = "contains", value = "Kotlin"),
                RuleConditionDto(field = "author", op = "equals", value = "   "),
            ),
            hide = false,
            collapse = true,
            markRead = false,
            star = true,
            label = " 必读 ",
            autoExtract = false,
            skipAi = true,
            autoSummary = false,
            autoTranslate = false,
            replayAfter = true,
        )

        assertEquals("测试规则", dto.name)
        assertEquals("group", dto.scope)
        assertNull(dto.feedId)
        assertEquals("科技", dto.groupName)
        assertEquals(100, dto.priority)
        assertEquals(1, dto.match.conditions.size)
        assertEquals("Kotlin", dto.match.conditions.first().value)
        assertEquals("必读", dto.actions.label)
        assertEquals(true, dto.actions.collapse)
        assertEquals(true, dto.actions.star)
        assertEquals(true, dto.actions.skipAi)
    }
}
