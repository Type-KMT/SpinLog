package io.github.typekmt.spinlog.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [PlaybackRecordEntity::class, ImportBatchEntity::class],
    version = 1,
    exportSchema = false
)
abstract class SpinLogDatabase : RoomDatabase() {
    abstract fun spinLogDao(): SpinLogDao

    companion object {
        @Volatile
        private var instance: SpinLogDatabase? = null

        fun getInstance(context: Context): SpinLogDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SpinLogDatabase::class.java,
                    "spinlog.db"
                ).build().also { instance = it }
            }
        }
    }
}
