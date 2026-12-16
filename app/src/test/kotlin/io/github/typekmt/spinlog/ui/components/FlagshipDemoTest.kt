package io.github.typekmt.spinlog.ui.components

import io.github.typekmt.spinlog.core.analytics.CalendarRangeCompare
import io.github.typekmt.spinlog.core.analytics.ListeningEraCompare
import io.github.typekmt.spinlog.core.analytics.ListeningMoment
import io.github.typekmt.spinlog.core.analytics.ListeningMomentResult
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FlagshipDemoTest {
    @Test fun demoShowsARealSyntheticReturnAndItsNeighbourRowsWithoutRepository() = runBlocking {
        val rows = eraDemoRows()
        assertTrue(rows.all { it.recordHash.startsWith("demo-") && it.connCountry == null })
        val zone = ZoneId.of("Asia/Tokyo")
        val request = CalendarRangeCompare.Request(
            CalendarRangeCompare.parse("2025-01-01","2025-01-31")!!,
            CalendarRangeCompare.parse("2025-02-01","2025-02-28")!!
        )
        val report = (ListeningEraCompare.measure(rows, AnalyticsFilter(zoneId = zone), request)
            as ListeningEraCompare.Outcome.Ready).report
        val driver = report.drivers.single { it.origin == ListeningEraCompare.Origin.RETURNED }
        val evidence = checkNotNull(driver.firstObservedInB)
        val moment = ListeningMoment.find(rows, evidence.epochMs, evidence.recordHash, zone)
            as ListeningMomentResult.Found
        assertEquals("架空曲・北口の灯り", moment.anchor.trackName)
        assertEquals("架空曲・青い切符", moment.before.single().trackName)
        assertEquals("架空曲・二月のベランダ", moment.after.single().trackName)
        assertEquals("2025-02-08", moment.localDay.toString())
    }
}
