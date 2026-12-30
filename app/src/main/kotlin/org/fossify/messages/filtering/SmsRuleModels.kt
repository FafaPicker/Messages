package org.fossify.messages.filtering

import kotlinx.serialization.Serializable

@Serializable
data class WeightedPattern(
    val pattern: String,
    val weight: Int,
    val label: String = ""
)

@Serializable
data class OtpRuleConfig(
    val minimumScore: Int = DEFAULT_OTP_MIN_SCORE,
    val ambiguityMargin: Int = DEFAULT_OTP_AMBIGUITY_MARGIN,
    val cuePatterns: List<WeightedPattern>,
    val securityPatterns: List<WeightedPattern> = emptyList(),
    val authActionPatterns: List<WeightedPattern> = emptyList(),
    val expiryPatterns: List<WeightedPattern> = emptyList(),
    val entryPatterns: List<WeightedPattern> = emptyList(),
    val negativePatterns: List<WeightedPattern> = emptyList(),
    val ignoredWords: Set<String> = emptySet()
)

@Serializable
data class SpamRuleConfig(
    val spamThreshold: Int = DEFAULT_SPAM_THRESHOLD,
    val blockedSignatures: Set<String> = emptySet(),
    val trustedSignatures: Set<String> = emptySet(),
    val senderPatterns: List<WeightedPattern> = emptyList(),
    val unsubscribePatterns: List<WeightedPattern> = emptyList(),
    val contentPatterns: List<WeightedPattern> = emptyList(),
    val transactionalPatterns: List<WeightedPattern> = emptyList()
)

@Serializable
data class SmsRuleBundle(
    val version: Int,
    val updatedAt: String = "",
    val otpRules: OtpRuleConfig,
    val spamRules: SpamRuleConfig
)

@Serializable
data class SanitizedSmsSample(
    val messageId: Long,
    val senderMasked: String,
    val signature: String,
    val bodyMasked: String,
    val dateMs: Long,
    val currentLabel: String,
    val userLabel: String? = null
)

@Serializable
data class RuleSyncRequest(
    val clientRuleVersion: Int,
    val samples: List<SanitizedSmsSample>
)

@Serializable
data class RuleSyncResponse(
    val ok: Boolean,
    val ruleVersion: Int,
    val updated: Boolean = false,
    val bundle: SmsRuleBundle? = null
)

enum class MessageCategory(val value: String) {
    SPAM("SPAM"),
    USED_OTP("USED_OTP")
}

data class CompiledWeightedPattern(
    val regex: Regex,
    val weight: Int,
    val label: String
)

data class CompiledOtpRules(
    val minimumScore: Int,
    val ambiguityMargin: Int,
    val cuePatterns: List<CompiledWeightedPattern>,
    val securityPatterns: List<CompiledWeightedPattern>,
    val authActionPatterns: List<CompiledWeightedPattern>,
    val expiryPatterns: List<CompiledWeightedPattern>,
    val entryPatterns: List<CompiledWeightedPattern>,
    val negativePatterns: List<CompiledWeightedPattern>,
    val ignoredWords: Set<String>
)

data class CompiledSpamRules(
    val spamThreshold: Int,
    val blockedSignatures: Set<String>,
    val trustedSignatures: Set<String>,
    val senderPatterns: List<CompiledWeightedPattern>,
    val unsubscribePatterns: List<CompiledWeightedPattern>,
    val contentPatterns: List<CompiledWeightedPattern>,
    val transactionalPatterns: List<CompiledWeightedPattern>
)

data class CompiledRuleBundle(
    val version: Int,
    val updatedAt: String,
    val otpRules: CompiledOtpRules,
    val spamRules: CompiledSpamRules
)

const val DEFAULT_OTP_MIN_SCORE = 75
const val DEFAULT_OTP_AMBIGUITY_MARGIN = 12
const val DEFAULT_SPAM_THRESHOLD = 60
