@file:Suppress("MagicNumber")
package org.fossify.messages.databases

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.fossify.messages.helpers.Converters
import org.fossify.messages.interfaces.AttachmentsDao
import org.fossify.messages.interfaces.ClassifiedMessagesDao
import org.fossify.messages.interfaces.ConversationsDao
import org.fossify.messages.interfaces.DraftsDao
import org.fossify.messages.interfaces.MessageAttachmentsDao
import org.fossify.messages.interfaces.MessagesDao
import org.fossify.messages.models.Attachment
import org.fossify.messages.models.ClassifiedMessage
import org.fossify.messages.models.Conversation
import org.fossify.messages.models.Draft
import org.fossify.messages.models.Message
import org.fossify.messages.models.MessageAttachment
import org.fossify.messages.models.PendingOtpMessage
import org.fossify.messages.models.RecycleBinMessage
import org.fossify.messages.models.UserSpamFeedback

@Database(
    entities = [
        Conversation::class,
        Attachment::class,
        MessageAttachment::class,
        Message::class,
        RecycleBinMessage::class,
        Draft::class,
        ClassifiedMessage::class,
        PendingOtpMessage::class,
        UserSpamFeedback::class
    ],
    version = 13
)
@TypeConverters(Converters::class)
abstract class MessagesDatabase : RoomDatabase() {

    abstract fun ConversationsDao(): ConversationsDao

    abstract fun AttachmentsDao(): AttachmentsDao

    abstract fun MessageAttachmentsDao(): MessageAttachmentsDao

    abstract fun MessagesDao(): MessagesDao

    abstract fun DraftsDao(): DraftsDao

    abstract fun ClassifiedMessagesDao(): ClassifiedMessagesDao

    companion object {
        private var db: MessagesDatabase? = null

        fun getInstance(context: Context): MessagesDatabase {
            if (db == null) {
                synchronized(MessagesDatabase::class) {
                    if (db == null) {
                        db = Room.databaseBuilder(
                            context = context.applicationContext,
                            klass = MessagesDatabase::class.java,
                            name = "conversations.db"
                        )
                            .fallbackToDestructiveMigration()
                            .addMigrations(MIGRATION_1_2)
                            .addMigrations(MIGRATION_2_3)
                            .addMigrations(MIGRATION_3_4)
                            .addMigrations(MIGRATION_4_5)
                            .addMigrations(MIGRATION_5_6)
                            .addMigrations(MIGRATION_6_7)
                            .addMigrations(MIGRATION_7_8)
                            .addMigrations(MIGRATION_8_9)
                            .addMigrations(MIGRATION_9_10)
                            .addMigrations(MIGRATION_10_11)
                            .addMigrations(MIGRATION_11_12)
                            .addMigrations(MIGRATION_12_13)
                            .build()
                    }
                }
            }
            return db!!
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.apply {
                    execSQL("CREATE TABLE IF NOT EXISTS `messages` (`id` INTEGER PRIMARY KEY NOT NULL, `body` TEXT NOT NULL, `type` INTEGER NOT NULL, `participants` TEXT NOT NULL, `date` INTEGER NOT NULL, `read` INTEGER NOT NULL, `thread_id` INTEGER NOT NULL, `is_mms` INTEGER NOT NULL, `attachment` TEXT, `sender_name` TEXT NOT NULL, `sender_photo_uri` TEXT NOT NULL, `subscription_id` INTEGER NOT NULL)")

                    execSQL("CREATE TABLE IF NOT EXISTS `message_attachments` (`id` INTEGER PRIMARY KEY NOT NULL, `text` TEXT NOT NULL, `attachments` TEXT NOT NULL)")

                    execSQL("CREATE TABLE IF NOT EXISTS `attachments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT, `message_id` INTEGER NOT NULL, `uri_string` TEXT NOT NULL, `mimetype` TEXT NOT NULL, `width` INTEGER NOT NULL, `height` INTEGER NOT NULL, `filename` TEXT NOT NULL)")
                    execSQL("CREATE UNIQUE INDEX `index_attachments_message_id` ON `attachments` (`message_id`)")
                }
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.apply {
                    execSQL("CREATE TABLE conversations_new (`thread_id` INTEGER NOT NULL PRIMARY KEY, `snippet` TEXT NOT NULL, `date` INTEGER NOT NULL, `read` INTEGER NOT NULL, `title` TEXT NOT NULL, `photo_uri` TEXT NOT NULL, `is_group_conversation` INTEGER NOT NULL, `phone_number` TEXT NOT NULL)")

                    execSQL(
                        "INSERT OR IGNORE INTO conversations_new (thread_id, snippet, date, read, title, photo_uri, is_group_conversation, phone_number) " +
                                "SELECT thread_id, snippet, date, read, title, photo_uri, is_group_conversation, phone_number FROM conversations"
                    )

                    execSQL("DROP TABLE conversations")

                    execSQL("ALTER TABLE conversations_new RENAME TO conversations")

                    execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_conversations_id` ON `conversations` (`thread_id`)")
                }
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.apply {
                    execSQL("ALTER TABLE messages ADD COLUMN status INTEGER NOT NULL DEFAULT -1")
                }
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.apply {
                    execSQL("ALTER TABLE messages ADD COLUMN is_scheduled INTEGER NOT NULL DEFAULT 0")
                    execSQL("ALTER TABLE conversations ADD COLUMN is_scheduled INTEGER NOT NULL DEFAULT 0")
                }
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.apply {
                    execSQL("ALTER TABLE conversations ADD COLUMN uses_custom_title INTEGER NOT NULL DEFAULT 0")
                }
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.apply {
                    execSQL("ALTER TABLE messages ADD COLUMN sender_phone_number TEXT NOT NULL DEFAULT ''")
                }
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.apply {
                    execSQL("ALTER TABLE conversations ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
                    execSQL("CREATE TABLE IF NOT EXISTS `recycle_bin_messages` (`id` INTEGER NOT NULL PRIMARY KEY, `deleted_ts` INTEGER NOT NULL)")
                    execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_recycle_bin_messages_id` ON `recycle_bin_messages` (`id`)")
                }
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.apply {
                    execSQL("CREATE TABLE IF NOT EXISTS `drafts` (`thread_id` INTEGER NOT NULL PRIMARY KEY, `body` TEXT NOT NULL, `date` INTEGER NOT NULL)")
                }
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.apply {
                    execSQL("ALTER TABLE conversations ADD COLUMN unread_count INTEGER NOT NULL DEFAULT 0")
                }
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_messages_thread_id_date` " +
                        "ON `messages` (`thread_id`, `date`)"
                )
            }
        }

        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.apply {
                    execSQL(
                        "CREATE TABLE IF NOT EXISTS `classified_messages` (" +
                            "`id` INTEGER NOT NULL PRIMARY KEY, " +
                            "`thread_id` INTEGER NOT NULL, " +
                            "`category` TEXT NOT NULL, " +
                            "`reason` TEXT NOT NULL, " +
                            "`classified_at` INTEGER NOT NULL, " +
                            "`expire_at` INTEGER, " +
                            "`is_mms` INTEGER NOT NULL DEFAULT 0)"
                    )
                    execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_classified_messages_thread_id` " +
                            "ON `classified_messages` (`thread_id`)"
                    )
                    execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_classified_messages_category` " +
                            "ON `classified_messages` (`category`)"
                    )
                    execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_classified_messages_expire_at` " +
                            "ON `classified_messages` (`expire_at`)"
                    )
                    execSQL(
                        "CREATE TABLE IF NOT EXISTS `pending_otp_messages` (" +
                            "`message_id` INTEGER NOT NULL PRIMARY KEY, " +
                            "`thread_id` INTEGER NOT NULL, " +
                            "`otp_code` TEXT NOT NULL, " +
                            "`received_at` INTEGER NOT NULL, " +
                            "`auto_classify_at` INTEGER NOT NULL)"
                    )
                    execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_pending_otp_messages_auto_classify_at` " +
                            "ON `pending_otp_messages` (`auto_classify_at`)"
                    )
                    execSQL(
                        "CREATE TABLE IF NOT EXISTS `user_spam_feedback` (" +
                            "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`message_id` INTEGER NOT NULL, " +
                            "`address` TEXT NOT NULL, " +
                            "`signature` TEXT NOT NULL, " +
                            "`body` TEXT NOT NULL, " +
                            "`user_label` TEXT NOT NULL, " +
                            "`created_at` INTEGER NOT NULL, " +
                            "`synced` INTEGER NOT NULL DEFAULT 0)"
                    )
                    execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_user_spam_feedback_synced` " +
                            "ON `user_spam_feedback` (`synced`)"
                    )
                }
            }
        }

        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.apply {
                    execSQL(
                        "CREATE TABLE IF NOT EXISTS `classified_messages_new` (" +
                            "`id` INTEGER NOT NULL, " +
                            "`thread_id` INTEGER NOT NULL, " +
                            "`category` TEXT NOT NULL, " +
                            "`reason` TEXT NOT NULL, " +
                            "`classified_at` INTEGER NOT NULL, " +
                            "`expire_at` INTEGER, " +
                            "`is_mms` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`id`, `is_mms`))"
                    )
                    execSQL(
                        "INSERT OR REPLACE INTO `classified_messages_new` " +
                            "(`id`, `thread_id`, `category`, `reason`, `classified_at`, `expire_at`, `is_mms`) " +
                            "SELECT `id`, `thread_id`, `category`, `reason`, `classified_at`, `expire_at`, `is_mms` " +
                            "FROM `classified_messages`"
                    )
                    execSQL("DROP TABLE `classified_messages`")
                    execSQL("ALTER TABLE `classified_messages_new` RENAME TO `classified_messages`")
                    execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_classified_messages_thread_id_category` " +
                            "ON `classified_messages` (`thread_id`, `category`)"
                    )
                    execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_classified_messages_category` " +
                            "ON `classified_messages` (`category`)"
                    )
                    execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_classified_messages_expire_at` " +
                            "ON `classified_messages` (`expire_at`)"
                    )
                }
            }
        }
    }
}
