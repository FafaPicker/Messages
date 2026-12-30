package org.fossify.messages.filtering

import android.content.Context
import java.io.File

object RuleRepository {
    private const val ASSET_FILE_NAME = "default_rule_bundle.json"
    private const val ACTIVE_FILE_NAME = "active_rule_bundle.json"
    private const val TEMP_FILE_NAME = "active_rule_bundle.json.tmp"

    @Volatile
    private var cachedBundle: CompiledRuleBundle? = null

    fun getActiveBundle(context: Context): CompiledRuleBundle {
        cachedBundle?.let { return it }
        synchronized(this) {
            cachedBundle?.let { return it }
            val loaded = loadActiveFile(context) ?: loadDefaultAsset(context)
            cachedBundle = loaded
            return loaded
        }
    }

    fun updateRuleBundle(context: Context, rawJson: String): CompiledRuleBundle? {
        val compiled = RuleValidator.parseAndCompile(rawJson) ?: return null
        val appContext = context.applicationContext
        val target = File(appContext.filesDir, ACTIVE_FILE_NAME)
        val temp = File(appContext.filesDir, TEMP_FILE_NAME)
        return runCatching {
            temp.writeText(rawJson, Charsets.UTF_8)
            if (target.exists()) {
                target.delete()
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            synchronized(this) {
                cachedBundle = compiled
            }
            compiled
        }.getOrNull()
    }

    fun updateRuleBundle(context: Context, bundle: SmsRuleBundle): CompiledRuleBundle? {
        val encoded = RuleValidator.json.encodeToString(SmsRuleBundle.serializer(), bundle)
        return updateRuleBundle(context, encoded)
    }

    private fun loadActiveFile(context: Context): CompiledRuleBundle? {
        val file = File(context.applicationContext.filesDir, ACTIVE_FILE_NAME)
        if (!file.exists()) return null
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return RuleValidator.parseAndCompile(raw)
    }

    private fun loadDefaultAsset(context: Context): CompiledRuleBundle {
        val raw = context.applicationContext.assets.open(ASSET_FILE_NAME)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        return requireNotNull(RuleValidator.parseAndCompile(raw)) {
            "Bundled $ASSET_FILE_NAME is invalid"
        }
    }
}
