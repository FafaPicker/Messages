package org.fossify.messages.models

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "user_spam_feedback",
    indices = [Index(value = ["synced"])]
)
data class UserSpamFeedback(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "message_id") val messageId: Long,
    @ColumnInfo(name = "address") val address: String,
    @ColumnInfo(name = "signature") val signature: String,
    @ColumnInfo(name = "body") val body: String,
    @ColumnInfo(name = "user_label") val userLabel: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "synced") val synced: Boolean = false
)
