@file:Suppress("MagicNumber")
package org.fossify.messages.filtering

data class SpamVerdict(
    val isSpam: Boolean,
    val score: Int,
    val reasons: List<String>
) {
    fun formattedReason(): String = reasons.distinct().joinToString("、")
}

object SpamClassifier {
    private const val BLOCKED_SIGNATURE_WEIGHT = 80
    private const val TRUSTED_SIGNATURE_NO_UNSUB_WEIGHT = -80
    private const val TRUSTED_SIGNATURE_WITH_UNSUB_WEIGHT = -45
    private const val USER_OVERRIDE_SPAM_SCORE = 100
    private const val USER_OVERRIDE_HAM_SCORE = -100

    private val leadingSignatureRegex = Regex("""^\s*(【[^】]{1,20}】)""")
    private val trailingSignatureRegex = Regex("""(【[^】]{1,20}】)\s*$""")
    private val anySignatureRegex = Regex("""(【[^】]{1,20}】)""")
    private val nonDigitKeepPlusRegex = Regex("""[^\d+]""")

    fun extractSignature(body: String): String {
        leadingSignatureRegex.find(body)?.groupValues?.get(1)?.let { return it }
        trailingSignatureRegex.find(body)?.groupValues?.get(1)?.let { return it }
        return anySignatureRegex.find(body)?.groupValues?.get(1).orEmpty()
    }

    fun normalizeAddress(address: String): String =
        nonDigitKeepPlusRegex.replace(address.trim(), "")

    fun classify(
        address: String,
        body: String,
        rules: CompiledSpamRules,
        userSignatures: Map<String, String> = emptyMap(),
        userAddresses: Map<String, String> = emptyMap()
    ): SpamVerdict {
        val normalizedAddress = normalizeAddress(address)
        val signature = extractSignature(body)

        checkUserOverride(normalizedAddress, signature, userSignatures, userAddresses)?.let { return it }

        var score = 0
        val reasons = ArrayList<String>()

        if (signature.isNotEmpty() && signature in rules.blockedSignatures) {
            score += BLOCKED_SIGNATURE_WEIGHT
            reasons.add("黑名单签名:$signature")
        }

        val senderHits = rules.senderPatterns.filter { it.regex.containsMatchIn(normalizedAddress) }
        val unsubscribeHits = rules.unsubscribePatterns.filter { it.regex.containsMatchIn(body) }
        val contentHits = rules.contentPatterns.filter { it.regex.containsMatchIn(body) }
        val transactionalHits = rules.transactionalPatterns.filter { it.regex.containsMatchIn(body) }

        senderHits.forEach {
            score += it.weight
            reasons.add(it.label.ifBlank { "可疑号段" })
        }
        unsubscribeHits.forEach {
            score += it.weight
            reasons.add(it.label.ifBlank { "退订指令" })
        }
        contentHits.forEach {
            score += it.weight
            reasons.add(it.label.ifBlank { "营销特征" })
        }
        transactionalHits.forEach {
            score += it.weight
        }

        if (signature.isNotEmpty() && signature in rules.trustedSignatures) {
            score += if (unsubscribeHits.isEmpty()) {
                TRUSTED_SIGNATURE_NO_UNSUB_WEIGHT
            } else {
                TRUSTED_SIGNATURE_WITH_UNSUB_WEIGHT
            }
        }

        return SpamVerdict(
            isSpam = score >= rules.spamThreshold,
            score = score,
            reasons = reasons.distinct()
        )
    }

    private fun checkUserOverride(
        normalizedAddress: String,
        signature: String,
        userSignatures: Map<String, String>,
        userAddresses: Map<String, String>
    ): SpamVerdict? {
        val sigLabel = if (signature.isNotEmpty()) userSignatures[signature] else null
        val addrLabel = if (normalizedAddress.isNotEmpty()) userAddresses[normalizedAddress] else null

        val effectiveLabel = sigLabel ?: addrLabel ?: return null
        val reasonTarget = if (sigLabel != null) signature else normalizedAddress
        return if (effectiveLabel == USER_LABEL_HAM) {
            SpamVerdict(isSpam = false, score = USER_OVERRIDE_HAM_SCORE, reasons = listOf("手动白名单:$reasonTarget"))
        } else {
            SpamVerdict(isSpam = true, score = USER_OVERRIDE_SPAM_SCORE, reasons = listOf("手动标记特征:$reasonTarget"))
        }
    }

    const val USER_LABEL_SPAM = "SPAM"
    const val USER_LABEL_HAM = "HAM"
}
