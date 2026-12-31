package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.alias.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.nio.file.Files

class IsolatedAliasStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val entry = AliasEntry("a".repeat(64), AliasField.ALBUM, "架空作品")

    @Test fun persistsOnlyAliasSidecarAndSupportsReopen() {
        val dir = folder.newFolder().toPath()
        val unrelated = dir.resolve("separate-history-fixture")
        Files.writeString(unrelated, "synthetic old history")
        val store = IsolatedAliasStore(dir)
        assertEquals(emptyList<AliasEntry>(), store.read())
        store.save(emptyList(), listOf(entry))
        assertEquals(listOf(entry), IsolatedAliasStore(dir).read())
        store.save(listOf(entry), emptyList())
        assertEquals(emptyList<AliasEntry>(), store.read())
        assertEquals("synthetic old history", Files.readString(unrelated))
        assertTrue(Files.list(dir).use { paths -> paths.noneMatch { it.fileName.toString().endsWith(".tmp") } })
    }

    @Test fun staleAndInvalidWriteLeavePreviousSnapshotIntact() {
        val store = IsolatedAliasStore(folder.newFolder().toPath())
        store.save(emptyList(), listOf(entry))
        assertThrows(IllegalStateException::class.java) { store.save(emptyList(), emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { store.save(listOf(entry), listOf(entry, entry)) }
        assertEquals(listOf(entry), store.read())
    }

    @Test fun corruptAndUnknownVersionFilesAreNotSilentlyReplaced() {
        val dir = folder.newFolder().toPath()
        val file = dir.resolve("display-names-v1.json")
        val store = IsolatedAliasStore(dir)
        for (body in listOf("broken", """["spinlog-aliases-v2",[]]""")) {
            Files.writeString(file, body)
            assertThrows(IllegalArgumentException::class.java) { store.read() }
            assertThrows(IllegalArgumentException::class.java) { store.save(emptyList(), listOf(entry)) }
            assertEquals(body, Files.readString(file))
        }
    }

    @Test fun streamReadEnforcesByteBoundAndReturnsOnlyDecodedEntries() {
        assertThrows(IllegalArgumentException::class.java) {
            ByteArrayInputStream(ByteArray(AliasTransfer.MAX_BYTES + 1)).use(::readAliasEntries)
        }
        assertEquals(listOf(entry), AliasTransfer.encode(listOf(entry)).inputStream().use(::readAliasEntries))
    }
}
