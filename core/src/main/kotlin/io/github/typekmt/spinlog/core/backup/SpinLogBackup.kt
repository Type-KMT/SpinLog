package io.github.typekmt.spinlog.core.backup

import io.github.typekmt.spinlog.core.alias.AliasEntry
import io.github.typekmt.spinlog.core.alias.AliasTransfer
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.parser.ZipIntegrityObserverInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CopyableThrowable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.CoroutineContext
import kotlin.math.min

internal data class BackupImport(
    val id: Long, val importedAtEpochMs: Long, val files: Int, val valid: Int,
    val inserted: Int, val duplicates: Int, val invalid: Int
)

internal data class BackupFilters(
    val over30s: Boolean, val podcasts: Boolean, val videos: Boolean, val audiobooks: Boolean,
    val sort: RankingSortMetric
)

internal data class BackupMetadata(
    val imports: List<BackupImport>, val filters: BackupFilters, val aliases: List<AliasEntry>
)

@OptIn(ExperimentalCoroutinesApi::class)
internal class BackupRejected : IllegalArgumentException("Invalid SpinLog backup"), CopyableThrowable<BackupRejected> {
    override fun createCopy(): BackupRejected? = null
}

/** Local unencrypted codec. It does not restore, overwrite, discover, or share application data. */
internal object SpinLogBackup {
    const val MAX_ROWS = 1_000_000
    const val MAX_ARCHIVE_BYTES = 512L * 1024 * 1024
    const val MAX_HISTORY_BYTES = 2L * 1024 * 1024 * 1024
    const val MAX_RECORD_BYTES = 64 * 1024
    private const val BUFFER = 64 * 1024
    private const val MAX_IMPORT_BYTES = 512 * 1024
    private const val MAX_FILTER_BYTES = 512
    private const val MAX_CENTRAL_BYTES = 16_384L
    private const val NEWLINE = 10
    private val header = "spinlog-backup-v1\n".encodeToByteArray()
    private val entryNames = listOf("version.txt", "history.ndjson", "imports.json", "filters.json", "aliases.json", "sha256.txt")

    /** Source must be a consistent snapshot, ordered by its existing recordHash (ASCII ascending). */
    suspend fun prepareExport(
        privateParent: Path,
        rows: Sequence<NormalizedPlaybackRecord>,
        metadata: BackupMetadata
    ): Verified = prepare(privateParent) { stage ->
        val context = currentCoroutineContext()
        ZipOutputStream(CappedOutput(Files.newOutputStream(stage), MAX_ARCHIVE_BYTES)).use { zip ->
            val checks = ArrayList<String>(4)
            fun put(index: Int, data: ByteArray) {
                zip.putNextEntry(ZipEntry(entryNames[index]))
                zip.write(data)
                zip.closeEntry()
                if (index in 2..4) checks += sha256().digest(data).hex()
            }
            put(0, header)
            zip.putNextEntry(ZipEntry(entryNames[1]))
            val digest = sha256()
            val cap = CappedOutput(zip, MAX_HISTORY_BYTES)
            var previous: String? = null
            var count = 0
            for (row in rows) {
                context.ensureActive()
                require(count < MAX_ROWS)
                BackupJson.validateRecord(row, previous)
                val line = BackupJson.writeRecord(row)
                require(line.size in 1..MAX_RECORD_BYTES)
                cap.write(line)
                cap.write(NEWLINE)
                digest.update(line)
                digest.update(NEWLINE.toByte())
                previous = row.recordHash
                count++
            }
            zip.closeEntry()
            checks += digest.digest().hex()
            BackupJson.validateImports(metadata.imports, count)
            put(2, BackupJson.writeImports(metadata.imports).also { require(it.size <= MAX_IMPORT_BYTES) })
            put(3, BackupJson.writeFilters(metadata.filters))
            put(4, AliasTransfer.encode(metadata.aliases))
            put(5, checks.joinToString("\n", postfix = "\n").encodeToByteArray())
        }
    }

    /** Copies to a private file before decoding. The caller owns and closes input. */
    suspend fun openVerified(privateParent: Path, input: InputStream): Verified = prepare(privateParent) { stage ->
        Files.newOutputStream(stage).use { out -> copyBounded(input, out, MAX_ARCHIVE_BYTES) }
    }

    /**
     * Lifetime-scoped private archive. Close in finally/use. Do not call methods concurrently.
     * Replay is for an isolated staging importer only, never a live database, and may fail after N rows.
     */
    class Verified internal constructor(private val path: Path, private val result: Validated) : AutoCloseable {
        val rowCount: Int get() = result.rows
        val metadata: BackupMetadata get() = result.metadata
        val archiveBytes: Long get() = result.archiveBytes
        private var closed = false

        suspend fun replayIntoStaging(appendToPrivateStage: suspend (NormalizedPlaybackRecord) -> Unit) = onIo {
            require(!closed)
            require(validate(path, appendToPrivateStage) == result)
        }

        /** Destination can be partial on I/O failure; never copy over the only existing backup. */
        suspend fun copyTo(output: OutputStream) = onIo {
            require(!closed)
            Files.newInputStream(path).use { input ->
                require(copyBounded(input, output, MAX_ARCHIVE_BYTES) == result.archiveBytes)
            }
        }

        override fun close() {
            if (!closed) {
                removeStage(path)
                closed = true
            }
        }
    }

    internal data class Validated(
        val rows: Int, val metadata: BackupMetadata, val checks: String, val archiveBytes: Long
    )

    private suspend fun prepare(parent: Path, create: suspend (Path) -> Unit): Verified {
        // withContext has prompt cancellation on result delivery; track ownership until the caller receives it.
        var directory: Path? = null
        var stage: Path? = null
        var returned = false
        try {
            val result = onIo {
                require(Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS))
                val dir = Files.createTempDirectory(parent, "spinlog-", ownerOnly("rwx------"))
                directory = dir
                val file = dir.resolve("snapshot.zip")
                stage = file
                Files.createFile(file, ownerOnly("rw-------"))
                create(file)
                val verified = validate(file, null)
                Verified(file, verified)
            }
            returned = true
            return result
        } finally {
            if (!returned) {
                try {
                    stage?.let(Files::deleteIfExists)
                    directory?.let(Files::deleteIfExists)
                } catch (_: Exception) {
                    // Preserve the original rejection or cancellation; future integration owns private startup cleanup.
                }
            }
        }
    }

    private suspend fun validate(path: Path, accept: (suspend (NormalizedPlaybackRecord) -> Unit)?): Validated {
        val context = currentCoroutineContext()
        val archiveBytes = Files.size(path)
        require(archiveBytes in 1..MAX_ARCHIVE_BYTES)
        val observer = ZipIntegrityObserverInputStream(BufferedInputStream(Files.newInputStream(path), BUFFER))
        val local = ArrayList<EntrySummary>(entryNames.size)
        val checks = ArrayList<String>(4)
        lateinit var metadata: BackupMetadata
        var count = 0
        var previous: String? = null
        ZipInputStream(observer).use { zip ->
            val buffer = ByteArray(BUFFER)
            fun next(index: Int): ZipEntry {
                context.ensureActive()
                return requireNotNull(zip.nextEntry).also {
                    require(it.name == entryNames[index] && it.method in setOf(ZipEntry.DEFLATED, ZipEntry.STORED))
                }
            }
            fun finish(entry: ZipEntry) {
                zip.closeEntry()
                require(entry.size >= 0 && entry.compressedSize >= 0 && entry.crc >= 0)
                local += EntrySummary(entry.name, entry.method, entry.size, entry.compressedSize, entry.crc)
            }
            fun small(index: Int, limit: Int): ByteArray {
                val entry = next(index)
                require(entry.size <= limit)
                // Do not depend on platform implementations of InputStream.readNBytes.
                val out = ByteArrayOutputStream()
                while (true) {
                    context.ensureActive()
                    val read = zip.read(buffer, 0, min(buffer.size, limit - out.size() + 1))
                    if (read < 0) break
                    require(read in 1..(limit - out.size()))
                    out.write(buffer, 0, read)
                }
                val data = out.toByteArray()
                finish(entry)
                if (index in 2..4) checks += sha256().digest(data).hex()
                return data
            }
            require(small(0, header.size).contentEquals(header))
            val history = next(1)
            val digest = sha256()
            val line = ByteArray(MAX_RECORD_BYTES)
            var lineSize = 0
            var bytes = 0L
            while (true) {
                context.ensureActive()
                val read = zip.read(buffer)
                if (read < 0) break
                bytes += read
                require(bytes <= MAX_HISTORY_BYTES)
                digest.update(buffer, 0, read)
                var start = 0
                for (end in 0..<read) {
                    if (buffer[end].toInt() != NEWLINE) continue
                    val length = end - start
                    require(length <= line.size - lineSize)
                    buffer.copyInto(line, lineSize, start, end)
                    val size = lineSize + length
                    require(size > 0 && count < MAX_ROWS)
                    context.ensureActive()
                    val row = BackupJson.readRecord(line, size)
                    BackupJson.validateRecord(row, previous)
                    accept?.invoke(row)
                    previous = row.recordHash
                    count++
                    lineSize = 0
                    start = end + 1
                }
                val remaining = read - start
                require(remaining <= line.size - lineSize)
                buffer.copyInto(line, lineSize, start, read)
                lineSize += remaining
            }
            require(lineSize == 0)
            finish(history)
            checks += digest.digest().hex()
            val imports = BackupJson.readImports(small(2, MAX_IMPORT_BYTES))
            val filters = BackupJson.readFilters(small(3, MAX_FILTER_BYTES))
            val aliases = AliasTransfer.decode(small(4, AliasTransfer.MAX_BYTES))
            val expected = checks.joinToString("\n", postfix = "\n")
            require(small(5, 4 * 65).contentEquals(expected.encodeToByteArray()))
            require(zip.nextEntry == null)
            while (observer.read(buffer) >= 0) context.ensureActive()
            observer.verifyCentralDirectoryAndEocd(entryNames.size, MAX_CENTRAL_BYTES)
            require(observer.totalBytesRead == archiveBytes)
            BackupJson.validateImports(imports, count)
            metadata = BackupMetadata(imports, filters, aliases)
        }
        ZipFile(path.toFile()).use { zip ->
            require(zip.size() == local.size && zip.comment == null)
            val entries = zip.entries()
            for (entry in local) {
                val central = entries.nextElement()
                require(entry == EntrySummary(central.name, central.method, central.size, central.compressedSize, central.crc))
            }
        }
        return Validated(count, metadata, checks.joinToString(), archiveBytes)
    }

    private data class EntrySummary(val name: String, val method: Int, val size: Long, val compressed: Long, val crc: Long)

    private suspend fun copyBounded(source: InputStream, out: OutputStream, limit: Long): Long {
        val context = currentCoroutineContext()
        val buffer = ByteArray(BUFFER)
        var size = 0L
        while (true) {
            context.ensureActive()
            val count = source.read(buffer, 0, min(buffer.size.toLong(), limit - size + 1).toInt())
            if (count < 0) return size
            require(count > 0 && count <= limit - size)
            out.write(buffer, 0, count)
            size += count
        }
    }

    private class CappedOutput(delegate: OutputStream, private val limit: Long) : FilterOutputStream(delegate) {
        private var count = 0L
        override fun write(value: Int) {
            require(count < limit)
            out.write(value)
            count++
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            require(length <= limit - count)
            out.write(bytes, offset, length)
            count += length
        }
    }

    private fun ownerOnly(bits: String) = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(bits))

    private fun removeStage(path: Path) {
        try {
            Files.deleteIfExists(path)
            Files.deleteIfExists(path.parent)
        } catch (_: Exception) {
            throw IllegalStateException("Could not remove private SpinLog backup stage")
        }
    }

    private fun sha256() = MessageDigest.getInstance("SHA-256")
    private fun ByteArray.hex() = buildString(size * 2) {
        for (byte in this@hex) {
            val b = byte.toInt() and 255
            append("0123456789abcdef"[b ushr 4])
            append("0123456789abcdef"[b and 15])
        }
    }

    private suspend fun <T> onIo(action: suspend CoroutineContext.() -> T): T = withContext(Dispatchers.IO) {
        try {
            coroutineContext.ensureActive()
            coroutineContext.action()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Do not retain filenames, raw history values or JSON reader diagnostics in errors.
            throw BackupRejected()
        }
    }
}
