@file:Suppress("MaxLineLength")
package org.fossify.messages.interfaces

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import org.fossify.messages.models.Message
import org.fossify.messages.models.RecycleBinMessage

@Dao
@Suppress("TooManyFunctions")
interface MessagesDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertOrUpdate(message: Message)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertRecycleBinEntry(recycleBinMessage: RecycleBinMessage)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertOrIgnore(message: Message): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertMessages(vararg message: Message)

    @Query("SELECT * FROM messages")
    fun getAll(): List<Message>

    @Query("SELECT messages.* FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id WHERE recycle_bin_messages.id IS NOT NULL")
    fun getAllRecycleBinMessages(): List<Message>

    @Query("SELECT messages.* FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id WHERE recycle_bin_messages.id IS NULL AND is_scheduled = 1")
    fun getAllScheduledMessages(): List<Message>

    @Query("SELECT messages.* FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id WHERE recycle_bin_messages.id IS NOT NULL AND recycle_bin_messages.deleted_ts < :timestamp")
    fun getOldRecycleBinMessages(timestamp: Long): List<Message>

    @Query("SELECT * FROM messages WHERE thread_id = :threadId")
    fun getThreadMessages(threadId: Long): List<Message>

    @Query("SELECT messages.* FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id LEFT OUTER JOIN classified_messages ON messages.id = classified_messages.id AND messages.is_mms = classified_messages.is_mms WHERE recycle_bin_messages.id IS NULL AND classified_messages.id IS NULL AND messages.thread_id = :threadId")
    fun getNonRecycledThreadMessages(threadId: Long): List<Message>

    @Query("SELECT messages.* FROM messages INNER JOIN classified_messages ON messages.id = classified_messages.id AND messages.is_mms = classified_messages.is_mms WHERE classified_messages.category = :category AND messages.thread_id = :threadId")
    fun getThreadMessagesByCategory(threadId: Long, category: String): List<Message>

    @Query("SELECT messages.* FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id WHERE recycle_bin_messages.id IS NOT NULL AND thread_id = :threadId")
    fun getThreadMessagesFromRecycleBin(threadId: Long): List<Message>

    @Query("SELECT messages.* FROM messages LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id WHERE recycle_bin_messages.id IS NULL AND thread_id = :threadId AND is_scheduled = 1")
    fun getScheduledThreadMessages(threadId: Long): List<Message>

    @Query("SELECT * FROM messages WHERE thread_id = :threadId AND id = :messageId AND is_scheduled = 1")
    fun getScheduledMessageWithId(threadId: Long, messageId: Long): Message

    @Query("SELECT COUNT(*) FROM recycle_bin_messages")
    fun getArchivedCount(): Int

    @Query("SELECT EXISTS(SELECT 1 FROM recycle_bin_messages WHERE id = :id)")
    fun isMessageInRecycleBin(id: Long): Boolean

    @Query("SELECT messages.* FROM messages LEFT OUTER JOIN classified_messages ON messages.id = classified_messages.id AND messages.is_mms = classified_messages.is_mms LEFT OUTER JOIN recycle_bin_messages ON messages.id = recycle_bin_messages.id WHERE classified_messages.id IS NULL AND recycle_bin_messages.id IS NULL AND messages.body LIKE :text")
    fun getMessagesWithText(text: String): List<Message>

    @Query("UPDATE messages SET read = 1 WHERE id = :id")
    fun markRead(id: Long)

    @Query("UPDATE messages SET read = 1 WHERE is_mms = 0 AND id IN (:ids)")
    fun markSmsReadBatch(ids: List<Long>)

    @Query("UPDATE messages SET read = 1 WHERE thread_id = :threadId")
    fun markThreadRead(threadId: Long)

    @Query("UPDATE messages SET type = :type WHERE id = :id")
    fun updateType(id: Long, type: Int): Int

    @Query("UPDATE messages SET status = :status WHERE id = :id")
    fun updateStatus(id: Long, status: Int): Int

    @Transaction
    fun delete(id: Long) {
        deleteFromMessages(id)
        deleteFromRecycleBin(id)
        deleteFromClassified(id)
        deleteFromPendingOtp(id)
    }

    @Transaction
    fun deleteByProviderType(id: Long, isMms: Boolean) {
        deleteFromMessagesByType(id, isMms)
        deleteFromRecycleBin(id)
        deleteFromClassifiedByType(id, isMms)
        if (!isMms) {
            deleteFromPendingOtp(id)
        }
    }

    @Query("DELETE FROM classified_messages WHERE id = :id")
    fun deleteFromClassified(id: Long)

    @Query("DELETE FROM classified_messages WHERE id = :id AND is_mms = :isMms")
    fun deleteFromClassifiedByType(id: Long, isMms: Boolean)

    @Query("DELETE FROM pending_otp_messages WHERE message_id = :id")
    fun deleteFromPendingOtp(id: Long)

    @Query("DELETE FROM messages WHERE id = :id")
    fun deleteFromMessages(id: Long)

    @Query("DELETE FROM messages WHERE id = :id AND is_mms = :isMms")
    fun deleteFromMessagesByType(id: Long, isMms: Boolean)

    @Query("DELETE FROM recycle_bin_messages WHERE id = :id")
    fun deleteFromRecycleBin(id: Long)

    @Transaction
    fun deleteThreadMessages(threadId: Long) {
        deleteThreadMessagesFromRecycleBin(threadId)
        deleteThreadMessagesFromClassified(threadId)
        deleteThreadMessagesFromPendingOtp(threadId)
        deleteAllThreadMessages(threadId)
    }

    @Query("DELETE FROM classified_messages WHERE thread_id = :threadId")
    fun deleteThreadMessagesFromClassified(threadId: Long)

    @Query("DELETE FROM pending_otp_messages WHERE thread_id = :threadId")
    fun deleteThreadMessagesFromPendingOtp(threadId: Long)

    @Query("DELETE FROM messages WHERE thread_id = :threadId")
    fun deleteAllThreadMessages(threadId: Long)

    @Query("DELETE FROM recycle_bin_messages WHERE id IN (SELECT id FROM messages WHERE thread_id = :threadId)")
    fun deleteThreadMessagesFromRecycleBin(threadId: Long)

    @Query("DELETE FROM messages")
    fun deleteAll()
}
