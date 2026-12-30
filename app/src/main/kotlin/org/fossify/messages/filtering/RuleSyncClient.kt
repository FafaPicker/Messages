package org.fossify.messages.filtering

import android.content.Context
import android.provider.Telephony.Sms
import org.fossify.commons.extensions.getLongValue
import org.fossify.commons.extensions.getStringValue
import org.fossify.commons.extensions.queryCursor
import org.fossify.messages.extensions.classifiedDB
import org.fossify.messages.extensions.config
import org.fossify.messages.extensions.getTwoWayThreadIds
import org.fossify.messages.helpers.refreshConversations
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

sealed class RuleSyncResult {
    data class Success(val ruleVersion: Int, val updated: Boolean, val uploadedCount: Int, val retroBlocked: Int) :
        RuleSyncResult()
    data class Skipped(val reason: String) : RuleSyncResult()
    data class Failure(val reason: String) : RuleSyncResult()
}

object RuleSyncClient {
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 25_000
    private const val MAX_SAMPLES_PER_SYNC = 200
    private const val HTTP_OK_MIN = 200
    private const val HTTP_OK_MAX = 299
    private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1", "[::1]")
    private val syncInProgress = AtomicBoolean(false)

    fun isAllowedSyncUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return false
        val parsed = runCatching { URL(trimmed) }.getOrNull() ?: return false
        val host = parsed.host?.lowercase().orEmpty()
        if (host.isBlank() || parsed.userInfo != null) return false
        return parsed.protocol == "https" || (parsed.protocol == "http" && host in LOOPBACK_HOSTS)
    }

    fun syncNow(context: Context): RuleSyncResult {
        val serverUrl = context.config.ruleSyncServerUrl.trimEnd('/')
        if (serverUrl.isBlank()) {
            return RuleSyncResult.Skipped("未配置同步服务地址")
        }
        if (!isAllowedSyncUrl(serverUrl)) {
            return RuleSyncResult.Failure("非本机回环地址必须使用 HTTPS")
        }
        if (!syncInProgress.compareAndSet(false, true)) {
            return RuleSyncResult.Skipped("规则同步正在进行中")
        }

        return try {
            val currentBundle = RuleRepository.getActiveBundle(context)
            val (samples, latestDateMs, feedbackIds) = collectSanitizedSamples(context)
            val requestPayload = RuleSyncRequest(
                clientRuleVersion = currentBundle.version,
                samples = samples
            )
            val requestJson = RuleValidator.json.encodeToString(RuleSyncRequest.serializer(), requestPayload)

            val response = fetchSyncResponse("$serverUrl/api/v1/sync", requestJson, context.config.ruleSyncToken)
            response.fold(
                onSuccess = { parsed ->
                    applySyncResponse(context, currentBundle.version, samples.size, latestDateMs, feedbackIds, parsed)
                },
                onFailure = { error ->
                    RuleSyncResult.Failure(error.message ?: "网络请求失败")
                }
            )
        } finally {
            syncInProgress.set(false)
        }
    }

    private fun fetchSyncResponse(url: String, requestJson: String, token: String): Result<RuleSyncResponse> =
        runCatching {
            val responseJson = postJson(url, requestJson, token)
            val parsed = runCatching {
                RuleValidator.json.decodeFromString(RuleSyncResponse.serializer(), responseJson)
            }.getOrElse { error("服务端响应格式无效") }
            if (!parsed.ok) error("服务端返回失败状态")
            parsed
        }

    private fun applySyncResponse(
        context: Context,
        currentVersion: Int,
        uploadedCount: Int,
        latestDateMs: Long,
        feedbackIds: List<Long>,
        response: RuleSyncResponse
    ): RuleSyncResult.Success {
        if (latestDateMs > context.config.lastSyncedSmsDateMs) {
            context.config.lastSyncedSmsDateMs = latestDateMs
        }
        if (feedbackIds.isNotEmpty()) {
            context.classifiedDB.markFeedbackSynced(feedbackIds)
        }
        context.config.lastRuleSyncTimeMs = System.currentTimeMillis()

        var retroBlocked = 0
        var finalVersion = currentVersion
        var applied = false
        if (response.updated && response.bundle != null && response.bundle.version > currentVersion) {
            val compiled = RuleRepository.updateRuleBundle(context, response.bundle)
            if (compiled != null) {
                applied = true
                finalVersion = compiled.version
                retroBlocked = HistoricalSmsScanner.scanRecentUnclassifiedSpamSync(context)
                if (retroBlocked > 0) {
                    refreshConversations()
                }
            }
        }

        return RuleSyncResult.Success(
            ruleVersion = finalVersion,
            updated = applied,
            uploadedCount = uploadedCount,
            retroBlocked = retroBlocked
        )
    }

    private fun postJson(urlString: String, body: String, token: String): String {
        require(isAllowedSyncUrl(urlString)) { "非本机回环地址必须使用 HTTPS" }
        val parsedUrl = URL(urlString)

        val cleanToken = token.replace("\r", "").replace("\n", "").trim()
        val connection = (parsedUrl.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            instanceFollowRedirects = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (cleanToken.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $cleanToken")
            }
        }
        return try {
            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(body)
            }
            val code = connection.responseCode
            val stream = if (code in HTTP_OK_MIN..HTTP_OK_MAX) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in HTTP_OK_MIN..HTTP_OK_MAX) {
                error("HTTP $code")
            }
            text
        } finally {
            connection.disconnect()
        }
    }

    private data class CollectedBatch(
        val samples: List<SanitizedSmsSample>,
        val latestDateMs: Long,
        val feedbackIds: List<Long>
    )

    private fun collectSanitizedSamples(context: Context): CollectedBatch {
        val samples = ArrayList<SanitizedSmsSample>()
        val feedbackIds = ArrayList<Long>()
        val seenMessageIds = HashSet<Long>()
        collectFeedbackSamples(context, samples, feedbackIds, seenMessageIds)

        val contactCache = HashMap<String, Boolean>()
        val twoWayThreads = context.getTwoWayThreadIds()
        var maxDateMs = context.config.lastSyncedSmsDateMs
        val selection = "${Sms.TYPE} = ? AND ${Sms.DATE} > ?"
        val selectionArgs = arrayOf(Sms.MESSAGE_TYPE_INBOX.toString(), maxDateMs.toString())
        val sortOrder = "${Sms.DATE} ASC LIMIT $MAX_SAMPLES_PER_SYNC"
        val rawInboxRows = ArrayList<RawInboxSample>()

        context.queryCursor(
            uri = Sms.CONTENT_URI,
            projection = arrayOf(Sms._ID, Sms.THREAD_ID, Sms.ADDRESS, Sms.BODY, Sms.DATE),
            selection = selection,
            selectionArgs = selectionArgs,
            sortOrder = sortOrder,
            showErrors = false
        ) { cursor ->
            if (samples.size + rawInboxRows.size >= MAX_SAMPLES_PER_SYNC) return@queryCursor
            val id = cursor.getLongValue(Sms._ID)
            val threadId = cursor.getLongValue(Sms.THREAD_ID)
            val address = cursor.getStringValue(Sms.ADDRESS).orEmpty()
            val body = cursor.getStringValue(Sms.BODY).orEmpty()
            val dateMs = cursor.getLongValue(Sms.DATE)
            if (dateMs > maxDateMs) {
                maxDateMs = dateMs
            }
            val eligible = address.isNotBlank() && body.isNotBlank() &&
                threadId !in twoWayThreads && seenMessageIds.add(id)
            if (!eligible) return@queryCursor
            val isContact = contactCache.getOrPut(address) {
                SpamFilterService.isKnownContact(context, address)
            }
            if (!isContact) {
                rawInboxRows.add(RawInboxSample(id = id, address = address, body = body, dateMs = dateMs))
            }
        }

        appendClassifiedInboxSamples(context, rawInboxRows, samples)
        return CollectedBatch(samples = samples, latestDateMs = maxDateMs, feedbackIds = feedbackIds)
    }

    private fun collectFeedbackSamples(
        context: Context,
        samples: MutableList<SanitizedSmsSample>,
        feedbackIds: MutableList<Long>,
        seenMessageIds: MutableSet<Long>
    ) {
        // Group by messageId and send the latest verdict so reversed feedback (SPAM -> HAM) never uploads stale labels.
        val feedbackByMessage = context.classifiedDB.getUnsyncedFeedback().groupBy { it.messageId }
        for ((msgId, history) in feedbackByMessage) {
            if (samples.size >= MAX_SAMPLES_PER_SYNC) break
            val latest = history.last()
            history.forEach { feedbackIds.add(it.id) }
            seenMessageIds.add(msgId)
            samples.add(
                SanitizedSmsSample(
                    messageId = latest.messageId,
                    senderMasked = SmsSanitizer.sanitizeSender(latest.address),
                    signature = latest.signature.ifBlank { SpamClassifier.extractSignature(latest.body) },
                    bodyMasked = SmsSanitizer.sanitizeBody(latest.body),
                    dateMs = latest.createdAt,
                    currentLabel = latest.userLabel,
                    userLabel = latest.userLabel
                )
            )
        }
    }

    private fun appendClassifiedInboxSamples(
        context: Context,
        rawInboxRows: List<RawInboxSample>,
        samples: MutableList<SanitizedSmsSample>
    ) {
        if (rawInboxRows.isEmpty()) return
        val classifiedMap = context.classifiedDB
            .getSmsCategoriesForIds(rawInboxRows.map { it.id })
            .associate { it.id to it.category }
        rawInboxRows.forEach { row ->
            samples.add(
                SanitizedSmsSample(
                    messageId = row.id,
                    senderMasked = SmsSanitizer.sanitizeSender(row.address),
                    signature = SpamClassifier.extractSignature(row.body),
                    bodyMasked = SmsSanitizer.sanitizeBody(row.body),
                    dateMs = row.dateMs,
                    currentLabel = classifiedMap[row.id] ?: "NORMAL",
                    userLabel = null
                )
            )
        }
    }

    private data class RawInboxSample(
        val id: Long,
        val address: String,
        val body: String,
        val dateMs: Long
    )
}
