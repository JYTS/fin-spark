package com.finspark.app.ai

import com.finspark.app.data.local.prefs.AiCustomRule
import com.finspark.app.data.local.prefs.AiCustomRulesConfig

/**
 * Formats user-defined persistent AI rules into bounded, clearly delimited prompt blocks.
 * Rules guide preferences (notes, categories, tags, analysis focus) without overriding
 * output schemas, monetary accuracy, factual grounding, or approval guardrails.
 */
object AiCustomRulePromptFormatter {

    fun formatForRecordParser(rules: List<AiCustomRule>): String {
        val numbered = buildNumberedRules(rules)
        if (numbered.isEmpty()) return ""
        return buildString {
            appendLine("【用户持久化记账规则（命中对应场景时优先遵循；不得违背 JSON 格式与金额真实性）】")
            append(numbered)
        }
    }

    fun formatForChat(rules: List<AiCustomRule>): String {
        val numbered = buildNumberedRules(rules)
        if (numbered.isEmpty()) return ""
        return buildString {
            appendLine("【用户持久化 AI 规则与记忆（在不违背数据事实、工具规范与审批安全前提下持续生效）】")
            append(numbered)
        }
    }

    fun formatForInsights(rules: List<AiCustomRule>): String {
        val numbered = buildNumberedRules(rules)
        if (numbered.isEmpty()) return ""
        return buildString {
            appendLine("【用户持久化 AI 规则与记忆（作为分析侧重与习惯参考，不得违背真实账本数据）】")
            append(numbered)
        }
    }

    private fun buildNumberedRules(rules: List<AiCustomRule>): String {
        val activeContents = rules
            .asSequence()
            .filter { it.enabled }
            .map { AiCustomRulesConfig.sanitizeContent(it.content) }
            .filter { it.isNotEmpty() }
            .take(AiCustomRulesConfig.MAX_RULES)
            .toList()
        if (activeContents.isEmpty()) return ""
        return activeContents.mapIndexed { index, text -> "${index + 1}. $text" }
            .joinToString("\n")
    }
}
