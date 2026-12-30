package org.fossify.messages.models

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "classified_messages",
    primaryKeys = ["id", "is_mms"],
    indices = [
        Index(value = ["thread_id", "category"]),
        Index(value = ["category"]),
        Index(value = ["expire_at"])
    ]
)
data class ClassifiedMessage(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "thread_id") val threadId: Long,
    @ColumnInfo(name = "category") val category: String,
    @ColumnInfo(name = "reason") val reason: String,
    @ColumnInfo(name = "classified_at") val classifiedAt: Long,
    @ColumnInfo(name = "expire_at") val expireAt: Long?,
    @ColumnInfo(name = "is_mms") val isMMS: Boolean = false
)

data class ClassifiedIdCategory(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "category") val category: String
)
