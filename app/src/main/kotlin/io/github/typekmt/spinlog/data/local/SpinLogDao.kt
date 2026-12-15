package io.github.typekmt.spinlog.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SpinLogDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRecordsIgnoreDuplicates(records: List<PlaybackRecordEntity>): List<Long>

    @Insert
    suspend fun insertImportBatch(batch: ImportBatchEntity): Long

    @Query("SELECT * FROM playback_records ORDER BY playedAtEpochMs DESC")
    fun observeAllRecords(): Flow<List<PlaybackRecordEntity>>

    @Query("SELECT COUNT(*) FROM playback_records")
    fun observeTotalRecordCount(): Flow<Int>

    @Query("SELECT * FROM import_batches ORDER BY importedAtEpochMs DESC")
    fun observeImportBatches(): Flow<List<ImportBatchEntity>>

    @Query("DELETE FROM playback_records")
    suspend fun clearAllRecords()

    @Query("DELETE FROM import_batches")
    suspend fun clearAllImportBatches()
}
