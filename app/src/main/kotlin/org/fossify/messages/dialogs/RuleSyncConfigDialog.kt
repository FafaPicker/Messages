package org.fossify.messages.dialogs

import androidx.appcompat.app.AlertDialog
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.extensions.showKeyboard
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.value
import org.fossify.messages.R
import org.fossify.messages.databinding.DialogRuleSyncConfigBinding
import org.fossify.messages.extensions.config
import org.fossify.messages.filtering.RuleSyncClient
import org.fossify.messages.filtering.RuleSyncScheduler

class RuleSyncConfigDialog(val activity: BaseSimpleActivity, val callback: () -> Unit) {
    init {
        val binding = DialogRuleSyncConfigBinding.inflate(activity.layoutInflater).apply {
            ruleSyncUrlEdittext.setText(activity.config.ruleSyncServerUrl)
            ruleSyncTokenEdittext.setText(activity.config.ruleSyncToken)
        }

        activity.getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok, null)
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this, R.string.rule_sync_config) { alertDialog ->
                    alertDialog.showKeyboard(binding.ruleSyncUrlEdittext)
                    alertDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val rawUrl = binding.ruleSyncUrlEdittext.value.trim()
                        if (rawUrl.isNotEmpty() && !RuleSyncClient.isAllowedSyncUrl(rawUrl)) {
                            activity.toast(R.string.rule_sync_https_required)
                            return@setOnClickListener
                        }
                        activity.config.ruleSyncServerUrl = rawUrl
                        activity.config.ruleSyncToken = binding.ruleSyncTokenEdittext.value
                        RuleSyncScheduler.scheduleNext(activity)
                        callback()
                        alertDialog.dismiss()
                    }
                }
            }
    }
}
