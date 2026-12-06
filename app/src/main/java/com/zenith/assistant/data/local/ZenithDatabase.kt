package com.zenith.assistant.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        MemoryEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        ProviderProfileEntity::class
    ],
    version = 2,
    exportSchema = true
)
@TypeConverters(ZenithConverters::class)
abstract class ZenithDatabase : RoomDatabase() {
    abstract fun memoryDao(): MemoryDao
    abstract fun conversationDao(): ConversationDao
    abstract fun providerProfileDao(): ProviderProfileDao

    companion object {
        private const val DATABASE_NAME = "zenith_memory.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `provider_profiles` (
                        `id` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `providerType` TEXT NOT NULL,
                        `connectionMode` TEXT NOT NULL,
                        `baseUrl` TEXT NOT NULL,
                        `endpointPath` TEXT NOT NULL,
                        `modelName` TEXT NOT NULL,
                        `authMethod` TEXT NOT NULL,
                        `authHeaderOrParamName` TEXT NOT NULL,
                        `customHeadersJson` TEXT NOT NULL,
                        `customConfigJson` TEXT NOT NULL,
                        `connectionStatus` TEXT NOT NULL,
                        `lastStatusDetail` TEXT,
                        `enabled` INTEGER NOT NULL,
                        `isDefault` INTEGER NOT NULL,
                        `fallbackPriority` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_provider_profiles_updatedAt` ON `provider_profiles` (`updatedAt`)"
                )
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)

        @Volatile
        private var INSTANCE: ZenithDatabase? = null

        fun getInstance(context: Context): ZenithDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ZenithDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
