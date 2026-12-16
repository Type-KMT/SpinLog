package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.typekmt.spinlog.core.model.DeepDiveReport
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.PrivacySettings
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.model.SpotifyLinkScope
import io.github.typekmt.spinlog.core.model.SpotifyLinks
import io.github.typekmt.spinlog.ui.ArtworkUiState
import java.time.Instant
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val PLAY_DATE_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm", Locale.US)

private fun DeepDiveTarget.pageSlot(): String = when (this) {
    is DeepDiveTarget.Artist -> "artist"
    is DeepDiveTarget.Album -> "album"
    is DeepDiveTarget.Track -> "track"
}

@Composable
fun DeepDiveContent(
    report: DeepDiveReport,
    archiveEarliestEpochMs: Long?,
    archiveLatestEpochMs: Long?,
    archiveMonths: Set<YearMonth>,
    sortMetric: RankingSortMetric,
    privacySettings: PrivacySettings,
    artworkState: ArtworkUiState,
    onRequestArtwork: (String?) -> Unit,
    onOpenDeepDive: (DeepDiveTarget) -> Unit,
    onOpenDataSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    // When opted in, the repository can still serve a validated local image in offline mode.
    LaunchedEffect(report.primarySpotifyUri, privacySettings.oEmbedArtworkOptIn, privacySettings.offlineOnlyMode) {
        if (privacySettings.oEmbedArtworkOptIn && report.primarySpotifyUri != null) {
            onRequestArtwork(report.primarySpotifyUri)
        }
    }

    // Artist → album → track only descends. Keep the parent's list and chart on back,
    // but never give a newly opened child the previous child's position or selection.
    val pages = rememberSaveableStateHolder()
    pages.SaveableStateProvider(report.target.pageSlot()) {
        DetailList(
            report = report,
            archiveEarliestEpochMs = archiveEarliestEpochMs,
            archiveLatestEpochMs = archiveLatestEpochMs,
            archiveMonths = archiveMonths,
            sortMetric = sortMetric,
            modifier = modifier,
            onOpenDeepDive = { target ->
                pages.removeState(target.pageSlot())
                onOpenDeepDive(target)
            }
        ) {
            DetailCover(
                report = report,
                scopeCaption = formatPeriodScopeCaption(
                    report.periodSelection, report.effectiveFilter,
                    archiveEarliestEpochMs, archiveLatestEpochMs
                ),
                artworkState = artworkState
            )
            ArtworkControls(
                report = report,
                privacy = privacySettings,
                artwork = artworkState,
                onOpenDataSettings = onOpenDataSettings,
                onOpenSpotify = {
                    openInSpotify(
                        context = context,
                        rawUri = report.primarySpotifyUri,
                        offlineOnlyMode = privacySettings.offlineOnlyMode
                    )
                },
                onRetryArtwork = { onRequestArtwork(report.primarySpotifyUri) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailList(
    report: DeepDiveReport,
    archiveEarliestEpochMs: Long?,
    archiveLatestEpochMs: Long?,
    archiveMonths: Set<YearMonth>,
    sortMetric: RankingSortMetric,
    modifier: Modifier,
    onOpenDeepDive: (DeepDiveTarget) -> Unit,
    header: @Composable () -> Unit
) {
    val scopeKey = report.effectiveFilter to report.target
    var showYearlyTrend by rememberSaveable(scopeKey) { mutableStateOf(false) }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "cover", contentType = "cover") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { header() }
        }

        // Empty matching data must not remove the period: empty and unobserved months differ.
        item(key = "trends", contentType = "chart") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !showYearlyTrend,
                        onClick = { showYearlyTrend = false },
                        label = { Text("月別推移") }
                    )
                    FilterChip(
                        selected = showYearlyTrend,
                        onClick = { showYearlyTrend = true },
                        label = { Text("年別推移") }
                    )
                }
                if (showYearlyTrend) {
                    TrendBarChartCard(
                        title = "年別推移（記録のある年）",
                        entries = remember(report.yearlyTrends) {
                            report.yearlyTrends.map {
                                TrendBarEntry("${it.year}", "${it.year}年", it.playCount, it.totalMsPlayed)
                            }
                        },
                        metric = sortMetric,
                        scopeKey = scopeKey
                    )
                } else {
                    val months = remember(
                        report.monthlyTrends, report.effectiveFilter, archiveEarliestEpochMs, archiveLatestEpochMs, archiveMonths
                    ) {
                        calendarTrendEntries(
                            report.monthlyTrends, report.effectiveFilter, archiveEarliestEpochMs, archiveLatestEpochMs,
                            archiveMonths, latestOnly = true
                        )
                    }
                    TrendBarChartCard(
                        title = if (months.isEmpty()) "月別推移" else "月別推移（末尾${months.size}か月）",
                        entries = months,
                        metric = sortMetric,
                        scopeKey = scopeKey,
                        comparisonFilter = report.effectiveFilter
                    )
                }
            }
        }

        // Top tracks within Artist or Album
        if (report.topTracks.isNotEmpty()) {
            item(key = "tracks", contentType = "heading") {
                Text(
                    text = "よく聴いた楽曲（Top ${report.topTracks.size}）",
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
            val maxTrackMetric = report.topTracks.maxOf {
                if (sortMetric == RankingSortMetric.BY_TIME) it.totalMsPlayed else it.playCount.toLong()
            }
            itemsIndexed(report.topTracks, key = { _, item -> "dd-track-${item.key}" }, contentType = { _, _ -> "ranking" }) { idx, item ->
                RankingRowCard(
                    rank = idx + 1,
                    item = item,
                    maxMetricValue = maxTrackMetric,
                    sortMetric = sortMetric,
                    onClick = {
                        onOpenDeepDive(
                            DeepDiveTarget.Track(
                                itemKey = item.key,
                                displayTitle = item.title,
                                displaySubtitle = item.subtitle
                            )
                        )
                    }
                )
            }
        }

        // Top albums within Artist
        if (report.topAlbums.isNotEmpty()) {
            item(key = "albums", contentType = "heading") {
                Text(
                    text = "よく聴いたアルバム（Top ${report.topAlbums.size}）",
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
            val maxAlbumMetric = report.topAlbums.maxOf {
                if (sortMetric == RankingSortMetric.BY_TIME) it.totalMsPlayed else it.playCount.toLong()
            }
            itemsIndexed(report.topAlbums, key = { _, item -> "dd-album-${item.key}" }, contentType = { _, _ -> "ranking" }) { idx, item ->
                RankingRowCard(
                    rank = idx + 1,
                    item = item,
                    maxMetricValue = maxAlbumMetric,
                    sortMetric = sortMetric,
                    onClick = {
                        onOpenDeepDive(
                            DeepDiveTarget.Album(
                                albumKey = item.key,
                                displayTitle = item.title,
                                displaySubtitle = item.subtitle
                            )
                        )
                    }
                )
            }
        }

        // Device breakdown
        if (report.deviceShares.isNotEmpty()) {
            item(key = "devices", contentType = "devices") {
                DeviceBreakdownCard(shares = report.deviceShares)
            }
        }

        item(key = "recent", contentType = "heading") {
            Text(
                text = "最近の再生履歴（${report.recentPlays.size} / ${report.totalMatchingPlays}件）",
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge
            )
        }
        items(report.recentPlays, key = { "dd-play-${it.recordHash}" }, contentType = { "play" }) { record ->
            val timestamp = remember(record.playedAtEpochMs, report.effectiveFilter.zoneId) {
                PLAY_DATE_TIME_FORMATTER.format(Instant.ofEpochMilli(record.playedAtEpochMs).atZone(report.effectiveFilter.zoneId))
            }
            val track = report.target as? DeepDiveTarget.Track
            val currentTrack = track != null && track.itemKey == record.stableItemKey
            val openTrack = if (currentTrack) Modifier else Modifier.clickable(
                role = Role.Button,
                onClickLabel = "この記録の詳細を開く"
            ) {
                onOpenDeepDive(
                    DeepDiveTarget.Track(record.stableItemKey, record.displayTitle, record.displayCreator)
                )
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(
                    modifier = openTrack.heightIn(min = 48.dp).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(record.displayTitle, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "$timestamp ・ ${deviceFamilyLabel(record.deviceFamily)}" +
                            if (record.skipped == true) " ・ スキップ" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        listeningDurationLabel(record.msPlayed),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailCover(
    report: DeepDiveReport,
    scopeCaption: String?,
    artworkState: ArtworkUiState
) {
    val (kind, icon) = when (report.target) {
        is DeepDiveTarget.Artist -> "アーティスト" to Icons.Rounded.Person
        is DeepDiveTarget.Track -> "楽曲・エピソード" to Icons.Rounded.MusicNote
        is DeepDiveTarget.Album -> "アルバム" to Icons.Rounded.Album
    }
    val link = report.spotifyLinkTarget
    val representative = link?.scope == SpotifyLinkScope.REPRESENTATIVE_TRACK
    val summary = report.summary
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp, 28.dp, 8.dp, 8.dp),
            color = Cover,
            contentColor = Page
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ArtworkThumbnailBox(artworkState, icon, representative)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(kind, color = Ribbon, style = MaterialTheme.typography.labelLarge)
                        Text(periodSelectionLabel(report.periodSelection), style = MaterialTheme.typography.titleMedium)
                    }
                }
                // Do not constrain long titles to the narrow space alongside the artwork.
                Text(
                    report.target.displayTitle,
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium
                )
                report.target.displaySubtitle?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.titleLarge)
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DetailValue("総再生時間", listeningDurationLabel(summary.totalMsPlayed))
                    DetailValue("再生回数", String.format(Locale.US, "%,d回", summary.totalPlays))
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp, 8.dp, 28.dp, 28.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "この期間・条件での記録",
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium
                )
                scopeCaption?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Text(
                    "${detailFilterCaption(report.effectiveFilter)}  /  ${report.effectiveFilter.zoneId.id}",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (summary.totalPlays == 0) {
                    Text("取り込んだ履歴に該当する記録はありません。")
                } else {
                    detailMilestones(report).forEach { point ->
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(point.label, style = MaterialTheme.typography.titleMedium)
                            Text(point.timestamp, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    Text(skipRateLabel(summary), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun DetailValue(label: String, value: String) {
    Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Text(label, color = Ribbon, style = MaterialTheme.typography.labelLarge)
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtworkControls(
    report: DeepDiveReport,
    privacy: PrivacySettings,
    artwork: ArtworkUiState,
    onOpenDataSettings: () -> Unit,
    onOpenSpotify: () -> Unit,
    onRetryArtwork: () -> Unit
) {
    val hasLink = SpotifyLinks.parse(report.primarySpotifyUri) != null
    val link = report.spotifyLinkTarget
    val representative = link?.scope == SpotifyLinkScope.REPRESENTATIVE_TRACK
    val artworkStatus = when {
        !hasLink -> "対応するSpotifyリンクなし"
        !privacy.oEmbedArtworkOptIn -> "画像取得オフ"
        artwork is ArtworkUiState.Ready -> if (artwork.fromCache) "保存済みの画像" else "Spotify oEmbedの画像"
        artwork is ArtworkUiState.Loading -> "画像を確認中"
        artwork is ArtworkUiState.Failed -> "画像の取得・検証に失敗"
        artwork is ArtworkUiState.Unavailable -> "画像なし"
        artwork is ArtworkUiState.BlockedByPrivacy -> "画像の取得を停止中"
        else -> "画像未表示"
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (representative) {
            Text(
                "画像とリンクは代表曲「${link?.representativeTitle.orEmpty()}」のものです。" +
                    "対象内でリンクのある曲のうち、再生回数が最多の曲です。",
                style = MaterialTheme.typography.bodyMedium
            )
        }
        val linkStatus = when {
            privacy.offlineOnlyMode -> "オフライン専用・外部リンク停止"
            hasLink -> "操作時のみSpotifyアプリまたは公式Webを開きます"
            else -> null
        }
        Text(
            listOfNotNull(artworkStatus, linkStatus).joinToString("  /  "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TextButton(onClick = onOpenDataSettings, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("通信設定")
            }
            if (hasLink) {
                OutlinedButton(
                    enabled = !privacy.offlineOnlyMode,
                    onClick = onOpenSpotify,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (representative) "代表曲をSpotifyで開く" else "Spotifyで開く")
                }
            }
            if (artwork is ArtworkUiState.Failed && privacy.canFetchExternalArtwork) {
                TextButton(onClick = onRetryArtwork, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("画像の取得を再試行")
                }
            }
        }
    }
}

@Composable
private fun ArtworkThumbnailBox(
    artworkState: ArtworkUiState,
    placeholderIcon: androidx.compose.ui.graphics.vector.ImageVector,
    representative: Boolean
) {
    // The existing repository and decoder remain the only fetch/validation path.
    val imageBitmap = remember(artworkState) {
        if (artworkState is ArtworkUiState.Ready && !artworkState.bitmap.isRecycled) {
            artworkState.bitmap.asImageBitmap()
        } else {
            null
        }
    }
    if (imageBitmap != null) {
        Image(
            bitmap = imageBitmap,
            contentDescription = if (representative) "代表曲のアートワーク" else "アートワーク",
            modifier = Modifier.size(56.dp),
            contentScale = ContentScale.Fit
        )
    } else {
        Surface(modifier = Modifier.size(56.dp), shape = CircleShape, color = Ribbon, contentColor = Cover) {
            Box(contentAlignment = Alignment.Center) {
                if (artworkState is ArtworkUiState.Loading) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 3.dp, color = Cover)
                } else {
                    Icon(placeholderIcon, contentDescription = null, modifier = Modifier.size(28.dp))
                }
            }
        }
    }
}
