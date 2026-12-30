package org.fossify.messages.filtering

import android.content.Context
import org.fossify.commons.extensions.baseConfig
import org.fossify.commons.extensions.getMyContactsCursor
import org.fossify.commons.extensions.isNumberBlocked
import org.fossify.commons.helpers.ContactLookupResult
import org.fossify.commons.helpers.SimpleContactsHelper
import org.fossify.messages.extensions.config
import org.fossify.messages.extensions.getTwoWayThreadIds
import org.fossify.messages.extensions.loadUserFeedbackMaps
import org.fossify.messages.helpers.ReceiverUtils.isMessageFilteredOut

sealed class IncomingFilterDecision {
    data class Otp(val code: String, val confidence: Int) : IncomingFilterDecision()
    data class Spam(val reason: String) : IncomingFilterDecision()
    data object Normal : IncomingFilterDecision()
}

object SpamFilterService {
    fun evaluateIncoming(
        context: Context,
        address: String,
        body: String,
        threadId: Long,
        twoWayThreadIds: Set<Long>? = null,
        feedbackMaps: Pair<Map<String, String>, Map<String, String>>? = null,
        allowOtpDetection: Boolean = true,
        knownContactOverride: Boolean? = null
    ): IncomingFilterDecision {
        val bundle = RuleRepository.getActiveBundle(context)

        val otpDecision = if (allowOtpDetection && context.config.enableOtpRecognition && body.isNotBlank()) {
            OtpDetector(bundle.otpRules).detect(body)?.let { IncomingFilterDecision.Otp(it.code, it.confidence) }
        } else {
            null
        }
        if (otpDecision != null) return otpDecision

        val isKnownContact = knownContactOverride ?: isKnownContact(context, address)
        val hardBlockReason = checkHardBlockReason(context, address, body, isKnownContact)
        if (hardBlockReason != null) return IncomingFilterDecision.Spam(hardBlockReason)

        if (!context.config.enableSpamFilter || body.isBlank()) return IncomingFilterDecision.Normal

        return evaluateSpamRules(
            context = context,
            address = address,
            body = body,
            threadId = threadId,
            isKnownContact = isKnownContact,
            rules = bundle.spamRules,
            twoWayThreadIds = twoWayThreadIds,
            feedbackMaps = feedbackMaps
        )
    }

    private fun checkHardBlockReason(
        context: Context,
        address: String,
        body: String,
        isKnownContact: Boolean
    ): String? = when {
        context.isNumberBlocked(address) -> "黑名单号码"
        body.isNotBlank() && isMessageFilteredOut(context, body) -> "自定义屏蔽词"
        context.baseConfig.blockUnknownNumbers && !isKnownContact -> "陌生号码拦截"
        else -> null
    }

    private fun evaluateSpamRules(
        context: Context,
        address: String,
        body: String,
        threadId: Long,
        isKnownContact: Boolean,
        rules: CompiledSpamRules,
        twoWayThreadIds: Set<Long>?,
        feedbackMaps: Pair<Map<String, String>, Map<String, String>>?
    ): IncomingFilterDecision {
        val (userSignatures, userAddresses) = feedbackMaps ?: context.loadUserFeedbackMaps()
        val normalizedAddress = SpamClassifier.normalizeAddress(address)
        val signature = SpamClassifier.extractSignature(body)
        val hasExplicitSpamOverride =
            userSignatures[signature] == SpamClassifier.USER_LABEL_SPAM ||
                userAddresses[normalizedAddress] == SpamClassifier.USER_LABEL_SPAM

        if (!hasExplicitSpamOverride) {
            val twoWayIds = twoWayThreadIds ?: context.getTwoWayThreadIds()
            if (isKnownContact || threadId in twoWayIds) {
                return IncomingFilterDecision.Normal
            }
        }

        val verdict = SpamClassifier.classify(
            address = address,
            body = body,
            rules = rules,
            userSignatures = userSignatures,
            userAddresses = userAddresses
        )
        return if (verdict.isSpam) {
            IncomingFilterDecision.Spam(verdict.formattedReason().ifBlank { "垃圾特征评分:${verdict.score}" })
        } else {
            IncomingFilterDecision.Normal
        }
    }

    fun isKnownContact(context: Context, address: String): Boolean {
        return runCatching {
            context.getMyContactsCursor(favoritesOnly = false, withPhoneNumbersOnly = true).use { cursor ->
                SimpleContactsHelper(context).existsSync(address, cursor) != ContactLookupResult.NotFound
            }
        }.getOrDefault(false)
    }
}
