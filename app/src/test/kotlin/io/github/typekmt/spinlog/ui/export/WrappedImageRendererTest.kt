package io.github.typekmt.spinlog.ui.export

import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
}
