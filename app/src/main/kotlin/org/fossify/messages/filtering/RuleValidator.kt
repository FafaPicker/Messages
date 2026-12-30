package org.fossify.messages.filtering

import kotlinx.serialization.json.Json

object RuleValidator {
    private const val MAX_PATTERN_LENGTH = 400
    private const val MIN_OTP_SCORE = 40
    private const val MAX_OTP_SCORE = 150
    private const val MIN_SPAM_THRESHOLD = 30
    private const val MAX_SPAM_THRESHOLD = 150

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun parseAndCompile(rawJson: String): CompiledRuleBundle? {
        val bundle = runCatching {
            json.decodeFromString(SmsRuleBundle.serializer(), rawJson)
        }.getOrNull()
        return bundle?.let(::compile)
    }

    fun compile(bundle: SmsRuleBundle): CompiledRuleBundle? {
        if (bundle.version < 1) return null
        if (bundle.otpRules.minimumScore !in MIN_OTP_SCORE..MAX_OTP_SCORE) return null
        if (bundle.otpRules.ambiguityMargin < 0) return null
        if (bundle.spamRules.spamThreshold !in MIN_SPAM_THRESHOLD..MAX_SPAM_THRESHOLD) return null

        val otpRules = compileOtpRules(bundle.otpRules) ?: return null
        val spamRules = compileSpamRules(bundle.spamRules) ?: return null

        return CompiledRuleBundle(
            version = bundle.version,
            updatedAt = bundle.updatedAt,
            otpRules = otpRules,
            spamRules = spamRules
        )
    }

    private fun compileOtpRules(config: OtpRuleConfig): CompiledOtpRules? {
        val cues = compileList(config.cuePatterns) ?: return null
        if (cues.isEmpty()) return null
        val security = compileList(config.securityPatterns) ?: return null
        val auth = compileList(config.authActionPatterns) ?: return null
        val expiry = compileList(config.expiryPatterns) ?: return null
        val entry = compileList(config.entryPatterns) ?: return null
        val negative = compileList(config.negativePatterns) ?: return null

        return CompiledOtpRules(
            minimumScore = config.minimumScore,
            ambiguityMargin = config.ambiguityMargin,
            cuePatterns = cues,
            securityPatterns = security,
            authActionPatterns = auth,
            expiryPatterns = expiry,
            entryPatterns = entry,
            negativePatterns = negative,
            ignoredWords = config.ignoredWords.mapNotNull { it.trim().takeIf(String::isNotEmpty)?.uppercase() }.toSet()
        )
    }

    private fun compileSpamRules(config: SpamRuleConfig): CompiledSpamRules? {
        val sender = compileList(config.senderPatterns) ?: return null
        val unsubscribe = compileList(config.unsubscribePatterns) ?: return null
        val content = compileList(config.contentPatterns) ?: return null
        val transactional = compileList(config.transactionalPatterns) ?: return null

        return CompiledSpamRules(
            spamThreshold = config.spamThreshold,
            blockedSignatures = config.blockedSignatures.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toSet(),
            trustedSignatures = config.trustedSignatures.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toSet(),
            senderPatterns = sender,
            unsubscribePatterns = unsubscribe,
            contentPatterns = content,
            transactionalPatterns = transactional
        )
    }

    private fun compileList(patterns: List<WeightedPattern>): List<CompiledWeightedPattern>? {
        val compiled = ArrayList<CompiledWeightedPattern>(patterns.size)
        for (item in patterns) {
            if (item.pattern.isBlank() || item.pattern.length > MAX_PATTERN_LENGTH) return null
            if (hasNestedQuantifier(item.pattern)) return null
            val regex = runCatching { Regex(item.pattern, RegexOption.IGNORE_CASE) }.getOrNull() ?: return null
            compiled.add(CompiledWeightedPattern(regex = regex, weight = item.weight, label = item.label))
        }
        return compiled
    }

    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth")
    internal fun hasNestedQuantifier(pattern: String): Boolean {
        val groupStack = ArrayDeque<Boolean>()
        var inCharClass = false
        var idx = 0
        var detected = false
        while (idx < pattern.length && !detected) {
            val ch = pattern[idx]
            when {
                ch == '\\' -> idx += 2
                inCharClass -> {
                    if (ch == ']') inCharClass = false
                    idx++
                }
                ch == '[' -> {
                    inCharClass = true
                    idx++
                }
                ch == '(' -> {
                    groupStack.addLast(false)
                    idx++
                }
                ch == ')' -> {
                    val innerRepeats = if (groupStack.isNotEmpty()) groupStack.removeLast() else false
                    val (outerRepeats, nextIdx) = parseRepeatingQuantifier(pattern, idx + 1)
                    if (innerRepeats && outerRepeats) {
                        detected = true
                    } else if ((innerRepeats || outerRepeats) && groupStack.isNotEmpty()) {
                        groupStack.removeLast()
                        groupStack.addLast(true)
                    }
                    idx = if (outerRepeats) nextIdx else idx + 1
                }
                else -> {
                    val (repeats, nextIdx) = parseRepeatingQuantifier(pattern, idx)
                    if (repeats) {
                        if (groupStack.isNotEmpty()) {
                            groupStack.removeLast()
                            groupStack.addLast(true)
                        }
                        idx = nextIdx
                    } else {
                        idx++
                    }
                }
            }
        }
        return detected
    }

    private fun parseRepeatingQuantifier(pattern: String, index: Int): Pair<Boolean, Int> {
        if (index >= pattern.length) return false to index
        return when (pattern[index]) {
            '+', '*' -> true to skipQuantifierModifier(pattern, index + 1)
            '{' -> parseBraceQuantifier(pattern, index)
            else -> false to index
        }
    }

    private fun parseBraceQuantifier(pattern: String, index: Int): Pair<Boolean, Int> {
        val close = pattern.indexOf('}', index + 1)
        if (close <= index + 1) return false to index
        val parts = pattern.substring(index + 1, close).split(',')
        val repeats = isRepeatingBraceSpec(parts) ?: return false to index
        return repeats to skipQuantifierModifier(pattern, close + 1)
    }

    private fun isRepeatingBraceSpec(parts: List<String>): Boolean? {
        val minCount = parts.getOrNull(0)?.toIntOrNull() ?: return null
        return when (parts.size) {
            1 -> minCount > 1
            2 -> if (parts[1].isEmpty()) true else parts[1].toIntOrNull()?.let { it > 1 }
            else -> null
        }
    }

    private fun skipQuantifierModifier(pattern: String, index: Int): Int =
        if (index < pattern.length && (pattern[index] == '?' || pattern[index] == '+')) index + 1 else index
}
