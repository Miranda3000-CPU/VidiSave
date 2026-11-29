package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class MediaTypeConverters {
    @TypeConverter
    fun fromPlatform(value: SocialPlatform): String = value.name

    @TypeConverter
    fun toPlatform(value: String): SocialPlatform =
        SocialPlatform.entries.firstOrNull { it.name == value } ?: SocialPlatform.DIRECT

    @TypeConverter
    fun fromStatus(value: DownloadStatus): String = value.name

    @TypeConverter
    fun toStatus(value: String): DownloadStatus =
        DownloadStatus.entries.firstOrNull { it.name == value } ?: DownloadStatus.FAILED
}

@Database(entities = [DownloadedMediaEntity::class], version = 1, exportSchema = false)
@TypeConverters(MediaTypeConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadedMediaDao(): DownloadedMediaDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "vidisave_media.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
