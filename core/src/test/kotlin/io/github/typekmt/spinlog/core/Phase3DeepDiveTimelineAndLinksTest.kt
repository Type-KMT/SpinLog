package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.SpotifyEntityType
import io.github.typekmt.spinlog.core.model.SpotifyLinkScope
import io.github.typekmt.spinlog.core.model.SpotifyLinks
import io.github.typekmt.spinlog.core.model.SpotifyOEmbedParser
import io.github.typekmt.spinlog.core.model.TimelineQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class Phase3DeepDiveTimelineAndLinksTest {

    @Test
    fun spotifyLinks_validatesCanonicalUris_buildsSafeDeepLinks_andRejectsInvalidOrInjectedInputs() {
        val track = SpotifyLinks.parse("  spotify:track:4uLU6hMCjMI75M1A2tKUQC  ")
        assertNotNull(track)
        assertEquals(SpotifyEntityType.TRACK, track!!.entityType)
        assertEquals("4uLU6hMCjMI75M1A2tKUQC", track.id)
        assertEquals("spotify:track:4uLU6hMCjMI75M1A2tKUQC", track.spotifyUri)
        assertEquals("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC", track.webUrl)
        assertEquals(
            "https://open.spotify.com/oembed?url=https%3A%2F%2Fopen.spotify.com%2Ftrack%2F4uLU6hMCjMI75M1A2tKUQC",
            track.oEmbedRequestUrl
        )
        assertTrue(SpotifyOEmbedParser.isAllowedOEmbedUrl(track.oEmbedRequestUrl))

        val episode = SpotifyLinks.parse("spotify:episode:512ojhOuo1ktJprKbVcKyQ")
        assertNotNull(episode)
        assertEquals(SpotifyEntityType.EPISODE, episode!!.entityType)

        // Reject blank, non-Spotify, path traversal, query injection, and user URIs
        assertNull(SpotifyLinks.parse(null))
        assertNull(SpotifyLinks.parse("   "))
        assertNull(SpotifyLinks.parse("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC"))
        assertNull(SpotifyLinks.parse("spotify:track:../../etc/passwd"))
        assertNull(SpotifyLinks.parse("spotify:track:abc123?evil=1"))
        assertNull(SpotifyLinks.parse("spotify:user:privateUser123"))
        assertNull(SpotifyLinks.parse("javascript:alert(1)"))
    }

    @Test
    fun spotifyOEmbedParser_enforcesHttpsHostAllowlist_andHandlesMalformedJsonSafely() {
        val validJson = """
            {
              "title": "Synthetic Anthem",
              "author_name": "Fictional Band",
              "provider_name": "Spotify",
              "thumbnail_url": "https://i.scdn.co/image/ab67616d0000b273000000000000000000000001"
            }
        """.trimIndent()
        val parsed = SpotifyOEmbedParser.parse(validJson)
        assertNotNull(parsed)
        assertEquals("Synthetic Anthem", parsed!!.title)
        assertEquals(
            "https://i.scdn.co/image/ab67616d0000b273000000000000000000000001",
            parsed.thumbnailUrl
        )

        // Allowlist accepts spotifycdn subdomains over HTTPS only
        assertTrue(SpotifyOEmbedParser.isAllowedThumbnailUrl("https://image-cdn-ak.spotifycdn.com/image/abc"))
        assertFalse(SpotifyOEmbedParser.isAllowedThumbnailUrl("http://i.scdn.co/image/abc"))
        assertFalse(SpotifyOEmbedParser.isAllowedThumbnailUrl("https://evil.example.com/image/abc"))
        assertFalse(SpotifyOEmbedParser.isAllowedThumbnailUrl("https://user:pass@i.scdn.co/image/abc"))
        assertFalse(SpotifyOEmbedParser.isAllowedThumbnailUrl("https://i.scdn.co:8443/image/abc"))

        // Untrusted thumbnail URL in JSON is stripped safely
        val untrustedThumbJson = """
            {
              "title": "Track With Bad Thumb",
              "thumbnail_url": "https://evil.example.com/track.png"
            }
        """.trimIndent()
        val parsedUntrusted = SpotifyOEmbedParser.parse(untrustedThumbJson)
        assertNotNull(parsedUntrusted)
        assertNull(parsedUntrusted!!.thumbnailUrl)

        // Malformed / non-object JSON returns null safely without throwing
        assertNull(SpotifyOEmbedParser.parse("{not valid json"))
        assertNull(SpotifyOEmbedParser.parse("[1, 2, 3]"))
        assertNull(SpotifyOEmbedParser.parse("   "))
    }

    @Test
    fun computeDeepDive_artistTrackAlbum_matchesDashboardKeys_andRespectsPeriodAndFilters() {
        val records = listOf(
            syntheticRecord(
                hash = "r1",
                iso = "2024-06-10T10:00:00Z",
                ms = 180_000L,
                artist = "Synthwave Trio",
                track = "Neon Highway",
                album = "Midnight Drive",
                uri = "spotify:track:1111111111111111111111",
                device = DeviceFamily.ANDROID,
                skipped = false
            ),
            syntheticRecord(
                hash = "r2",
                iso = "2025-01-15T12:00:00Z",
                ms = 210_000L,
                artist = "Synthwave Trio",
                track = "Neon Highway",
                album = "Midnight Drive",
                uri = "spotify:track:1111111111111111111111",
                device = DeviceFamily.WINDOWS,
                skipped = false
            ),
            syntheticRecord(
                hash = "r3",
                iso = "2025-02-20T18:00:00Z",
                ms = 120_000L,
                artist = "Synthwave Trio",
                track = "Sunset Loop",
                album = "Coastal Echoes",
                uri = "spotify:track:2222222222222222222222",
                device = DeviceFamily.ANDROID,
                skipped = true
            ),
            syntheticRecord(
                hash = "r4",
                iso = "2025-02-21T09:00:00Z",
                ms = 240_000L,
                artist = "Other Artist",
                track = "Unrelated Song",
                album = "Other Album",
                uri = "spotify:track:3333333333333333333333",
                device = DeviceFamily.IOS,
                skipped = false
            )
        )

        val baseFilter = AnalyticsFilter(zoneId = ZoneOffset.UTC)
        val dashboard = SpinLogAnalytics.computeDashboard(records, baseFilter, PeriodSelection.AllTime)
        val artistItem = dashboard.topArtists.first { it.title == "Synthwave Trio" }

        val artistDive = SpinLogAnalytics.computeDeepDive(
            records = records,
            target = DeepDiveTarget.Artist(artistItem.key, artistItem.title),
            baseFilter = baseFilter,
            periodSelection = PeriodSelection.AllTime
        )
        assertEquals(3, artistDive.summary.totalPlays)
        assertEquals(510_000L, artistDive.summary.totalMsPlayed)
        assertEquals("spotify:track:1111111111111111111111", artistDive.primarySpotifyUri)
        assertEquals(SpotifyLinkScope.REPRESENTATIVE_TRACK, artistDive.spotifyLinkTarget?.scope)
        assertEquals("Neon Highway", artistDive.spotifyLinkTarget?.representativeTitle)
        assertEquals(2, artistDive.topTracks.size)
        assertEquals(2, artistDive.topAlbums.size)
        assertEquals(2, artistDive.deviceShares.size)
        assertEquals(Instant.parse("2024-06-10T10:00:00Z").toEpochMilli(), artistDive.firstPlayedEpochMs)
        assertEquals(Instant.parse("2025-02-20T18:00:00Z").toEpochMilli(), artistDive.lastPlayedEpochMs)

        // SpecificYear(2025) scopes Artist Deep Dive cleanly
        val artistDive2025 = SpinLogAnalytics.computeDeepDive(
            records = records,
            target = DeepDiveTarget.Artist(artistItem.key, artistItem.title),
            baseFilter = baseFilter,
            periodSelection = PeriodSelection.SpecificYear(2025)
        )
        assertEquals(2, artistDive2025.summary.totalPlays)
        assertEquals(330_000L, artistDive2025.summary.totalMsPlayed)

        // Track Deep Dive
        val trackItem = artistDive.topTracks.first { it.title == "Neon Highway" }
        val trackDive = SpinLogAnalytics.computeDeepDive(
            records = records,
            target = DeepDiveTarget.Track(trackItem.key, trackItem.title, trackItem.subtitle),
            baseFilter = baseFilter,
            periodSelection = PeriodSelection.AllTime
        )
        assertEquals(2, trackDive.summary.totalPlays)
        assertTrue(trackDive.topTracks.isEmpty())
        assertTrue(trackDive.topAlbums.isEmpty())
        assertEquals(SpotifyLinkScope.EXACT_TARGET, trackDive.spotifyLinkTarget?.scope)
        assertNull(trackDive.spotifyLinkTarget?.representativeTitle)

        // Album Deep Dive
        val albumItem = artistDive.topAlbums.first { it.title == "Midnight Drive" }
        val albumDive = SpinLogAnalytics.computeDeepDive(
            records = records,
            target = DeepDiveTarget.Album(albumItem.key, albumItem.title, albumItem.subtitle),
            baseFilter = baseFilter,
            periodSelection = PeriodSelection.AllTime
        )
        assertEquals(2, albumDive.summary.totalPlays)
        assertEquals(1, albumDive.topTracks.size)
        assertTrue(albumDive.topAlbums.isEmpty())
        assertEquals(SpotifyLinkScope.REPRESENTATIVE_TRACK, albumDive.spotifyLinkTarget?.scope)
        assertEquals("Neon Highway", albumDive.spotifyLinkTarget?.representativeTitle)
    }

    @Test
    fun queryTimeline_supportsMultiTokenSearch_deviceAndSkipFilters_sortOrder_andPagination() {
        val records = listOf(
            syntheticRecord("t1", "2025-01-01T10:00:00Z", 180_000L, "Alpha Band", "Starlight", "Sky Album", "spotify:track:aaaaaaaaaaaaaaaaaaaaaa", DeviceFamily.ANDROID, skipped = false),
            syntheticRecord("t2", "2025-01-02T10:00:00Z", 120_000L, "Alpha Band", "Moonlight", "Sky Album", "spotify:track:bbbbbbbbbbbbbbbbbbbbbb", DeviceFamily.WINDOWS, skipped = true),
            syntheticRecord("t3", "2025-01-03T10:00:00Z", 200_000L, "Beta Artist", "Starlight Remix", "Night Disk", "spotify:track:cccccccccccccccccccccc", DeviceFamily.ANDROID, skipped = true),
            syntheticRecord("t4", "2025-01-04T10:00:00Z", 150_000L, "Gamma Duo", "Daybreak", "Morning EP", "spotify:track:dddddddddddddddddddddd", DeviceFamily.IOS, skipped = false),
            syntheticRecord("t5", "2025-01-05T10:00:00Z", 160_000L, "Alpha Band", "Starlight Live", "Sky Album", "spotify:track:eeeeeeeeeeeeeeeeeeeeee", DeviceFamily.ANDROID, skipped = false)
        )
        val filter = AnalyticsFilter(zoneId = ZoneOffset.UTC)

        // Multi-token AND search across creator + title (case-insensitive)
        val alphaStarlight = SpinLogAnalytics.queryTimeline(
            records = records,
            baseFilter = filter,
            query = TimelineQuery(searchText = "  ALPHA   starlight ")
        )
        assertEquals(2, alphaStarlight.totalMatchedCount)
        assertEquals(listOf("t5", "t1"), alphaStarlight.items.map { it.recordHash })

        // Device + onlySkipped filter
        val androidSkipped = SpinLogAnalytics.queryTimeline(
            records = records,
            baseFilter = filter,
            query = TimelineQuery(deviceFamily = DeviceFamily.ANDROID, onlySkipped = true)
        )
        assertEquals(1, androidSkipped.totalMatchedCount)
        assertEquals("t3", androidSkipped.items.single().recordHash)

        // Oldest-first sorting + pagination
        val page1 = SpinLogAnalytics.queryTimeline(
            records = records,
            baseFilter = filter,
            query = TimelineQuery(sortNewestFirst = false),
            limit = 2
        )
        assertEquals(5, page1.totalMatchedCount)
        assertEquals(listOf("t1", "t2"), page1.items.map { it.recordHash })
        assertTrue(page1.hasMore)

        val pageAll = SpinLogAnalytics.queryTimeline(
            records = records,
            baseFilter = filter,
            query = TimelineQuery(sortNewestFirst = false),
            limit = 10
        )
        assertEquals(5, pageAll.items.size)
        assertFalse(pageAll.hasMore)
    }

    private fun syntheticRecord(
        hash: String,
        iso: String,
        ms: Long,
        artist: String,
        track: String,
        album: String?,
        uri: String?,
        device: DeviceFamily,
        skipped: Boolean?
    ): NormalizedPlaybackRecord = NormalizedPlaybackRecord(
        recordHash = hash,
        playedAtEpochMs = Instant.parse(iso).toEpochMilli(),
        msPlayed = ms,
        mediaType = MediaType.TRACK,
        trackName = track,
        artistName = artist,
        albumName = album,
        spotifyTrackUri = uri,
        episodeName = null,
        showName = null,
        spotifyEpisodeUri = null,
        audiobookTitle = null,
        audiobookChapterTitle = null,
        audiobookUri = null,
        platformRaw = device.name.lowercase(),
        deviceFamily = device,
        connCountry = "JP",
        reasonStart = "clickrow",
        reasonEnd = "trackdone",
        shuffle = false,
        skipped = skipped,
        offline = false,
        incognitoMode = false
    )
}
