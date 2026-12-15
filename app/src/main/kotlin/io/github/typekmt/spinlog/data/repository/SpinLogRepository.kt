package io.github.typekmt.spinlog.data.repository

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.withTransaction
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.parser.ImportErrorCode
import io.github.typekmt.spinlog.core.parser.ImportException
import io.github.typekmt.spinlog.core.parser.SpotifyHistoryParser
import io.github.typekmt.spinlog.data.local.ImportBatchEntity
import io.github.typekmt.spinlog.data.local.SpinLogDatabase
import io.github.typekmt.spinlog.data.local.toDomain
import io.github.typekmt.spinlog.data.local.toEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream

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
    private val dbWriteMutex = Mutex()

    fun observeAllRecords(): Flow<List<NormalizedPlaybackRecord>> =
        dao.observeAllRecords().map { list -> list.map { it.toDomain() } }

    fun observeImportBatches(): Flow<List<ImportBatchEntity>> =
        dao.observeImportBatches()

    suspend fun importFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
        onProgress: (processedValidRecords: Int) -> Unit = {}
    ): ImportOutcome = withContext(Dispatchers.IO) {
        val displayName = sanitizeDisplayName(resolveDisplayName(contentResolver, uri))
        val isZip = displayName.endsWith(".zip", ignoreCase = true) ||
            contentResolver.getType(uri)?.contains("zip", ignoreCase = true) == true

        val stream = contentResolver.openInputStream(uri)
            ?: throw ImportException(ImportErrorCode.CANNOT_OPEN_FILE)

        stream.use { inputStream ->
            importFromStream(
                inputStream = inputStream,
                displayName = displayName,
                isZip = isZip,
                onProgress = onProgress
            )
        }
    }

    /**
     * Atomically imports an entire ZIP or JSON stream inside a single Room transaction.
     * - Guarded by [dbWriteMutex] so import and [clearAllData] never interleave.
     * - Any failure or coroutine cancellation rolls back every inserted record and the batch log,
     *   preserving pre-existing database rows untouched.
     */
    suspend fun importFromStream(
        inputStream: InputStream,
        displayName: String,
        isZip: Boolean,
        batchSize: Int = 1_000,
        onProgress: (processedValidRecords: Int) -> Unit = {}
    ): ImportOutcome = withContext(Dispatchers.IO) {
        val safeName = sanitizeDisplayName(displayName)
        dbWriteMutex.withLock {
            try {
                database.withTransaction {
                    var insertedTotal = 0
                    var processedValid = 0

                    val onBatch: suspend (List<NormalizedPlaybackRecord>) -> Unit = { batch ->
                        val entities = batch.map { it.toEntity() }
                        val rowIds = dao.insertRecordsIgnoreDuplicates(entities)
                        insertedTotal += rowIds.count { it != -1L }
                        processedValid += batch.size
                        onProgress(processedValid)
                    }

                    val parseSummary = if (isZip) {
                        parser.parseZipStream(
                            inputStream = inputStream,
                            batchSize = batchSize,
                            onBatch = onBatch
                        )
                    } else {
                        parser.parseJsonStream(
                            inputStream = inputStream,
                            fileNameHint = safeName,
                            batchSize = batchSize,
                            onBatch = onBatch
                        )
                    }

                    val duplicateSkipped = (parseSummary.validRecordCount - insertedTotal).coerceAtLeast(0)
                    dao.insertImportBatch(
                        ImportBatchEntity(
                            importedAtEpochMs = System.currentTimeMillis(),
                            sourceDisplayName = safeName,
                            filesProcessed = parseSummary.filesProcessed,
                            validRecordCount = parseSummary.validRecordCount,
                            insertedCount = insertedTotal,
                            duplicateSkippedCount = duplicateSkipped,
                            invalidRecordCount = parseSummary.invalidRecordCount
                        )
                    )

                    ImportOutcome(
                        sourceDisplayName = safeName,
                        filesProcessed = parseSummary.filesProcessed,
                        validRecordCount = parseSummary.validRecordCount,
                        insertedCount = insertedTotal,
                        duplicateSkippedCount = duplicateSkipped,
                        invalidRecordCount = parseSummary.invalidRecordCount
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImportException) {
                throw e
            } catch (e: Exception) {
                throw ImportException(ImportErrorCode.IO_ERROR, e)
            }
        }
    }

    suspend fun clearAllData() = withContext(Dispatchers.IO) {
        dbWriteMutex.withLock {
            database.withTransaction {
                dao.clearAllRecords()
                dao.clearAllImportBatches()
            }
        }
    }

    private fun resolveDisplayName(contentResolver: ContentResolver, uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        } catch (_: Exception) {
            null
        }
    }

    private fun sanitizeDisplayName(raw: String?): String {
        val base = raw?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()
        return base?.takeIf { it.isNotEmpty() }?.take(120) ?: "spotify_export"
    }
}
