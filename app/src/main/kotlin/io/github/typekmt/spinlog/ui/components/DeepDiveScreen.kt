package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.typekmt.spinlog.core.model.DeepDiveReport
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.PrivacySettings
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.model.SpotifyLinkScope
import io.github.typekmt.spinlog.core.model.SpotifyLinks
import io.github.typekmt.spinlog.ui.ArtworkUiState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val PLAY_DATE_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm", Locale.US)

private val PLAY_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.US)

@Composable
fun DeepDiveContent(
    report: DeepDiveReport,
    archiveEarliestEpochMs: Long?,
    archiveLatestEpochMs: Long?,
    sortMetric: RankingSortMetric,
    privacySettings: PrivacySettings,
    artworkState: ArtworkUiState,
    onRequestArtwork: (String?) -> Unit,
    onOpenDeepDive: (DeepDiveTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showYearlyTrend by rememberSaveable { mutableStateOf(false) }

    // On-demand artwork request: strictly invoked only when user opted in
    LaunchedEffect(report.primarySpotifyUri, privacySettings.oEmbedArtworkOptIn, privacySettings.offlineOnlyMode) {
        if (privacySettings.oEmbedArtworkOptIn && report.primarySpotifyUri != null) {
            onRequestArtwork(report.primarySpotifyUri)
        }
    }

    val scopeCaption = formatPeriodScopeCaption(
        periodSelection = report.periodSelection,
        effectiveFilter = report.effectiveFilter,
        archiveEarliestEpochMs = archiveEarliestEpochMs,
        archiveLatestEpochMs = archiveLatestEpochMs
    )
    val deepLink = SpotifyLinks.parse(report.primarySpotifyUri)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hero card with optional cached oEmbed artwork & Spotify deep link
        item {
            DeepDiveHeroCard(
                report = report,
                scopeCaption = scopeCaption,
                hasSpotifyLink = deepLink != null,
                privacySettings = privacySettings,
                artworkState = artworkState,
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

        // Key metrics
        item {
            val summary = report.summary
            val firstText = report.firstPlayedEpochMs?.let {
                PLAY_DATE_FORMATTER.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))
            } ?: "-"
            val lastText = report.lastPlayedEpochMs?.let {
                PLAY_DATE_FORMATTER.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))
            } ?: "-"
            val skipText = summary.skipRate?.let {
                String.format(Locale.US, "%.1f%%", it * 100.0)
            } ?: "不明"

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "聴取サマリー",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MiniStatTile(
                            label = "総再生時間",
                            value = formatHours(summary.totalMsPlayed),
                            modifier = Modifier.weight(1f)
                        )
                        MiniStatTile(
                            label = "再生回数",
                            value = String.format(Locale.US, "%,d回", summary.totalPlays),
                            modifier = Modifier.weight(1f)
                        )
                        MiniStatTile(
                            label = "スキップ率",
                            value = skipText,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MiniStatTile(
                            label = "期間内の初再生",
                            value = firstText,
                            modifier = Modifier.weight(1f)
                        )
                        MiniStatTile(
                            label = "期間内の最新再生",
                            value = lastText,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Trend chart (Monthly / Yearly)
        if (report.monthlyTrends.isNotEmpty() || report.yearlyTrends.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            title = "年別推移（全${report.yearlyTrends.size}年）",
                            entries = report.yearlyTrends.map {
                                TrendBarEntry(
                                    shortLabel = "${it.year}",
                                    fullLabel = "${it.year}年",
                                    playCount = it.playCount,
                                    totalMsPlayed = it.totalMsPlayed
                                )
                            },
                            metric = sortMetric
                        )
                    } else {
                        val recentMonths = report.monthlyTrends.takeLast(12)
                        TrendBarChartCard(
                            title = "月別推移（最新${recentMonths.size}か月）",
                            entries = recentMonths.map {
                                TrendBarEntry(
                                    shortLabel = "${it.month}月",
                                    fullLabel = "${it.year}年${it.month}月",
                                    playCount = it.playCount,
                                    totalMsPlayed = it.totalMsPlayed
                                )
                            },
                            metric = sortMetric
                        )
                    }
                }
            }
        }

        // Top tracks within Artist or Album
        if (report.topTracks.isNotEmpty()) {
            item {
                Text(
                    text = "よく聴いた楽曲（Top ${report.topTracks.size}）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            val maxTrackMetric = report.topTracks.maxOf {
                if (sortMetric == RankingSortMetric.BY_TIME) it.totalMsPlayed else it.playCount.toLong()
            }
            itemsIndexed(report.topTracks, key = { _, item -> "dd-track-${item.key}" }) { idx, item ->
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
            item {
                Text(
                    text = "よく聴いたアルバム（Top ${report.topAlbums.size}）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            val maxAlbumMetric = report.topAlbums.maxOf {
                if (sortMetric == RankingSortMetric.BY_TIME) it.totalMsPlayed else it.playCount.toLong()
            }
            itemsIndexed(report.topAlbums, key = { _, item -> "dd-album-${item.key}" }) { idx, item ->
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
            item {
                DeviceBreakdownCard(shares = report.deviceShares)
            }
        }

        // Recent plays
        item {
            Text(
                text = "最近の再生履歴（${report.recentPlays.size} / ${report.totalMatchingPlays}件）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        items(report.recentPlays, key = { "dd-play-${it.recordHash}" }) { record ->
            val playedAtText = PLAY_DATE_TIME_FORMATTER.format(
                Instant.ofEpochMilli(record.playedAtEpochMs).atZone(ZoneId.systemDefault())
            )
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onOpenDeepDive(
                            DeepDiveTarget.Track(
                                itemKey = record.stableItemKey,
                                displayTitle = record.displayTitle,
                                displaySubtitle = record.displayCreator
                            )
                        )
                    },
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = record.displayTitle,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "$playedAtText ・ ${deviceFamilyLabel(record.deviceFamily)}" +
                                if (record.skipped == true) " ・ スキップ" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = formatHours(record.msPlayed),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun DeepDiveHeroCard(
    report: DeepDiveReport,
    scopeCaption: String?,
    hasSpotifyLink: Boolean,
    privacySettings: PrivacySettings,
    artworkState: ArtworkUiState,
    onOpenSpotify: () -> Unit,
    onRetryArtwork: () -> Unit
) {
    val (badgeLabel, placeholderIcon) = when (report.target) {
        is DeepDiveTarget.Artist -> "アーティスト詳細" to Icons.Rounded.Person
        is DeepDiveTarget.Track -> "楽曲・エピソード詳細" to Icons.Rounded.MusicNote
        is DeepDiveTarget.Album -> "アルバム詳細" to Icons.Rounded.Album
    }
    val linkTarget = report.spotifyLinkTarget
    val isRepresentativeTrack = linkTarget?.scope == SpotifyLinkScope.REPRESENTATIVE_TRACK
    val repTitle = linkTarget?.representativeTitle

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                ArtworkThumbnailBox(
                    artworkState = artworkState,
                    placeholderIcon = placeholderIcon
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = badgeLabel,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = report.target.displayTitle,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!report.target.displaySubtitle.isNullOrBlank()) {
                        Text(
                            text = report.target.displaySubtitle!!,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (!scopeCaption.isNullOrBlank()) {
                Text(
                    text = scopeCaption,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                )
            }

            // Explicit subject disclosure when using a representative track URI for Artist/Album
            if (isRepresentativeTrack && !repTitle.isNullOrBlank()) {
                Text(
                    text = "※ 履歴データにはアーティスト／アルバム専用URIが含まれないため、画像・外部リンクは最多再生の代表曲「$repTitle」を対象とします。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                )
            }

            // Privacy/cache status line
            val subjectPrefix = if (isRepresentativeTrack && !repTitle.isNullOrBlank()) {
                "代表曲「$repTitle」のアートワーク"
            } else {
                "アートワーク"
            }
            val artworkCaption = when (artworkState) {
                is ArtworkUiState.Ready ->
                    if (artworkState.fromCache) {
                        "$subjectPrefix: ローカルキャッシュから表示"
                    } else {
                        "$subjectPrefix: Spotify oEmbedから取得・キャッシュ保存済"
                    }
                ArtworkUiState.Loading -> "$subjectPrefix を取得中..."
                ArtworkUiState.Failed -> "$subjectPrefix の取得または検証に失敗しました（プレースホルダー表示）"
                ArtworkUiState.BlockedByPrivacy ->
                    if (privacySettings.offlineOnlyMode) {
                        "オフライン専用モードONのため新規の外部通信は行いません（データタブで変更可能）"
                    } else {
                        "アートワーク取得はオプトインOFFです（データタブで有効化できます）"
                    }
                ArtworkUiState.Unavailable -> "この項目には有効なSpotify URIがありません"
                ArtworkUiState.Idle -> null
            }
            if (artworkCaption != null) {
                Text(
                    text = artworkCaption,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasSpotifyLink) {
                    val buttonLabel = if (isRepresentativeTrack) {
                        "代表曲をSpotifyで開く"
                    } else {
                        "Spotifyで開く"
                    }
                    Button(
                        enabled = !privacySettings.offlineOnlyMode,
                        onClick = onOpenSpotify
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(buttonLabel)
                    }
                }
                if (artworkState is ArtworkUiState.Failed && privacySettings.canFetchExternalArtwork) {
                    OutlinedButton(onClick = onRetryArtwork) {
                        Text("アートワーク再試行")
                    }
                }
            }

            if (hasSpotifyLink) {
                val linkHint = if (privacySettings.offlineOnlyMode) {
                    "オフライン専用モードON中は外部アプリ・Webへの遷移を停止しています。"
                } else {
                    "明示操作時のみSpotifyアプリ（未導入時は公式Webページ）を起動します。"
                }
                Text(
                    text = linkHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                )
            }
        }
    }
}

@Composable
private fun ArtworkThumbnailBox(
    artworkState: ArtworkUiState,
    placeholderIcon: androidx.compose.ui.graphics.vector.ImageVector
) {
    // Bitmap is already validated and downsampled off the main thread by SafeArtworkImageDecoder
    val imageBitmap = remember(artworkState) {
        if (artworkState is ArtworkUiState.Ready && !artworkState.bitmap.isRecycled) {
            artworkState.bitmap.asImageBitmap()
        } else {
            null
        }
    }

    Box(
        modifier = Modifier
            .size(76.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.35f)),
        contentAlignment = Alignment.Center
    ) {
        when {
            imageBitmap != null -> {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = "アートワーク",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }
            artworkState is ArtworkUiState.Loading -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 3.dp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            else -> {
                Icon(
                    imageVector = placeholderIcon,
                    contentDescription = null,
                    modifier = Modifier.size(34.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}

@Composable
private fun MiniStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
