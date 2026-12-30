package org.fossify.messages.filtering

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Calendar

class FilteringCoreTest {
    private val defaultBundle: CompiledRuleBundle by lazy {
        val candidates = listOf(
            File("src/main/assets/default_rule_bundle.json"),
            File("app/src/main/assets/default_rule_bundle.json")
        )
        val assetFile = candidates.firstOrNull { it.exists() }
            ?: error("default_rule_bundle.json not found from ${File(".").absolutePath}")
        requireNotNull(RuleValidator.parseAndCompile(assetFile.readText(Charsets.UTF_8))) {
            "Bundled default_rule_bundle.json failed to compile"
        }
    }

    private val otpDetector by lazy { OtpDetector(defaultBundle.otpRules) }

    @Test
    fun defaultRuleBundleCompilesCleanly() {
        assertTrue(defaultBundle.version >= 1)
        assertTrue(defaultBundle.otpRules.cuePatterns.isNotEmpty())
        assertTrue(defaultBundle.spamRules.unsubscribePatterns.isNotEmpty())
    }

    @Test
    fun ruleValidatorRejectsMalformedJson() {
        assertNull(RuleValidator.parseAndCompile("{not-valid-json"))
    }

    @Test
    fun ruleValidatorRejectsNestedQuantifierRegex() {
        val dangerousPatterns = listOf(
            "(a+)+b",
            "((ab)+)+",
            "(a+){2,}",
            "([a-z]{1,20})+",
            "(?:foo|(?:bar)+)+",
            "([)+]+)+"
        )
        for (pattern in dangerousPatterns) {
            val escaped = pattern.replace("\\", "\\\\")
            val dangerous = """
                {
                  "version": 2,
                  "otpRules": {
                    "minimumScore": 75,
                    "ambiguityMargin": 12,
                    "cuePatterns": [{"pattern": "$escaped", "weight": 100}]
                  },
                  "spamRules": {
                    "spamThreshold": 60
                  }
                }
            """.trimIndent()
            assertNull("Expected rejection for $pattern", RuleValidator.parseAndCompile(dangerous))
        }

        val negativeMargin = """
            {
              "version": 2,
              "otpRules": {
                "minimumScore": 75,
                "ambiguityMargin": -1,
                "cuePatterns": [{"pattern": "验证码", "weight": 100}]
              },
              "spamRules": {
                "spamThreshold": 60
              }
            }
        """.trimIndent()
        assertNull(RuleValidator.parseAndCompile(negativeMargin))
    }

    @Test
    fun ruleValidatorRejectsEmptyOtpCues() {
        val emptyCues = """
            {
              "version": 2,
              "otpRules": {
                "minimumScore": 75,
                "ambiguityMargin": 12,
                "cuePatterns": []
              },
              "spamRules": {
                "spamThreshold": 60
              }
            }
        """.trimIndent()
        assertNull(RuleValidator.parseAndCompile(emptyCues))
    }

    @Test
    fun otpExtractsSixDigitChineseCode() {
        val body = "【支付宝】您的验证码是839204，5分钟内有效，请勿向他人泄露。"
        assertEquals("839204", otpDetector.detect(body)?.code)
    }

    @Test
    fun otpExtractsHyphenatedAlphanumericCode() {
        val body = "Your Google verification code is G-749201. Do not share this code."
        assertEquals("G749201", otpDetector.detect(body)?.code)
    }

    @Test
    fun otpWithMarketingTailStillDetected() {
        val body = "【招商银行】验证码 839204，用于登录网银，请勿泄露。年末特惠活动戳 https://t.cn/Ab12Cd 参与，回TD退订"
        val detection = otpDetector.detect(body)
        assertNotNull(detection)
        assertEquals("839204", detection?.code)
    }

    @Test
    fun otpRejectsParcelPickupCode() {
        val body = "【菜鸟驿站】凭取件码5-2-3018到A栋货架领取快递。"
        assertNull(otpDetector.detect(body))
    }

    @Test
    fun otpRejectsBankAmountAndCardTail() {
        val body = "【招商银行】您尾号6521的信用卡消费128,500.00元，当前可用余额56,000.00元。"
        assertNull(otpDetector.detect(body))
    }

    @Test
    fun otpRejectsOrderNumber() {
        val body = "【京东】您的订单号298374651029已发货，预计明日送达。"
        assertNull(otpDetector.detect(body))
    }

    @Test
    fun spamCatches1069UnsubscribePromo() {
        val body = "【某商城】年中大促全场5折起，领券立减，点 c.tb.cn/h.5xK9aB 抢购，回TD退订"
        val verdict = SpamClassifier.classify("1069012345678", body, defaultBundle.spamRules)
        assertTrue(verdict.isSpam)
        assertTrue(verdict.reasons.isNotEmpty())
    }

    @Test
    fun spamCatchesLoanCreditWithShortlink() {
        val body = "【度小满】张伟先生，您的专属额度 158,000 元已批，日息0.02%，点 https://dwz.cn/7Kp9Xm 领，拒收请回复R"
        val verdict = SpamClassifier.classify("1068123456", body, defaultBundle.spamRules)
        assertTrue(verdict.isSpam)
    }

    @Test
    fun spamRespectsUserBlockedSignatureEvenOnShortMessage() {
        val body = "【烦人推广】你好，这边有专属方案了解一下吗？"
        val verdict = SpamClassifier.classify(
            address = "106900011223",
            body = body,
            rules = defaultBundle.spamRules,
            userSignatures = mapOf("【烦人推广】" to SpamClassifier.USER_LABEL_SPAM)
        )
        assertTrue(verdict.isSpam)
    }

    @Test
    fun spamSparesNormalBankTransaction() {
        val body = "【招商银行】您尾号6521卡于12月26日消费128.00元，当前可用余额3500.00元。"
        val verdict = SpamClassifier.classify("95555", body, defaultBundle.spamRules)
        assertFalse(verdict.isSpam)
    }

    @Test
    fun spamSparesTrainTicketAndPickupNotices() {
        val trainBody = "【铁路12306】您已购12月26日G12次车票，检票口B12，请提前进站乘车。"
        val pickupBody = "【菜鸟驿站】您的包裹已到达丰巢快递柜，请凭取件码5-2-3018及时取件。"
        assertFalse(SpamClassifier.classify("12306", trainBody, defaultBundle.spamRules).isSpam)
        assertFalse(SpamClassifier.classify("106912340000", pickupBody, defaultBundle.spamRules).isSpam)
    }

    @Test
    fun spamRespectsUserHamOverride() {
        val body = "【我的订阅】本月会员活动上线，点击 https://t.cn/AbCdEf 查看，回TD退订"
        val verdict = SpamClassifier.classify(
            address = "106988887777",
            body = body,
            rules = defaultBundle.spamRules,
            userSignatures = mapOf("【我的订阅】" to SpamClassifier.USER_LABEL_HAM)
        )
        assertFalse(verdict.isSpam)
    }

    @Test
    fun sanitizerMasksBankOtpAndUrlPreservingSignatureAndDomain() {
        val sender = SmsSanitizer.sanitizeSender("10690123998877")
        assertEquals("106901********", sender)
        assertEquals("95555", SmsSanitizer.sanitizeSender("95555"))
        assertEquals("138********", SmsSanitizer.sanitizeSender("13812345678"))
        assertEquals("+447*********", SmsSanitizer.sanitizeSender("+447911123456"))

        val body = "【招商银行】验证码 839204，用于尾号 6521 卡支付 128,500.00 元。戳 https://t.cmbchina.com/aF92kL 抽免单"
        val masked = SmsSanitizer.sanitizeBody(body)
        assertEquals(
            "【招商银行】验证码 000000，用于尾号 0000 卡支付 88.88 元。戳 https://t.cmbchina.com/aA00aA 抽免单",
            masked
        )
    }

    @Test
    fun sanitizerMasksLoanNameAmountPercentAndKeepsUnsubscribeAnchor() {
        val body = "【度小满】张伟先生，您的专属额度 158,000 元已批，日息0.02%，点 https://dwz.cn/7Kp9Xm 领，拒收请回复R"
        val masked = SmsSanitizer.sanitizeBody(body)
        assertEquals(
            "【度小满】某先生，您的专属额度 88.88 元已批，日息0.00%，点 https://dwz.cn/0Aa0Aa 领，拒收请回复R",
            masked
        )
        assertTrue(SmsSanitizer.sanitizeBody("尊敬的李明女士，沪A·12345于2026年12月26日 15:30到期").contains("尊敬的某女士"))
        assertTrue(SmsSanitizer.sanitizeBody("尊敬的李明女士，沪A·12345于2026年12月26日 15:30到期").contains("某A·00000"))
        assertTrue(SmsSanitizer.sanitizeBody("尊敬的李明女士，沪A·12345于2026年12月26日 15:30到期").contains("2000年01月01日 00:00"))
    }

    @Test
    fun sanitizerMasksEmailBareShortlinkLabeledNameAndSpacedOtp() {
        val emailAndShortlink = "账单已发至 junyang.dev@gmail.com，详情访问 t.cn/AbCdEf 查看，收件人：王小明"
        val sanitized = SmsSanitizer.sanitizeBody(emailAndShortlink)
        assertFalse(sanitized.contains("junyang"))
        assertTrue(sanitized.contains("***@gmail.com"))
        assertTrue(sanitized.contains("t.cn/AaAaAa"))
        assertTrue(sanitized.contains("收件人：某"))

        val spacedOtp = "【测试】您的验证码为 839 204，请勿泄露"
        assertEquals("【测试】您的验证码为 000 000，请勿泄露", SmsSanitizer.sanitizeBody(spacedOtp))
    }

    @Test
    fun ruleSyncUrlEnforcesHttpsExceptLoopback() {
        assertTrue(RuleSyncClient.isAllowedSyncUrl("https://sms.home.arpa"))
        assertTrue(RuleSyncClient.isAllowedSyncUrl("https://192.168.31.134:8443"))
        assertTrue(RuleSyncClient.isAllowedSyncUrl("http://127.0.0.1:7895"))
        assertTrue(RuleSyncClient.isAllowedSyncUrl("http://localhost:7895"))

        assertFalse(RuleSyncClient.isAllowedSyncUrl(""))
        assertFalse(RuleSyncClient.isAllowedSyncUrl("http://sms.home.arpa"))
        assertFalse(RuleSyncClient.isAllowedSyncUrl("http://192.168.31.134:7895"))
        assertFalse(RuleSyncClient.isAllowedSyncUrl("ftp://sms.home.arpa"))
        assertFalse(RuleSyncClient.isAllowedSyncUrl("https://user:secret@sms.home.arpa"))
    }

    @Test
    fun ruleSyncSchedulerChainsUploadAndPullWindowsInSameNight() {
        fun calAt(hour: Int, minute: Int, second: Int = 0): Calendar =
            Calendar.getInstance().apply {
                set(2026, Calendar.DECEMBER, 29, hour, minute, second)
                set(Calendar.MILLISECOND, 0)
            }

        // 22:30 -> next 02:15 (3h 45m = 13,500s)
        assertEquals(13_500_000L, RuleSyncScheduler.millisUntilNextSyncWindow(calAt(22, 30)))
        // 02:15:05 (after upload completes) -> same morning 04:00 (1h 44m 55s = 6,295s)
        assertEquals(6_295_000L, RuleSyncScheduler.millisUntilNextSyncWindow(calAt(2, 15, 5)))
        // 02:14:40 (early wakeup < 60s before 02:15) -> advances to 04:00 instead of double-firing
        assertEquals(6_320_000L, RuleSyncScheduler.millisUntilNextSyncWindow(calAt(2, 14, 40)))
        // 04:00:10 (after pull completes) -> next day 02:15 (22h 14m 50s = 80,090s)
        assertEquals(80_090_000L, RuleSyncScheduler.millisUntilNextSyncWindow(calAt(4, 0, 10)))
    }

    @Test
    fun bundledMiniHomeRootCaIsValidPublicX509Certificate() {
        val candidates = listOf(
            File("src/main/res/raw/mini_home_root_ca.pem"),
            File("app/src/main/res/raw/mini_home_root_ca.pem")
        )
        val pemFile = candidates.firstOrNull { it.exists() }
            ?: error("mini_home_root_ca.pem not found")
        val pemText = pemFile.readText(Charsets.UTF_8)
        assertFalse(pemText.contains("PRIVATE KEY"))

        val cert = pemFile.inputStream().use { stream ->
            CertificateFactory.getInstance("X.509").generateCertificate(stream) as X509Certificate
        }
        assertTrue(cert.subjectX500Principal.name.contains("Caddy Local Authority - 2026 ECC Root"))
    }
}
