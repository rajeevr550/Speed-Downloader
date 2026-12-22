package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.example.data.model.DownloadItem
import com.example.data.model.DownloadSegment
import com.example.data.model.DownloadStatus
import com.example.data.model.DownloadType
import com.example.data.model.FileCategory

class BoltTypeConverters {
    @TypeConverter fun fromDownloadType(v: DownloadType): String = v.name
    @TypeConverter fun toDownloadType(v: String): DownloadType = runCatching { DownloadType.valueOf(v) }.getOrDefault(DownloadType.HTTP)

    @TypeConverter fun fromDownloadStatus(v: DownloadStatus): String = v.name
    @TypeConverter fun toDownloadStatus(v: String): DownloadStatus = runCatching { DownloadStatus.valueOf(v) }.getOrDefault(DownloadStatus.QUEUED)

    @TypeConverter fun fromFileCategory(v: FileCategory): String = v.name
    @TypeConverter fun toFileCategory(v: String): FileCategory = runCatching { FileCategory.valueOf(v) }.getOrDefault(FileCategory.OTHER)
}

@Database(
    entities = [DownloadItem::class, DownloadSegment::class],
    version = 1,
    exportSchema = false
)
@TypeConverters(BoltTypeConverters::class)
abstract class BoltDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao

    companion object {
        @Volatile
        private var INSTANCE: BoltDatabase? = null

        fun getInstance(context: Context): BoltDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    BoltDatabase::class.java,
                    "boltdm.db"
                ).fallbackToDestructiveMigration(dropAllTables = true).build().also { INSTANCE = it }
            }
        }
    }
}
