package io.github.typekmt.spinlog.core.alias

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import java.io.IOException
import java.io.StringReader
import java.io.StringWriter

/**
 * Unencrypted UTF-8 JSON: ["spinlog-aliases-v1", [[memberToken, field, value], ...]].
 * Private data: even hashed tokens are linkable. No source history, timestamp or account ID.
 * Limit the input stream BEFORE buffering. Decoding never applies or overwrites preferences.
 */
object AliasTransfer {
    const val MAX_BYTES = 4 * 1024 * 1024
    const val MAX_ENTRIES = 5_000
    private const val HEADER = "spinlog-aliases-v1"

    fun encode(entries: Collection<AliasEntry>): ByteArray {
        require(entries.size <= MAX_ENTRIES)
        val seen = mutableSetOf<Pair<String, AliasField>>()
        val out = StringWriter()
        JsonWriter(out).use { writer ->
            writer.beginArray().value(HEADER).beginArray()
            for (entry in entries) {
                require(seen.add(entry.token to entry.field))
                writer.beginArray().value(entry.token).value(entry.field.name).value(entry.value).endArray()
            }
            writer.endArray().endArray()
        }
        return out.toString().encodeToByteArray().also { require(it.size <= MAX_BYTES) }
    }

    fun decode(bytes: ByteArray): List<AliasEntry> {
        require(bytes.size in 1..MAX_BYTES)
        // Drop raw exception messages: even a malformed field may contain a private name.
        try {
            val rows = mutableListOf<AliasEntry>()
            val seen = mutableSetOf<Pair<String, AliasField>>()
            JsonReader(StringReader(bytes.decodeToString(throwOnInvalidSequence = true))).use { reader ->
                reader.strictness = Strictness.STRICT
                reader.beginArray()
                require(reader.string() == HEADER)
                reader.beginArray()
                while (reader.hasNext()) {
                    require(rows.size < MAX_ENTRIES)
                    reader.beginArray()
                    val token = reader.string()
                    val field = AliasField.valueOf(reader.string())
                    val value = reader.string()
                    reader.endArray()
                    require(seen.add(token to field))
                    rows += AliasEntry(token, field, value)
                }
                reader.endArray()
                reader.endArray()
                require(reader.peek() == JsonToken.END_DOCUMENT)
            }
            return rows
        } catch (_: IOException) {
            throw IllegalArgumentException("Invalid display name file")
        } catch (_: IllegalStateException) {
            throw IllegalArgumentException("Invalid display name file")
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid display name file")
        }
    }

    private fun JsonReader.string(): String {
        require(peek() == JsonToken.STRING)
        return nextString()
    }
}
