@file:Suppress("MaxLineLength")
package org.fossify.messages.interfaces

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import org.fossify.messages.models.ClassifiedIdCategory
import org.fossify.messages.models.ClassifiedMessage
import org.fossify.messages.models.PendingOtpMessage
import org.fossify.messages.models.UserSpamFeedback

@Dao
@Suppress("TooManyFunctions")
interface ClassifiedMessagesDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertClassified(entry: ClassifiedMessage)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertClassifiedBatch(entries: List<ClassifiedMessage>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertPendingOtp(entry: PendingOtpMessage)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertPendingOtpBatch(entries: List<PendingOtpMessage>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertFeedback(entry: UserSpamFeedback): Long

    @Query("SELECT * FROM classified_messages WHERE id = :messageId AND is_mms = :isMms")
    fun getClassifiedMessage(messageId: Long, isMms: Boolean): ClassifiedMessage?

    @Query("SELECT id FROM classified_messages")
    fun getAllClassifiedIds(): List<Long>

    @Query("SELECT id FROM classified_messages WHERE is_mms = 0")
    fun getAllClassifiedSmsIds(): List<Long>

    @Query("SELECT id FROM classified_messages WHERE is_mms = 1")
    fun getAllClassifiedMmsIds(): List<Long>

    @Query("SELECT id, category FROM classified_messages WHERE is_mms = 0 AND id IN (:ids)")
    fun getSmsCategoriesForIds(ids: List<Long>): List<ClassifiedIdCategory>

    @Query("SELECT * FROM classified_messages WHERE thread_id = :threadId")
    fun getClassifiedForThread(threadId: Long): List<ClassifiedMessage>

    @Query("SELECT id FROM classified_messages WHERE thread_id = :threadId")
    fun getClassifiedIdsForThread(threadId: Long): List<Long>

    @Query("SELECT id FROM classified_messages WHERE thread_id = :threadId AND category = :category")
    fun getClassifiedIdsByCategory(threadId: Long, category: String): List<Long>

    @Query("SELECT * FROM classified_messages WHERE category = :category")
    fun getAllByCategory(category: String): List<ClassifiedMessage>

    @Query("SELECT * FROM classified_messages WHERE category = 'USED_OTP' AND expire_at IS NOT NULL AND expire_at <= :now")
    fun getExpiredUsedOtps(now: Long): List<ClassifiedMessage>

    @Query("SELECT DISTINCT thread_id FROM classified_messages")
    fun getAllClassifiedThreadIds(): List<Long>

    @Query("DELETE FROM classified_messages WHERE id = :messageId AND is_mms = :isMms")
    fun deleteClassified(messageId: Long, isMms: Boolean)

    @Query("DELETE FROM classified_messages WHERE is_mms = :isMms AND id IN (:messageIds)")
    fun deleteClassifiedBatchByType(messageIds: List<Long>, isMms: Boolean)

    @Query("DELETE FROM classified_messages WHERE thread_id = :threadId AND category = :category")
    fun deleteByThreadAndCategory(threadId: Long, category: String)

    @Query("SELECT * FROM pending_otp_messages WHERE auto_classify_at <= :now")
    fun getDuePendingOtps(now: Long): List<PendingOtpMessage>

    @Query("SELECT * FROM pending_otp_messages WHERE message_id = :messageId")
    fun getPendingOtp(messageId: Long): PendingOtpMessage?

    @Query("DELETE FROM pending_otp_messages WHERE message_id = :messageId")
    fun deletePendingOtp(messageId: Long)

    @Query("SELECT * FROM user_spam_feedback WHERE synced = 0 ORDER BY created_at ASC, id ASC")
    fun getUnsyncedFeedback(): List<UserSpamFeedback>

    @Query("SELECT * FROM user_spam_feedback ORDER BY created_at ASC, id ASC")
    fun getAllFeedbackOrdered(): List<UserSpamFeedback>

    @Query("UPDATE user_spam_feedback SET synced = 1 WHERE id IN (:ids)")
    fun markFeedbackSynced(ids: List<Long>)
}
