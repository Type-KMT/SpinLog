package io.github.typekmt.spinlog.core.backup

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.system.measureNanoTime

/** Local JVM-only benchmark. Never reads files outside its owner-only temp directory. */
object SpinLogBackupBenchmark {
    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        val count = args.single().toInt()
        require(count in 1..SpinLogBackup.MAX_ROWS)
        val directory = Files.createTempDirectory("spinlog-synth-").also {
            Files.setPosixFilePermissions(it, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"))
        }
        val export = directory.resolve("synthetic.zip")
        try {
            // One 8-MB primitive array at 1M. Duplicating the full history in memory
            // to sort it would measure fixture storage, not the streaming codec.
            fun encode(index: Int) =
                ((syntheticRecord(index).recordHash.take(10).toLong(16) shl 20) or index.toLong()) xor Long.MIN_VALUE
            val keys = LongArray(count) { encode(it) }
            keys.sort()
            fun prefix(value: Long) = value ushr 20
            fun id(value: Long) = (value and ((1L shl 20) - 1)).toInt()
            val source = sequence {
                var i = 0
                while (i < keys.size) {
                    val start = i++
                    while (i < keys.size && prefix(keys[start]) == prefix(keys[i])) i++
                    if (i == start + 1) yield(syntheticRecord(id(keys[start])))
                    else yieldAll((start..<i).map { syntheticRecord(id(keys[it])) }.sortedBy { it.recordHash })
                }
            }
            val writeNs = measureNanoTime {
                SpinLogBackup.prepareExport(directory, source, syntheticMetadata(count)).use { stage ->
                    check(stage.rowCount == count)
                    Files.newOutputStream(export).use { stage.copyTo(it) }
                }
            }
            var replayed = 0
            var previous = ""
            val readNs = measureNanoTime {
                Files.newInputStream(export).use { input ->
                    SpinLogBackup.openVerified(directory, input).use { stage ->
                        check(stage.rowCount == count)
                        stage.replayIntoStaging { row ->
                            check(row.recordHash > previous && row.connCountry == null)
                            previous = row.recordHash
                            replayed++
                        }
                    }
                }
            }
            check(replayed == count)
            println("rows=" + count + " zipBytes=" + Files.size(export) + " exportMs=" + writeNs / 1_000_000 +
                " verifyReplayMs=" + readNs / 1_000_000 + " maxHeapBytes=" + Runtime.getRuntime().maxMemory())
        } finally {
            Files.deleteIfExists(export)
            Files.deleteIfExists(directory)
        }
        Unit
    }
}
