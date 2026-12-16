package io.github.typekmt.spinlog.ui.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.ui.MainUiState
import io.github.typekmt.spinlog.ui.components.customArchiveNote
import io.github.typekmt.spinlog.ui.components.listeningDurationLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

data class WrappedRankEntry(
    val title: String,
    val metricText: String
)

/**
 * Strictly sanitized summary snapshot for local Wrapped PNG rendering.
 * Never contains IP addresses, usernames, file paths, or raw play timestamps.
 * Contains song/artist titles and aggregated listening statistics.
 */
data class WrappedCardData(
    val periodTitle: String,
    val filterSummary: String,
    val totalHoursText: String,
    val totalPlaysText: String,
    val uniqueArtistsText: String,
    val uniqueTracksText: String,
    val peakHourText: String?,
    val peakWeekdayText: String?,
    val topDeviceText: String?,
    val topArtists: List<WrappedRankEntry>,
    val topTracks: List<WrappedRankEntry>,
    val periodRangeText: String? = null,
    val aggregatesOnly: Boolean = false
)

internal class WrappedExportOpenException(
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

internal class WrappedExportRenderException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)

/**
 * 100% local, zero-network Android Canvas renderer for SpinLog Wrapped share PNGs.
 */
object WrappedImageRenderer {

    const val IMAGE_WIDTH: Int = 1080
    const val IMAGE_HEIGHT: Int = 1350
    internal const val PAGE_PADDING: Float = 64f
    internal const val COLUMN_GAP: Float = 24f
    internal const val RANK_COLUMN_WIDTH: Float = (IMAGE_WIDTH - PAGE_PADDING * 2f - COLUMN_GAP) / 2f
    internal const val RANK_TEXT_START_OFFSET: Float = 68f
    internal const val RANK_TEXT_END_PADDING: Float = 24f
    internal const val RANK_TEXT_MAX_WIDTH: Float =
        RANK_COLUMN_WIDTH - RANK_TEXT_START_OFFSET - RANK_TEXT_END_PADDING

    private val DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.US)

    fun buildCardData(state: MainUiState, aggregatesOnly: Boolean = false): WrappedCardData? {
        val summary = state.summary ?: return null
        if (state.periodSelection is PeriodSelection.CustomRange && state.archiveMonths.isEmpty()) return null
        val zoneId = state.filter.zoneId
        val periodTitle = when (val p = state.periodSelection) {
            PeriodSelection.AllTime -> "全期間"
            PeriodSelection.Last30Days -> "直近30日"
            PeriodSelection.Last90Days -> "直近90日"
            PeriodSelection.Last365Days -> "直近365日"
            is PeriodSelection.SpecificYear -> "${p.year}年"
            is PeriodSelection.CustomRange -> "指定期間"
        }
        val periodRangeText = when (val p = state.periodSelection) {
            PeriodSelection.Last30Days,
            PeriodSelection.Last90Days,
            PeriodSelection.Last365Days -> {
                val start = state.filter.startEpochMs
                val end = state.filter.endEpochMs ?: state.archiveLatestEpochMs
                if (start != null && end != null) {
                    val s = Instant.ofEpochMilli(start).atZone(zoneId).format(DATE_FORMATTER)
                    val e = Instant.ofEpochMilli(end).atZone(zoneId).format(DATE_FORMATTER)
                    "$s–$e（アーカイブ最新基準）"
                } else {
                    "アーカイブ最新基準"
                }
            }
            PeriodSelection.AllTime -> {
                val start = state.archiveEarliestEpochMs
                val end = state.archiveLatestEpochMs
                if (start != null && end != null) {
                    val s = Instant.ofEpochMilli(start).atZone(zoneId).format(DATE_FORMATTER)
                    val e = Instant.ofEpochMilli(end).atZone(zoneId).format(DATE_FORMATTER)
                    "$s–$e（アーカイブ全期間）"
                } else {
                    null
                }
            }
            is PeriodSelection.SpecificYear -> "${p.year}/01/01–${p.year}/12/31"
            is PeriodSelection.CustomRange -> buildString {
                append("${p.first.format(DATE_FORMATTER)}–${p.last.format(DATE_FORMATTER)}")
                customArchiveNote(p, zoneId, state.archiveEarliestEpochMs, state.archiveLatestEpochMs)?.let {
                    append(" ・ "); append(it)
                }
            }
        }

        val sortLabel = when (state.rankingSortMetric) {
            RankingSortMetric.BY_TIME -> "順位基準: 再生時間順"
            RankingSortMetric.BY_PLAYS -> "順位基準: 再生回数順"
        }
        val filterParts = buildList {
            if (state.filter.minMsPlayed > 0L) add("${state.filter.minMsPlayed / 1000L}秒以上") else add("全再生")
            if (state.filter.includePodcasts) add("ポッドキャスト含む")
            if (!state.filter.includeVideoTracks) add("動画除く")
            if (!aggregatesOnly) add(sortLabel)
        }
        val peakHourText = state.insights?.peakHour?.let { h ->
            String.format(Locale.US, "%02d:00–%02d:59", h, h)
        }
        val peakWeekdayText = state.insights?.peakWeekdayIso?.let(::weekdayLabelJa)
        val topDeviceText = state.deviceBreakdown.firstOrNull()?.deviceFamily?.let(::deviceLabel)

        return WrappedCardData(
            periodTitle = periodTitle,
            periodRangeText = periodRangeText,
            filterSummary = filterParts.joinToString(" ・ "),
            totalHoursText = listeningDurationLabel(summary.totalMsPlayed),
            totalPlaysText = String.format(Locale.US, "%,d 回", summary.totalPlays),
            uniqueArtistsText = String.format(Locale.US, "%,d 組", summary.uniqueCreators),
            uniqueTracksText = String.format(Locale.US, "%,d 曲", summary.uniqueTitles),
            peakHourText = peakHourText.takeUnless { aggregatesOnly },
            peakWeekdayText = peakWeekdayText.takeUnless { aggregatesOnly },
            topDeviceText = topDeviceText.takeUnless { aggregatesOnly },
            aggregatesOnly = aggregatesOnly,
            topArtists = (if (aggregatesOnly) emptyList() else state.topArtists.take(5)).map { item ->
                WrappedRankEntry(
                    title = item.title,
                    metricText = String.format(Locale.US, "%s / %d回", listeningDurationLabel(item.totalMsPlayed), item.playCount)
                )
            },
            topTracks = (if (aggregatesOnly) emptyList() else state.topTracks.take(5)).map { item ->
                WrappedRankEntry(
                    title = item.title,
                    metricText = String.format(Locale.US, "%s / %d回", listeningDurationLabel(item.totalMsPlayed), item.playCount)
                )
            }
        )
    }

    fun renderWrappedBitmap(data: WrappedCardData): Bitmap {
        val bitmap = Bitmap.createBitmap(IMAGE_WIDTH, IMAGE_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // 1. Deep expressive dark gradient background
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                IMAGE_WIDTH.toFloat(),
                IMAGE_HEIGHT.toFloat(),
                intArrayOf(
                    Color.parseColor("#101D21"),
                    Color.parseColor("#113E3C"),
                    Color.parseColor("#203238")
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, IMAGE_WIDTH.toFloat(), IMAGE_HEIGHT.toFloat(), bgPaint)

        // Subtle accent glow circles
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(35, 134, 213, 195)
        }
        canvas.drawCircle(940f, 160f, 260f, glowPaint)
        canvas.drawCircle(140f, 1180f, 220f, glowPaint)

        // 2. Header
        val pad = PAGE_PADDING
        val fullContentWidth = IMAGE_WIDTH - pad * 2f
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFE48C")
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("SPINLOG WRAPPED", pad, 102f, brandPaint)

        val periodPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 62f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(fitTextToWidth(data.periodTitle, periodPaint, fullContentWidth), pad, 174f, periodPaint)

        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C0CDD0")
            textSize = 24f
        }
        val rangeLine = data.periodRangeText?.takeIf { it.isNotBlank() }
        if (rangeLine != null) {
            canvas.drawText(fitTextToWidth(rangeLine, subtitlePaint, fullContentWidth), pad, 214f, subtitlePaint)
            canvas.drawText(fitTextToWidth(data.filterSummary, subtitlePaint, fullContentWidth), pad, 248f, subtitlePaint)
        } else {
            canvas.drawText(fitTextToWidth(data.filterSummary, subtitlePaint, fullContentWidth), pad, 226f, subtitlePaint)
        }

        // 3. Hero metrics 2x2 grid
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 22, 34, 41)
        }
        val cardStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.argb(92, 134, 213, 195)
        }
        val metricLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B7CFD3")
            textSize = 24f
        }
        val metricValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 44f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        val gap = COLUMN_GAP
        val colWidth = RANK_COLUMN_WIDTH
        val statCardHeight = 132f
        val gridTop = 280f

        val stats = listOf(
            "合計再生時間" to data.totalHoursText,
            "合計再生回数" to data.totalPlaysText,
            "アーティスト数" to data.uniqueArtistsText,
            "ユニーク楽曲数" to data.uniqueTracksText
        )
        stats.forEachIndexed { idx, (label, value) ->
            val col = idx % 2
            val row = idx / 2
            val left = pad + col * (colWidth + gap)
            val top = gridTop + row * (statCardHeight + gap)
            val rect = RectF(left, top, left + colWidth, top + statCardHeight)
            canvas.drawRoundRect(rect, 28f, 28f, cardPaint)
            canvas.drawRoundRect(rect, 28f, 28f, cardStroke)
            canvas.drawText(label, left + 28f, top + 44f, metricLabelPaint)
            canvas.drawText(
                fitTextToWidth(value, metricValuePaint, colWidth - 56f),
                left + 28f,
                top + 100f,
                metricValuePaint
            )
        }

        // 4. Highlights strip (peak hour, peak weekday, top device)
        val stripTop = gridTop + 2 * statCardHeight + 2 * gap
        val stripRect = RectF(pad, stripTop, IMAGE_WIDTH - pad, stripTop + 88f)
        canvas.drawRoundRect(stripRect, 24f, 24f, cardPaint)
        val highlightParts = buildList {
            if (!data.aggregatesOnly) {
                data.peakHourText?.let { add("ピーク時間帯: $it") }
                data.peakWeekdayText?.let { add("最多曜日: $it") }
                data.topDeviceText?.let { add("主力端末: $it") }
            }
        }
        val stripText = if (highlightParts.isEmpty()) {
            if (data.aggregatesOnly) "集計だけを表示" else "ローカル再生履歴サマリー"
        } else {
            highlightParts.joinToString("  •  ")
        }
        val stripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F6F3E8")
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(
            fitTextToWidth(stripText, stripPaint, fullContentWidth - 56f),
            pad + 28f,
            stripTop + 54f,
            stripPaint
        )

        // 5. Top 5 Artists & Top 5 Tracks side-by-side cards
        val rankTop = stripTop + 88f + 26f
        val rankHeight = 524f
        if (data.aggregatesOnly) {
            val rect = RectF(pad, rankTop, IMAGE_WIDTH - pad, rankTop + rankHeight)
            canvas.drawRoundRect(rect, 28f, 28f, cardPaint)
            canvas.drawRoundRect(rect, 28f, 28f, cardStroke)
            canvas.drawText(
                fitTextToWidth("私の聴取記録", metricValuePaint, fullContentWidth - 64f),
                pad + 32f, rankTop + 98f, metricValuePaint
            )
            canvas.drawText(
                fitTextToWidth("曲名・歌手名・ピーク時間・端末名は非表示", metricLabelPaint, fullContentWidth - 64f),
                pad + 32f, rankTop + 158f, metricLabelPaint
            )
        } else {
            drawRankingColumn(
                canvas = canvas,
                rect = RectF(pad, rankTop, pad + colWidth, rankTop + rankHeight),
                title = "TOP 5 ARTISTS",
                entries = data.topArtists,
                cardPaint = cardPaint,
                strokePaint = cardStroke
            )
            drawRankingColumn(
                canvas = canvas,
                rect = RectF(pad + colWidth + gap, rankTop, IMAGE_WIDTH - pad, rankTop + rankHeight),
                title = "TOP 5 TRACKS",
                entries = data.topTracks,
                cardPaint = cardPaint,
                strokePaint = cardStroke
            )
        }

        // 6. Privacy-safe footer
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#A9BBC0")
            textSize = 21f
        }
        canvas.drawText(
            fitTextToWidth(
                "Generated locally on-device with SpinLog (no IP or account ID included)",
                footerPaint,
                fullContentWidth
            ),
            pad,
            IMAGE_HEIGHT - 44f,
            footerPaint
        )

        return bitmap
    }

    suspend fun renderWrappedPng(data: WrappedCardData): ByteArray = withContext(Dispatchers.Default) {
        ensureActive()
        val bitmap = renderWrappedBitmap(data)
        try {
            ensureActive()
            val out = ByteArrayOutputStream()
            val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            if (!ok) {
                throw IllegalStateException("PNG compression failed")
            }
            out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Renders and writes PNG bytes into an already-opened [outputStream], guaranteeing
     * [outputStream] is closed on all paths (success, render failure, write/flush/close failure,
     * or coroutine cancellation).
     */
    suspend fun exportWrappedPngToStream(
        data: WrappedCardData,
        outputStream: OutputStream,
        renderer: suspend (WrappedCardData) -> ByteArray = ::renderWrappedPng
    ) = withContext(Dispatchers.IO) {
        outputStream.use { stream ->
            val bytes = try {
                renderer(data)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                throw WrappedExportRenderException("Wrapped PNG rendering failed", e)
            }
            ensureActive()
            stream.write(bytes)
            stream.flush()
        }
    }

    /**
     * Renders PNG bytes BEFORE opening the destination stream on [Dispatchers.IO],
     * guaranteeing no destination file is opened on render failure/cancellation and
     * guaranteeing [OutputStream.close] on all post-open paths.
     */
    suspend fun exportWrappedPngWithOpener(
        data: WrappedCardData,
        openStream: () -> OutputStream?,
        renderer: suspend (WrappedCardData) -> ByteArray = ::renderWrappedPng
    ) {
        val bytes = withContext(Dispatchers.Default) {
            ensureActive()
            try {
                renderer(data)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                throw WrappedExportRenderException("Wrapped PNG rendering failed", e)
            }
        }

        withContext(Dispatchers.IO) {
            ensureActive()
            val stream = try {
                openStream()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                throw WrappedExportOpenException("Failed to open output stream", e)
            } ?: throw WrappedExportOpenException("ContentResolver returned null OutputStream")

            stream.use { s ->
                ensureActive()
                s.write(bytes)
                s.flush()
            }
        }
    }

    private fun drawRankingColumn(
        canvas: Canvas,
        rect: RectF,
        title: String,
        entries: List<WrappedRankEntry>,
        cardPaint: Paint,
        strokePaint: Paint
    ) {
        canvas.drawRoundRect(rect, 28f, 28f, cardPaint)
        canvas.drawRoundRect(rect, 28f, 28f, strokePaint)

        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFE48C")
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(
            fitTextToWidth(title, headerPaint, rect.width() - 52f),
            rect.left + 26f,
            rect.top + 48f,
            headerPaint
        )

        if (entries.isEmpty()) {
            val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#A9BBC0")
                textSize = 24f
            }
            canvas.drawText("データがありません", rect.left + 26f, rect.top + 112f, emptyPaint)
            return
        }

        val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFE48C")
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val titlePaint = createRankingTitlePaint()
        val metricPaint = createRankingMetricPaint()
        val maxEntryWidth = (rect.width() - RANK_TEXT_START_OFFSET - RANK_TEXT_END_PADDING).coerceAtLeast(0f)

        var y = rect.top + 106f
        entries.take(5).forEachIndexed { idx, entry ->
            canvas.drawText("${idx + 1}.", rect.left + 26f, y, numPaint)
            canvas.drawText(
                fitTextToWidth(entry.title, titlePaint, maxEntryWidth),
                rect.left + RANK_TEXT_START_OFFSET,
                y,
                titlePaint
            )
            canvas.drawText(
                fitTextToWidth(entry.metricText, metricPaint, maxEntryWidth),
                rect.left + RANK_TEXT_START_OFFSET,
                y + 30f,
                metricPaint
            )
            y += 88f
        }
    }

    internal fun createRankingTitlePaint(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 26f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    internal fun createRankingMetricPaint(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#C0CDD0")
        textSize = 21f
    }

    /**
     * Measures rendered text width using [Paint.measureText] and trims with an ellipsis so
     * Japanese/CJK and long mixed titles never overflow [maxWidthPx] into adjacent columns.
     */
    internal fun fitTextToWidth(
        text: String,
        paint: Paint,
        maxWidthPx: Float,
        measureWidth: (String) -> Float = { paint.measureText(it) }
    ): String {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty() || maxWidthPx <= 0f) return ""
        if (measureWidth(clean) <= maxWidthPx) return clean

        val ellipsis = "…"
        val ellipsisWidth = measureWidth(ellipsis)
        if (ellipsisWidth > maxWidthPx) return ""

        // Binary search the longest prefix such that prefix + ellipsis fits within maxWidthPx
        var low = 0
        var high = clean.length
        while (low < high) {
            val mid = (low + high + 1) / 2
            val candidate = clean.substring(0, mid).trimEnd() + ellipsis
            if (measureWidth(candidate) <= maxWidthPx) {
                low = mid
            } else {
                high = mid - 1
            }
        }
        var count = low
        // Avoid splitting a UTF-16 surrogate pair
        if (count > 0 && count < clean.length && Character.isHighSurrogate(clean[count - 1])) {
            count--
        }
        var prefix = clean.substring(0, count).trimEnd()
        while (prefix.isNotEmpty() && measureWidth(prefix + ellipsis) > maxWidthPx) {
            var nextLen = prefix.length - 1
            if (nextLen > 0 && Character.isHighSurrogate(prefix[nextLen - 1])) {
                nextLen--
            }
            prefix = prefix.substring(0, nextLen).trimEnd()
        }
        return if (prefix.isEmpty()) ellipsis else prefix + ellipsis
    }

    private fun weekdayLabelJa(isoDay: Int): String = when (isoDay) {
        1 -> "月曜"
        2 -> "火曜"
        3 -> "水曜"
        4 -> "木曜"
        5 -> "金曜"
        6 -> "土曜"
        7 -> "日曜"
        else -> "-"
    }

    private fun deviceLabel(family: DeviceFamily): String = when (family) {
        DeviceFamily.ANDROID -> "Android"
        DeviceFamily.IOS -> "iOS"
        DeviceFamily.PLAYSTATION -> "PlayStation"
        DeviceFamily.TV -> "TV"
        DeviceFamily.WINDOWS -> "Windows"
        DeviceFamily.MAC -> "Mac"
        DeviceFamily.LINUX -> "Linux"
        DeviceFamily.WEB -> "Web"
        DeviceFamily.OTHER -> "Other"
    }
}
