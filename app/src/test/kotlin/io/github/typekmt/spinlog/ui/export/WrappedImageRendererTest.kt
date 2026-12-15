package io.github.typekmt.spinlog.ui.export

import android.graphics.BitmapFactory
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.model.SummaryStats
import io.github.typekmt.spinlog.ui.MainUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WrappedImageRendererTest {

    private fun sampleCardData(withRankings: Boolean = true): WrappedCardData = WrappedCardData(
        periodTitle = "2025年",
        filterSummary = "30秒以上",
        totalHoursText = "128.4 h",
        totalPlaysText = "2,345 回",
        uniqueArtistsText = "142 組",
        uniqueTracksText = "890 曲",
        peakHourText = "23:00–23:59",
        peakWeekdayText = "土曜",
        topDeviceText = "Android",
        topArtists = if (withRankings) {
            listOf(
                WrappedRankEntry("Synthetic Artist A", "24.5h / 420回"),
                WrappedRankEntry("Synthetic Artist B", "18.2h / 310回")
            )
        } else {
            emptyList()
        },
        topTracks = if (withRankings) {
            listOf(
                WrappedRankEntry("Synthetic Track 1", "6.1h / 110回"),
                WrappedRankEntry("Synthetic Track 2", "5.4h / 98回")
            )
        } else {
            emptyList()
        }
    )

    @Test
    fun renderWrappedPng_producesValidPngWithExpectedDimensions_andWorksOfflineWithEmptyOrRichData() =
        runBlocking(Dispatchers.Default) {
            for (withRankings in listOf(true, false)) {
                val pngBytes = WrappedImageRenderer.renderWrappedPng(sampleCardData(withRankings))
                assertTrue("PNG bytes must be non-empty", pngBytes.size > 100)
                // Verify PNG magic signature: 89 50 4E 47 0D 0A 1A 0A
                assertEquals(0x89.toByte(), pngBytes[0])
                assertEquals(0x50.toByte(), pngBytes[1])
                assertEquals(0x4E.toByte(), pngBytes[2])
                assertEquals(0x47.toByte(), pngBytes[3])

                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size, opts)
                assertEquals(WrappedImageRenderer.IMAGE_WIDTH, opts.outWidth)
                assertEquals(WrappedImageRenderer.IMAGE_HEIGHT, opts.outHeight)
                val decoded = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
                assertNotNull(decoded)
                assertEquals(WrappedImageRenderer.IMAGE_WIDTH, decoded.width)
                assertEquals(WrappedImageRenderer.IMAGE_HEIGHT, decoded.height)
                decoded.recycle()
            }
        }

    @Test
    fun exportWrappedPngToStream_writesCompletePngBytes_andHandlesWriteErrorSafely() =
        runBlocking(Dispatchers.Default) {
            val out = ByteArrayOutputStream()
            WrappedImageRenderer.exportWrappedPngToStream(sampleCardData(), out)
            val written = out.toByteArray()
            assertTrue(written.size > 100)
            assertEquals(0x89.toByte(), written[0])

            val failingStream = object : OutputStream() {
                override fun write(b: Int) {
                    throw IOException("Simulated disk full")
                }
            }
            try {
                WrappedImageRenderer.exportWrappedPngToStream(sampleCardData(), failingStream)
                fail("Expected IOException to propagate from failing output stream")
            } catch (e: IOException) {
                assertEquals("Simulated disk full", e.message)
            }
        }

    @Test
    fun fitTextToWidth_truncatesLongJapaneseTitleWithinColumnWidth_andBuildCardDataIncludesRangeAndSortBasis() =
        runBlocking(Dispatchers.Default) {
            val paint = WrappedImageRenderer.createRankingTitlePaint()
            val maxWidth = WrappedImageRenderer.RANK_TEXT_MAX_WIDTH
            val longJapaneseTitle =
                "超長文日本語タイトル検証用・真夜中の高速道路を駆け抜けるシンセウェーブと星屑のメロディ（完全版リマスター2025）"

            // Verify with realistic CJK full-width (26px) / ASCII (14px) pixel metrics matching 26px bold Paint
            val cjkMeasure: (String) -> Float = { s ->
                var w = 0f
                for (ch in s) {
                    w += if (ch.code <= 0x007F) 14f else 26f
                }
                w
            }
            val fittedCjk = WrappedImageRenderer.fitTextToWidth(
                text = longJapaneseTitle,
                paint = paint,
                maxWidthPx = maxWidth,
                measureWidth = cjkMeasure
            )
            assertTrue("Long Japanese title must be ellipsized", fittedCjk.endsWith("…"))
            assertTrue(
                "Rendered CJK width (${cjkMeasure(fittedCjk)}) must not exceed column budget ($maxWidth)",
                cjkMeasure(fittedCjk) <= maxWidth
            )
            assertTrue("Must preserve meaningful prefix before ellipsis", fittedCjk.length >= 10)

            // Also verify direct Paint.measureText path never exceeds column budget
            val fittedDirect = WrappedImageRenderer.fitTextToWidth(longJapaneseTitle, paint, maxWidth)
            assertTrue(paint.measureText(fittedDirect) <= maxWidth)

            // Ensure rendering with long Japanese titles produces a valid 1080x1350 PNG
            val jpData = sampleCardData().copy(
                periodTitle = "直近30日",
                periodRangeText = "2025/09/02–2025/10/01（アーカイブ最新基準）",
                filterSummary = "30秒以上 ・ 順位基準: 再生回数順",
                topArtists = listOf(WrappedRankEntry(longJapaneseTitle, "24.5h / 420回")),
                topTracks = listOf(WrappedRankEntry(longJapaneseTitle, "6.1h / 110回"))
            )
            val pngBytes = WrappedImageRenderer.renderWrappedPng(jpData)
            val decoded = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
            assertNotNull(decoded)
            assertEquals(WrappedImageRenderer.IMAGE_WIDTH, decoded.width)
            assertEquals(WrappedImageRenderer.IMAGE_HEIGHT, decoded.height)
            decoded.recycle()

            // Verify buildCardData populates archive-anchored date range and ranking sort basis
            val startMs = Instant.parse("2025-09-02T00:00:00Z").toEpochMilli()
            val endMs = Instant.parse("2025-10-01T23:59:59Z").toEpochMilli()
            val card = WrappedImageRenderer.buildCardData(
                MainUiState(
                    hasAnyRecords = true,
                    periodSelection = PeriodSelection.Last30Days,
                    rankingSortMetric = RankingSortMetric.BY_PLAYS,
                    filter = AnalyticsFilter(
                        minMsPlayed = 30_000L,
                        startEpochMs = startMs,
                        endEpochMs = endMs,
                        zoneId = ZoneId.of("UTC")
                    ),
                    archiveLatestEpochMs = endMs,
                    summary = SummaryStats(
                        totalPlays = 10,
                        totalMsPlayed = 1_800_000L,
                        uniqueTitles = 3,
                        uniqueCreators = 2,
                        uniqueAlbums = 2,
                        skipCount = 1,
                        knownSkipCount = 10,
                        earliestEpochMs = startMs,
                        latestEpochMs = endMs
                    )
                )
            )
            assertNotNull(card)
            assertTrue(card!!.periodRangeText!!.contains("2025/09/02–2025/10/01"))
            assertTrue(card.periodRangeText!!.contains("アーカイブ最新基準"))
            assertTrue(card.filterSummary.contains("再生回数順"))
        }

    @Test
    fun exportWrappedPng_closesStreamOnRenderWriteCloseAndCancelFailures_andSkipsOpenOnRenderError() =
        runBlocking(Dispatchers.Default) {
            // 1. Open failure (null stream)
            try {
                WrappedImageRenderer.exportWrappedPngWithOpener(
                    data = sampleCardData(),
                    openStream = { null }
                )
                fail("Expected WrappedExportOpenException")
            } catch (_: WrappedExportOpenException) {
                // expected
            }

            // 2. Render failure via opener: openStream must NEVER be called
            val openerCalled = AtomicBoolean(false)
            try {
                WrappedImageRenderer.exportWrappedPngWithOpener(
                    data = sampleCardData(),
                    openStream = {
                        openerCalled.set(true)
                        ByteArrayOutputStream()
                    },
                    renderer = { throw IllegalStateException("Simulated render crash") }
                )
                fail("Expected WrappedExportRenderException")
            } catch (_: WrappedExportRenderException) {
                assertTrue("openStream must not be called when rendering fails", !openerCalled.get())
            }

            // 3. Render failure via existing stream: stream MUST still be closed
            val closedOnRenderError = AtomicBoolean(false)
            val streamForRenderError = object : OutputStream() {
                override fun write(b: Int) = Unit
                override fun close() {
                    closedOnRenderError.set(true)
                }
            }
            try {
                WrappedImageRenderer.exportWrappedPngToStream(
                    data = sampleCardData(),
                    outputStream = streamForRenderError,
                    renderer = { throw IllegalStateException("Render boom") }
                )
                fail("Expected WrappedExportRenderException")
            } catch (_: WrappedExportRenderException) {
                assertTrue("OutputStream must be closed on render error", closedOnRenderError.get())
            }

            // 4. Close failure propagates
            val closeFailStream = object : OutputStream() {
                override fun write(b: Int) = Unit
                override fun write(b: ByteArray, off: Int, len: Int) = Unit
                override fun close() {
                    throw IOException("Simulated close failure")
                }
            }
            try {
                WrappedImageRenderer.exportWrappedPngWithOpener(
                    data = sampleCardData(),
                    openStream = { closeFailStream }
                )
                fail("Expected IOException from close()")
            } catch (e: IOException) {
                assertEquals("Simulated close failure", e.message)
            }

            // 5. Cancellation during write closes stream and propagates CancellationException
            val closedOnCancel = AtomicBoolean(false)
            val cancelStream = object : OutputStream() {
                override fun write(b: Int) {
                    throw CancellationException("Simulated export cancel")
                }
                override fun write(b: ByteArray, off: Int, len: Int) {
                    throw CancellationException("Simulated export cancel")
                }
                override fun close() {
                    closedOnCancel.set(true)
                }
            }
            try {
                WrappedImageRenderer.exportWrappedPngWithOpener(
                    data = sampleCardData(),
                    openStream = { cancelStream }
                )
                fail("Expected CancellationException")
            } catch (_: CancellationException) {
                assertTrue("OutputStream must be closed on cancellation", closedOnCancel.get())
            }
        }
}
