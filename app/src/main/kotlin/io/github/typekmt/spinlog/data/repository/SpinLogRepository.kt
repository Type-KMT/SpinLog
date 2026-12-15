package io.github.typekmt.spinlog.data.repository

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.withTransaction
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.parser.SpotifyHistoryParser
import io.github.typekmt.spinlog.data.local.ImportBatchEntity
import io.github.typekmt.spinlog.data.local.SpinLogDatabase
import io.github.typekmt.spinlog.data.local.toDomain
import io.github.typekmt.spinlog.data.local.toEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

data class ImportOutcome(
    val sourceDisplayName: String,
    val filesProcessed: Int,
    val validRecordCount: Int,
    val insertedCount: Int,
    val duplicateSkippedCount: Int,
    val invalidRecordCount: Int
)

class SpinLogRepository(
    private val database: SpinLogDatabase,
    private val parser: SpotifyHistoryParser = SpotifyHistoryParser()
) {
    private val dao = database.spinLogDao()

    fun observeAllRecords(): Flow<List<NormalizedPlaybackRecord>> =
        dao.observeAllRecords().map { list -> list.map { it.toDomain() } }

    fun observeImportBatches(): Flow<List<ImportBatchEntity>> =
        dao.observeImportBatches()

    suspend fun importFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
        onProgress: (processedValidRecords: Int) -> Unit = {}
    ): ImportOutcome = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(contentResolver, uri) ?: "spotify_export"
        val isZip = displayName.endsWith(".zip", ignoreCase = true) ||
            contentResolver.getType(uri)?.contains("zip", ignoreCase = true) == true

        var insertedTotal = 0
        var processedValid = 0

        val parseSummary = contentResolver.openInputStream(uri)?.use { inputStream ->
            val onBatch: (List<NormalizedPlaybackRecord>) -> Unit = { batch ->
                val entities = batch.map { it.toEntity() }
                val rowIds = runBlocking {
                    database.withTransaction {
                        dao.insertRecordsIgnoreDuplicates(entities)
                    }
                }
                insertedTotal += rowIds.count { it != -1L }
                processedValid += batch.size
                onProgress(processedValid)
            }

            if (isZip) {
                parser.parseZipStream(inputStream = inputStream, onBatch = onBatch)
            } else {
                parser.parseJsonStream(
                    inputStream = inputStream,
                    fileNameHint = displayName,
                    onBatch = onBatch
                )
            }
        } ?: error("選択されたファイルを開けませんでした。")

        val duplicateSkipped = (parseSummary.validRecordCount - insertedTotal).coerceAtLeast(0)
        dao.insertImportBatch(
            ImportBatchEntity(
                importedAtEpochMs = System.currentTimeMillis(),
                sourceDisplayName = displayName,
                filesProcessed = parseSummary.filesProcessed,
                validRecordCount = parseSummary.validRecordCount,
                insertedCount = insertedTotal,
                duplicateSkippedCount = duplicateSkipped,
                invalidRecordCount = parseSummary.invalidRecordCount
            )
        )

        ImportOutcome(
            sourceDisplayName = displayName,
            filesProcessed = parseSummary.filesProcessed,
            validRecordCount = parseSummary.validRecordCount,
            insertedCount = insertedTotal,
            duplicateSkippedCount = duplicateSkipped,
            invalidRecordCount = parseSummary.invalidRecordCount
        )
    }

    suspend fun clearAllData() = withContext(Dispatchers.IO) {
        database.withTransaction {
            dao.clearAllRecords()
            dao.clearAllImportBatches()
        }
    }

    private fun resolveDisplayName(contentResolver: ContentResolver, uri: Uri): String? {
        return contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }
}
