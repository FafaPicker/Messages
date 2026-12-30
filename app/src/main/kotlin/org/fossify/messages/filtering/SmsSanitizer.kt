@file:Suppress("MagicNumber")
package org.fossify.messages.filtering

object SmsSanitizer {
    private const val PLACEHOLDER_PREFIX = "\uE000"
    private const val PLACEHOLDER_SUFFIX = "\uE001"
    private const val FIXED_AMOUNT = "88.88"
    private const val FIXED_PERCENT = "0.00"

    private val shortChannelRegex = Regex("""^(?:106|95|100|123)\d+$""")
    private val internationalRegex = Regex("""^(\+\d{1,3})(\d+)$""")
    private val emailRegex = Regex("""[A-Za-z0-9._%+\-]+@([A-Za-z0-9.\-]+\.[A-Za-z]{2,})""")
    private val urlRegex = Regex("""https?://([^/\s?#，。；！？、】）》”’]+)([^\s，。；！？、】）》”’]*)""")
    private val bareUrlRegex = Regex(
        """(?<![A-Za-z0-9@./:])((?:[A-Za-z0-9\-]+\.)+(?:cn|com|net|org|im|so|cc|io|me|tv|top|vip))""" +
            """(/[^\s，。；！？、】）》”’]+)"""
    )
    private val prefixAmountRegex = Regex(
        """([¥￥$€£]|RMB|CNY|USD|EUR|GBP)\s*\d[\d,]*(?:\.\d+)?""",
        RegexOption.IGNORE_CASE
    )
    private val suffixAmountRegex = Regex(
        """\d[\d,]*(?:\.\d+)?(?=\s*(?:亿元|万元|元|万|RMB|CNY|USD|EUR|GBP))""",
        RegexOption.IGNORE_CASE
    )
    private val percentRegex = Regex("""\d+(?:\.\d+)?(?=\s*%)""")
    private val fullDateZhRegex = Regex("""(?:19|20)\d{2}年\d{1,2}月\d{1,2}日""")
    private val fullDateSepRegex = Regex("""(?:19|20)\d{2}([-/])\d{1,2}\1\d{1,2}""")
    private val shortDateZhRegex = Regex("""\d{1,2}月\d{1,2}日""")
    private val timeRegex = Regex("""(?<!\d)\d{1,2}:\d{2}(?::\d{2})?(?!\d)""")
    private val plateRegex = Regex(
        """[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼][A-Z][·•\-]?\s*[A-HJ-NP-Z0-9]{5,6}"""
    )
    private val honorificWithPrefixRegex = Regex(
        """(尊敬的|亲爱的|收件人|用户|客户)\s*([\u4e00-\u9fa5]{1,3})\s*(先生|女士|小姐)"""
    )
    private val honorificStandaloneRegex = Regex(
        """(?<=】|，|,|。|^)\s*([\u4e00-\u9fa5]{1,3})\s*(先生|女士|小姐)(?=[，,：:！!。\s])"""
    )
    private val labeledNameRegex = Regex(
        """(收件人|寄件人|姓名|持卡人|乘车人|旅客|患者|就诊人)(\s*[：:]\s*)([\u4e00-\u9fa5]{2,4})"""
    )
    private val signatureRegex = Regex("""【[^】]{1,20}】""")
    private val unsubscribeAnchorRegex = Regex(
        """(?:回\s*复?\s*[A-Za-z0-9]{1,6}\s*(?:退\s*订|拒\s*收)|""" +
            """(?:拒\s*收|退\s*订)[^。！!，,]{0,8}(?:回\s*复?|发\s*送?)\s*[A-Za-z0-9]{1,6})"""
    )
    private val acronymAnchorRegex = Regex(
        """(?<![A-Za-z0-9])(?:APP|VIP|SVIP|OTP|PIN|SIM|ETC|ATM|POS|SMS|MMS|WIFI|5G|4G)(?![A-Za-z0-9])"""
    )
    private val hyphenCodeRegex = Regex("""(?<![A-Za-z0-9])[A-Za-z0-9]+(?:-[A-Za-z0-9]+)+(?![A-Za-z0-9])""")
    private val spacedDigitsRegex = Regex("""(?<!\d)(?:\d{2,4}(?:[ \t]+\d{2,4}){1,3}|(?:\d[ \t]+){3,7}\d)(?!\d)""")
    private val tokenCodeRegex = Regex("""(?<![A-Za-z0-9])[A-Za-z0-9]{4,}(?![A-Za-z0-9])""")

    private val nonNameWords = setOf("各位", "尊敬", "亲爱", "新老", "广大", "尊敬的", "亲爱的", "某")

    fun sanitizeSender(address: String): String {
        val cleaned = address.trim().replace(" ", "").replace("-", "")
        if (cleaned.isEmpty()) return ""

        if (shortChannelRegex.matches(cleaned)) {
            return if (cleaned.length <= 6) {
                cleaned
            } else {
                cleaned.take(6) + "*".repeat(cleaned.length - 6)
            }
        }

        internationalRegex.matchEntire(cleaned)?.let { match ->
            val countryCode = match.groupValues[1]
            val rest = match.groupValues[2]
            return countryCode + "*".repeat(rest.length)
        }

        return if (cleaned.all(Char::isDigit) && cleaned.length >= 7) {
            cleaned.take(3) + "*".repeat(cleaned.length - 3)
        } else {
            cleaned.map { if (it.isDigit()) '*' else it }.joinToString("")
        }
    }

    fun sanitizeBody(body: String): String {
        if (body.isBlank()) return ""

        val anchors = ArrayList<String>()
        fun stash(value: String): String {
            val token = "$PLACEHOLDER_PREFIX${anchors.size}$PLACEHOLDER_SUFFIX"
            anchors.add(value)
            return token
        }

        // Step 2: preserve email/URL domain while masking email local-parts and URL paths/queries.
        var result = emailRegex.replace(body) { match ->
            stash("***@${match.groupValues[1]}")
        }
        result = urlRegex.replace(result) { match ->
            val schemeEnd = match.value.indexOf("://") + 3
            val host = match.groupValues[1]
            val scheme = match.value.substring(0, schemeEnd)
            val rest = match.groupValues[2]
            stash(scheme + host + shapeMask(rest))
        }
        result = bareUrlRegex.replace(result) { match ->
            val host = match.groupValues[1]
            val rest = match.groupValues[2]
            stash(host + shapeMask(rest))
        }

        // Step 3: normalize monetary amounts and percentages to fixed templates to hide balances and credit limits.
        result = prefixAmountRegex.replace(result) { match ->
            "${match.groupValues[1]}$FIXED_AMOUNT"
        }
        result = suffixAmountRegex.replace(result, FIXED_AMOUNT)
        result = percentRegex.replace(result, FIXED_PERCENT)

        // Step 4: normalize dates, times, license plates, and Chinese personal names.
        // Stash normalized dates so Step 6 preserves the "2000" marker instead of masking it to "0000".
        result = fullDateZhRegex.replace(result) { stash("2000年01月01日") }
        result = fullDateSepRegex.replace(result) { match ->
            val sep = match.groupValues[1]
            stash("2000${sep}01${sep}01")
        }
        result = shortDateZhRegex.replace(result, "01月01日")
        result = timeRegex.replace(result) { match ->
            if (match.value.count { it == ':' } == 2) "00:00:00" else "00:00"
        }
        result = plateRegex.replace(result, "某A·00000")
        result = honorificWithPrefixRegex.replace(result) { match ->
            "${match.groupValues[1]}某${match.groupValues[3]}"
        }
        result = honorificStandaloneRegex.replace(result) { match ->
            val candidate = match.groupValues[1]
            if (candidate in nonNameWords) match.value else "某${match.groupValues[2]}"
        }
        result = labeledNameRegex.replace(result) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}某"
        }

        // Step 5: protect signatures, unsubscribe tokens, and standard acronyms before Step 6.
        result = signatureRegex.replace(result) { stash(it.value) }
        result = unsubscribeAnchorRegex.replace(result) { stash(it.value) }
        result = acronymAnchorRegex.replace(result) { stash(it.value) }

        // Step 6: shape-mask remaining >= 4 char digit/alphanumeric tokens, spaced digit codes, and hyphenated codes.
        result = hyphenCodeRegex.replace(result) { match ->
            if (match.value.any(Char::isDigit)) shapeMask(match.value) else match.value
        }
        result = spacedDigitsRegex.replace(result) { match ->
            shapeMask(match.value)
        }
        result = tokenCodeRegex.replace(result) { match ->
            if (match.value.any(Char::isDigit)) shapeMask(match.value) else match.value
        }

        for (index in anchors.indices) {
            result = result.replace("$PLACEHOLDER_PREFIX$index$PLACEHOLDER_SUFFIX", anchors[index])
        }
        return result
    }

    private fun shapeMask(value: String): String = buildString(value.length) {
        for (ch in value) {
            append(
                when {
                    ch in '0'..'9' -> '0'
                    ch in 'A'..'Z' -> 'A'
                    ch in 'a'..'z' -> 'a'
                    else -> ch
                }
            )
        }
    }
}
