package org.fossify.messages.adapters

import android.view.Menu
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.views.MyRecyclerView
import org.fossify.messages.R
import org.fossify.messages.activities.SimpleActivity
import org.fossify.messages.extensions.deleteClassifiedMessagesForThread
import org.fossify.messages.extensions.restoreAllClassifiedForThread
import org.fossify.messages.filtering.MessageCategory
import org.fossify.messages.helpers.refreshConversations
import org.fossify.messages.models.Conversation

class ClassifiedConversationsAdapter(
    activity: SimpleActivity,
    recyclerView: MyRecyclerView,
    private val category: MessageCategory,
    onRefresh: () -> Unit,
    itemClick: (Any) -> Unit
) : BaseConversationsAdapter(activity, recyclerView, onRefresh, itemClick) {
    override fun getActionMenuId() = R.menu.cab_recycle_bin_conversations

    override fun prepareActionMode(menu: Menu) {
        menu.findItem(R.id.cab_restore)?.title = if (category == MessageCategory.SPAM) {
            activity.getString(R.string.mark_as_not_spam)
        } else {
            activity.getString(R.string.restore_all_messages)
        }
    }

    override fun actionItemPressed(id: Int) {
        if (selectedKeys.isEmpty()) return

        when (id) {
            R.id.cab_delete -> askConfirmDelete()
            R.id.cab_restore -> askConfirmRestore()
            R.id.cab_select_all -> selectAll()
        }
    }

    private fun askConfirmDelete() {
        val itemsCnt = selectedKeys.size
        val items = resources.getQuantityString(R.plurals.delete_conversations, itemsCnt, itemsCnt)
        val question = String.format(resources.getString(org.fossify.commons.R.string.deletion_confirmation), items)

        ConfirmationDialog(activity, question) {
            ensureBackgroundThread {
                val conversationsToRemove = getSelectedItems()
                conversationsToRemove.forEach {
                    activity.deleteClassifiedMessagesForThread(it.threadId, category)
                }
                removeConversationsFromList(conversationsToRemove)
            }
        }
    }

    private fun askConfirmRestore() {
        val itemsCnt = selectedKeys.size
        val items = resources.getQuantityString(R.plurals.delete_conversations, itemsCnt, itemsCnt)
        val question = String.format(resources.getString(R.string.restore_confirmation), items)

        ConfirmationDialog(activity, question) {
            ensureBackgroundThread {
                val conversationsToRemove = getSelectedItems()
                conversationsToRemove.forEach {
                    activity.restoreAllClassifiedForThread(it.threadId, category)
                }
                removeConversationsFromList(conversationsToRemove)
            }
        }
    }

    private fun removeConversationsFromList(removedConversations: List<Conversation>) {
        val newList = currentList.toMutableList().apply { removeAll(removedConversations) }
        activity.runOnUiThread {
            if (newList.none { selectedKeys.contains(it.hashCode()) }) {
                refreshConversations()
                finishActMode()
            } else {
                submitList(newList)
                if (newList.isEmpty()) {
                    refreshConversations()
                }
            }
        }
    }
}
