package io.github.typekmt.spinlog.ui.components

import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal sealed interface ListeningDiaryItem {
    val key: String

    data class Day(val title: String, val firstRecordHash: String) : ListeningDiaryItem {
        override val key: String get() = "diary-day-$firstRecordHash"
    }

    data class Play(val record: NormalizedPlaybackRecord, val time: String) : ListeningDiaryItem {
        override val key: String get() = "dd-play-${record.recordHash}"
    }
}

private val diaryDate = DateTimeFormatter.ofPattern("uuuu年M月d日（E）", Locale.JAPAN)
private val diaryTime = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.JAPAN)
private val diaryRepeatedTime = DateTimeFormatter.ofPattern("HH:mm:ss XXX", Locale.JAPAN)

/**
 * Draws sections over the existing ordered recent slice (maximum set by the report).
 * It never filters, deduplicates, sorts, or claims these are all the plays that day.
 */
internal fun listeningDiary(
    orderedRecords: List<NormalizedPlaybackRecord>,
    zoneId: ZoneId
): List<ListeningDiaryItem> = buildList {
    var lastDate: LocalDate? = null
    for (record in orderedRecords) {
        val local = Instant.ofEpochMilli(record.playedAtEpochMs).atZone(zoneId)
        val date = local.toLocalDate()
        if (lastDate != date) {
            add(ListeningDiaryItem.Day(diaryDate.format(date), record.recordHash))
            lastDate = date
        }
        val clock = if (zoneId.rules.getValidOffsets(local.toLocalDateTime()).size > 1) {
            diaryRepeatedTime
        } else {
            diaryTime
        }
        add(ListeningDiaryItem.Play(record, clock.format(local)))
    }
}
