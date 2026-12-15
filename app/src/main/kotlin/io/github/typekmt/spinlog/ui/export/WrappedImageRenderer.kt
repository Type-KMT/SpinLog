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
import io.github.typekmt.spinlog.ui.MainUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Locale

data class WrappedRankEntry(
    val title: String,
    val metricText: String
)

/**
 * Strictly sanitized summary snapshot for local Wrapped PNG rendering.
 * Never contains IP addresses, usernames, file paths, or raw play timestamps.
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
    val topTracks: List<WrappedRankEntry>
)

/**
 * 100% local, zero-network Android Canvas renderer for SpinLog Wrapped share PNGs.
 */
object WrappedImageRenderer {

    const val IMAGE_WIDTH: Int = 1080
    const val IMAGE_HEIGHT: Int = 1350

    fun buildCardData(state: MainUiState): WrappedCardData? {
        val summary = state.summary ?: return null
        val periodTitle = when (val p = state.periodSelection) {
            PeriodSelection.AllTime -> "全期間"
            PeriodSelection.Last30Days -> "直近30日"
            PeriodSelection.Last90Days -> "直近90日"
            PeriodSelection.Last365Days -> "直近365日"
            is PeriodSelection.SpecificYear -> "${p.year}年"
        }
        val filterParts = buildList {
            if (state.filter.minMsPlayed > 0L) add("30秒以上") else add("全再生")
            if (state.filter.includePodcasts) add("ポッドキャスト含む")
            if (!state.filter.includeVideoTracks) add("動画除く")
        }
        val peakHourText = state.insights?.peakHour?.let { h ->
            String.format(Locale.US, "%02d:00–%02d:59", h, h)
        }
        val peakWeekdayText = state.insights?.peakWeekdayIso?.let(::weekdayLabelJa)
        val topDeviceText = state.deviceBreakdown.firstOrNull()?.deviceFamily?.let(::deviceLabel)

        return WrappedCardData(
            periodTitle = periodTitle,
            filterSummary = filterParts.joinToString(" ・ "),
            totalHoursText = String.format(Locale.US, "%.1f h", summary.totalHours),
            totalPlaysText = String.format(Locale.US, "%,d 回", summary.totalPlays),
            uniqueArtistsText = String.format(Locale.US, "%,d 組", summary.uniqueCreators),
            uniqueTracksText = String.format(Locale.US, "%,d 曲", summary.uniqueTitles),
            peakHourText = peakHourText,
            peakWeekdayText = peakWeekdayText,
            topDeviceText = topDeviceText,
            topArtists = state.topArtists.take(5).map { item ->
                WrappedRankEntry(
                    title = item.title,
                    metricText = String.format(Locale.US, "%.1fh / %d回", item.totalHours, item.playCount)
                )
            },
            topTracks = state.topTracks.take(5).map { item ->
                WrappedRankEntry(
                    title = item.title,
                    metricText = String.format(Locale.US, "%.1fh / %d回", item.totalHours, item.playCount)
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
                    Color.parseColor("#0B1318"),
                    Color.parseColor("#102420"),
                    Color.parseColor("#0D1821")
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, IMAGE_WIDTH.toFloat(), IMAGE_HEIGHT.toFloat(), bgPaint)

        // Subtle accent glow circles
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(38, 29, 185, 84)
        }
        canvas.drawCircle(940f, 160f, 260f, glowPaint)
        canvas.drawCircle(140f, 1180f, 220f, glowPaint)

        // 2. Header
        val pad = 64f
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1ED760")
            textSize = 36f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("SPINLOG WRAPPED", pad, 108f, brandPaint)

        val periodPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 66f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(truncateText(data.periodTitle, 20), pad, 186f, periodPaint)

        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#A5C0B5")
            textSize = 26f
        }
        canvas.drawText(truncateText(data.filterSummary, 48), pad, 232f, subtitlePaint)

        // 3. Hero metrics 2x2 grid
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 22, 34, 41)
        }
        val cardStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.argb(70, 30, 215, 96)
        }
        val metricLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9DB6AC")
            textSize = 24f
        }
        val metricValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 44f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        val gap = 24f
        val colWidth = (IMAGE_WIDTH - pad * 2f - gap) / 2f
        val statCardHeight = 136f
        val gridTop = 272f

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
            canvas.drawText(label, left + 28f, top + 46f, metricLabelPaint)
            canvas.drawText(truncateText(value, 18), left + 28f, top + 104f, metricValuePaint)
        }

        // 4. Highlights strip (peak hour, peak weekday, top device)
        val stripTop = gridTop + 2 * statCardHeight + 2 * gap
        val stripRect = RectF(pad, stripTop, IMAGE_WIDTH - pad, stripTop + 92f)
        canvas.drawRoundRect(stripRect, 24f, 24f, cardPaint)
        val highlightParts = buildList {
            data.peakHourText?.let { add("ピーク時間帯: $it") }
            data.peakWeekdayText?.let { add("最多曜日: $it") }
            data.topDeviceText?.let { add("主力端末: $it") }
        }
        val stripText = if (highlightParts.isEmpty()) {
            "ローカル再生履歴サマリー"
        } else {
            highlightParts.joinToString("  •  ")
        }
        val stripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D8F5E3")
            textSize = 25f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(truncateText(stripText, 54), pad + 28f, stripTop + 56f, stripPaint)

        // 5. Top 5 Artists & Top 5 Tracks side-by-side cards
        val rankTop = stripTop + 92f + 28f
        val rankHeight = 528f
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

        // 6. Privacy-safe footer
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#7D998E")
            textSize = 22f
        }
        canvas.drawText(
            "Generated 100% locally on-device with SpinLog (no personal identifiers included)",
            pad,
            IMAGE_HEIGHT - 44f,
            footerPaint
        )

        return bitmap
    }

    suspend fun renderWrappedPng(data: WrappedCardData): ByteArray = withContext(Dispatchers.Default) {
        val bitmap = renderWrappedBitmap(data)
        try {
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

    suspend fun exportWrappedPngToStream(
        data: WrappedCardData,
        outputStream: OutputStream
    ) = withContext(Dispatchers.IO) {
        val bytes = renderWrappedPng(data)
        outputStream.use { stream ->
            stream.write(bytes)
            stream.flush()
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
            color = Color.parseColor("#1ED760")
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(title, rect.left + 26f, rect.top + 48f, headerPaint)

        if (entries.isEmpty()) {
            val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#8CA69C")
                textSize = 24f
            }
            canvas.drawText("データがありません", rect.left + 26f, rect.top + 112f, emptyPaint)
            return
        }

        val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1ED760")
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val metricPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#A5C0B5")
            textSize = 21f
        }

        var y = rect.top + 106f
        entries.take(5).forEachIndexed { idx, entry ->
            canvas.drawText("${idx + 1}.", rect.left + 26f, y, numPaint)
            canvas.drawText(truncateText(entry.title, 20), rect.left + 68f, y, titlePaint)
            canvas.drawText(truncateText(entry.metricText, 24), rect.left + 68f, y + 30f, metricPaint)
            y += 88f
        }
    }

    private fun truncateText(text: String, maxChars: Int): String {
        val trimmed = text.trim()
        return if (trimmed.length <= maxChars) trimmed else trimmed.take(maxChars - 1) + "…"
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
