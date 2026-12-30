@file:Suppress("MaxLineLength")
package org.fossify.messages.interfaces

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import org.fossify.messages.models.Conversation
import org.fossify.messages.models.ConversationWithSnippetOverride

@Dao
@Suppress("TooManyFunctions")
interface ConversationsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertOrUpdate(conversation: Conversation): Long

    @Query("SELECT * FROM conversations")
    fun getAll(): List<Conversation>

    @Query(
        "SELECT " +
            "(SELECT body FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id " +
            "LEFT OUTER JOIN classified_messages ON messages.id = classified_messages.id AND messages.is_mms = classified_messages.is_mms " +
            "WHERE recycle_bin_messages.id IS NULL AND classified_messages.id IS NULL " +
            "AND messages.thread_id = conversations.thread_id ORDER BY messages.date DESC LIMIT 1) as new_snippet, " +
            "(SELECT date FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id " +
            "LEFT OUTER JOIN classified_messages ON messages.id = classified_messages.id AND messages.is_mms = classified_messages.is_mms " +
            "WHERE recycle_bin_messages.id IS NULL AND classified_messages.id IS NULL " +
            "AND messages.thread_id = conversations.thread_id ORDER BY messages.date DESC LIMIT 1) as new_date, " +
            "* FROM conversations WHERE archived = 0 AND (" +
            "NOT EXISTS (SELECT 1 FROM classified_messages WHERE classified_messages.thread_id = conversations.thread_id) OR " +
            "EXISTS (SELECT 1 FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id " +
            "LEFT OUTER JOIN classified_messages ON messages.id = classified_messages.id AND messages.is_mms = classified_messages.is_mms " +
            "WHERE messages.thread_id = conversations.thread_id AND recycle_bin_messages.id IS NULL AND classified_messages.id IS NULL))"
    )
    fun getNonArchivedWithLatestSnippet(): List<ConversationWithSnippetOverride>

    fun getNonArchived(): List<Conversation> {
        return getNonArchivedWithLatestSnippet().map { it.toConversation() }
    }

    @Query(
        "SELECT " +
            "(SELECT body FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id " +
            "LEFT OUTER JOIN classified_messages ON messages.id = classified_messages.id AND messages.is_mms = classified_messages.is_mms " +
            "WHERE recycle_bin_messages.id IS NULL AND classified_messages.id IS NULL " +
            "AND messages.thread_id = conversations.thread_id ORDER BY messages.date DESC LIMIT 1) as new_snippet, " +
            "(SELECT date FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id " +
            "LEFT OUTER JOIN classified_messages ON messages.id = classified_messages.id AND messages.is_mms = classified_messages.is_mms " +
            "WHERE recycle_bin_messages.id IS NULL AND classified_messages.id IS NULL " +
            "AND messages.thread_id = conversations.thread_id ORDER BY messages.date DESC LIMIT 1) as new_date, " +
            "* FROM conversations WHERE archived = 1 AND (" +
            "NOT EXISTS (SELECT 1 FROM classified_messages WHERE classified_messages.thread_id = conversations.thread_id) OR " +
            "EXISTS (SELECT 1 FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id " +
            "LEFT OUTER JOIN classified_messages ON messages.id = classified_messages.id AND messages.is_mms = classified_messages.is_mms " +
            "WHERE messages.thread_id = conversations.thread_id AND recycle_bin_messages.id IS NULL AND classified_messages.id IS NULL))"
    )
    fun getAllArchivedWithLatestSnippet(): List<ConversationWithSnippetOverride>

    fun getAllArchived(): List<Conversation> {
        return getAllArchivedWithLatestSnippet().map { it.toConversation() }
    }

    @Query(
        "SELECT (SELECT body FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id " +
            "WHERE recycle_bin_messages.id IS NOT NULL AND messages.thread_id = conversations.thread_id ORDER BY messages.date DESC LIMIT 1) as new_snippet, " +
            "NULL as new_date, * FROM conversations WHERE " +
            "EXISTS (SELECT 1 FROM messages INNER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id " +
            "WHERE messages.thread_id = conversations.thread_id)"
    )
    fun getAllWithMessagesInRecycleBinWithLatestSnippet(): List<ConversationWithSnippetOverride>

    fun getAllWithMessagesInRecycleBin(): List<Conversation> {
        return getAllWithMessagesInRecycleBinWithLatestSnippet().map { it.toConversation() }
    }

    @Query(
        "SELECT " +
            "(SELECT messages.body FROM messages INNER JOIN classified_messages ON messages.id = classified_messages.id " +
            "AND messages.is_mms = classified_messages.is_mms " +
            "WHERE classified_messages.category = :category AND messages.thread_id = conversations.thread_id " +
            "ORDER BY messages.date DESC LIMIT 1) as new_snippet, " +
            "(SELECT messages.date FROM messages INNER JOIN classified_messages ON messages.id = classified_messages.id " +
            "AND messages.is_mms = classified_messages.is_mms " +
            "WHERE classified_messages.category = :category AND messages.thread_id = conversations.thread_id " +
            "ORDER BY messages.date DESC LIMIT 1) as new_date, " +
            "* FROM conversations WHERE EXISTS (" +
            "SELECT 1 FROM messages INNER JOIN classified_messages ON messages.id = classified_messages.id " +
            "AND messages.is_mms = classified_messages.is_mms " +
            "WHERE classified_messages.category = :category AND messages.thread_id = conversations.thread_id)"
    )
    fun getConversationsByCategoryWithLatestSnippet(category: String): List<ConversationWithSnippetOverride>

    fun getConversationsByCategory(category: String): List<Conversation> {
        return getConversationsByCategoryWithLatestSnippet(category).map { it.toConversation(markAsRead = true) }
    }

    @Query("SELECT * FROM conversations WHERE thread_id = :threadId")
    fun getConversationWithThreadId(threadId: Long): Conversation?

    @Query("SELECT * FROM conversations WHERE read = 0")
    fun getUnreadConversations(): List<Conversation>

    @Query(
        "SELECT * FROM conversations WHERE title LIKE :text AND (" +
            "(NOT EXISTS (SELECT 1 FROM classified_messages WHERE classified_messages.thread_id = conversations.thread_id) " +
            "AND NOT EXISTS (SELECT 1 FROM messages INNER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id " +
            "WHERE messages.thread_id = conversations.thread_id)) OR " +
            "EXISTS (SELECT 1 FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id " +
            "LEFT OUTER JOIN classified_messages ON messages.id = classified_messages.id AND messages.is_mms = classified_messages.is_mms " +
            "WHERE messages.thread_id = conversations.thread_id AND recycle_bin_messages.id IS NULL AND classified_messages.id IS NULL))"
    )
    fun getConversationsWithText(text: String): List<Conversation>

    @Query("UPDATE conversations SET read = 1 WHERE thread_id = :threadId")
    fun markRead(threadId: Long)

    @Query("UPDATE conversations SET read = 0 WHERE thread_id = :threadId")
    fun markUnread(threadId: Long)

    @Query("UPDATE conversations SET archived = 1 WHERE thread_id = :threadId")
    fun moveToArchive(threadId: Long)

    @Query("UPDATE conversations SET archived = 0 WHERE thread_id = :threadId")
    fun unarchive(threadId: Long)

    @Query("DELETE FROM conversations WHERE thread_id = :threadId")
    fun deleteThreadId(threadId: Long)
}
