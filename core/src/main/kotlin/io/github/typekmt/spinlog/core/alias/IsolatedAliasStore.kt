package io.github.typekmt.spinlog.core.alias

import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Read before decoding; use this instead of unbounded readBytes() for a selected document. */
fun readAliasEntries(input: InputStream): List<AliasEntry> {
    val buffer = ByteArray(8192)
    val result = ByteArrayOutputStream()
    while (true) {
        val count = input.read(buffer)
        if (count == -1) break
        require(count > 0 && count <= AliasTransfer.MAX_BYTES - result.size())
        result.write(buffer, 0, count)
    }
    return AliasTransfer.decode(result.toByteArray())
}

/**
 * Alias-only persistence candidate. Not wired into the app archive/session.
 * Caller supplies a private, dedicated existing directory and coordinates broader
 * archive generation/reset separately. File replacement never touches history.
 * Filesystems lacking same-directory atomic rename leave the old file untouched.
 * No assertion of directory durability after sudden power loss.
 */
class IsolatedAliasStore(private val directory: Path) {
    private val file = directory.resolve("display-names-v1.json")

    @Synchronized
    fun read(): List<AliasEntry> =
        if (Files.notExists(file)) emptyList() else Files.newInputStream(file).use(::readAliasEntries)

    /**
     * Preflight the previous bytes, then replace only if the caller still has the same snapshot.
     * Caller can re-read after a conflict; prior bytes that don't decode are never overwritten.
     * Same process only, one store instance per directory; no cross-process lock.
     */
    @Synchronized
    fun save(expected: List<AliasEntry>, replacement: List<AliasEntry>) {
        check(read() == expected) { "Display names changed before save" }
        val bytes = AliasTransfer.encode(replacement)
        val temporary = Files.createTempFile(directory, "alias-", ".tmp")
        try {
            FileOutputStream(temporary.toFile()).use { stream ->
                stream.write(bytes)
                stream.fd.sync()
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}
