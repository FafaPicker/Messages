package org.fossify.messages.models

import androidx.room.ColumnInfo
import androidx.room.Embedded

data class ConversationWithSnippetOverride(
    @ColumnInfo(name = "new_snippet") val snippet: String?,
    @ColumnInfo(name = "new_date") val date: Int?,
    @Embedded val conversation: Conversation
) {
    fun toConversation(markAsRead: Boolean = false): Conversation {
        var result = conversation
        if (snippet != null) {
            result = result.copy(snippet = snippet)
        }
        if (date != null) {
            result = result.copy(date = date)
        }
        if (markAsRead) {
            result = result.copy(read = true, unreadCount = 0)
        }
        return result
    }
}
