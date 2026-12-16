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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.typekmt.spinlog.core.model.DeepDiveReport
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.PrivacySettings
import io.github.typekmt.spinlog.core.model.RankingCategory
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.ui.alias.AliasPresentation
import io.github.typekmt.spinlog.core.model.SpotifyLinkScope
import io.github.typekmt.spinlog.core.model.SpotifyLinks
import io.github.typekmt.spinlog.ui.ArtworkUiState
import java.time.YearMonth
import java.util.Locale
import kotlinx.coroutines.launch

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
    modifier: Modifier = Modifier,
    aliases: AliasPresentation = AliasPresentation.Original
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
            aliases = aliases,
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
                aliases = aliases,
                scopeCaption = formatPeriodScopeCaption(
                    report.periodSelection, report.effectiveFilter,
                    archiveEarliestEpochMs, archiveLatestEpochMs
                ),
                artworkState = artworkState,
                hasObservation = report.periodSelection !is PeriodSelection.CustomRange || archiveMonths.isNotEmpty()
            )
            var showLinks by rememberSaveable(report.target) { mutableStateOf(false) }
            DetailDisclosure(
                label = if (privacySettings.offlineOnlyMode) "Spotify・画像設定（オフライン）" else "Spotify・画像設定",
                expanded = showLinks,
                onClick = { showLinks = !showLinks }
            )
            if (showLinks) ArtworkControls(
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

private enum class DetailSection(val label: String) {
    TRACKS("楽曲"), ALBUMS("アルバム"), TREND("推移"), RECENT("再生記録"), DEVICES("端末")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailList(
    report: DeepDiveReport,
    aliases: AliasPresentation,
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
    var trendByTime by rememberSaveable(scopeKey) { mutableStateOf<Boolean?>(null) }
    val trendMetric = when (trendByTime) {
        true -> RankingSortMetric.BY_TIME
        false -> RankingSortMetric.BY_PLAYS
        null -> sortMetric
    }
    val diary = remember(report.recentPlays, report.effectiveFilter.zoneId) {
        listeningDiary(report.recentPlays, report.effectiveFilter.zoneId)
    }
    val listState = rememberLazyListState()
    val jump = rememberCoroutineScope()
    val sections = buildList {
        if (report.topTracks.isNotEmpty()) add(DetailSection.TRACKS)
        if (report.topAlbums.isNotEmpty()) add(DetailSection.ALBUMS)
        add(DetailSection.TREND)
        add(DetailSection.RECENT)
        if (report.deviceShares.isNotEmpty()) add(DetailSection.DEVICES)
    }
    // Only a section name is saved, not an artist, URI, or record identifier.
    var sectionName by rememberSaveable(scopeKey) { mutableStateOf(sections.first().name) }
    val current = sections.firstOrNull { it.name == sectionName } ?: sections.first()
    val charts = rememberSaveableStateHolder()
    val order = if (sortMetric == RankingSortMetric.BY_TIME) "再生時間順" else "回数順"
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "cover", contentType = "cover") {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { header() }
        }
        item(key = "sections", contentType = "sections") {
            FlowRow(
                Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                sections.forEach { section ->
                    FilterChip(
                        selected = section == current,
                        onClick = {
                            sectionName = section.name
                            jump.launch { listState.scrollToItem(1) }
                        },
                        label = { Text(section.label) }
                    )
                }
            }
        }
        // Empty matching data must not remove the period: empty and unobserved months differ.
        if (current == DetailSection.TREND) item(key = "trends", contentType = "chart") {
            charts.SaveableStateProvider("detail-chart") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("聴き方の推移", style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() })
                    FlowRow(
                        modifier = Modifier.selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !showYearlyTrend,
                            onClick = { showYearlyTrend = false },
                            label = { Text("月別") }
                        )
                        FilterChip(
                            selected = showYearlyTrend,
                            onClick = { showYearlyTrend = true },
                            label = { Text("年別") }
                        )
                    }
                    FlowRow(
                        modifier = Modifier.selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = trendMetric == RankingSortMetric.BY_TIME,
                            onClick = { trendByTime = true },
                            label = { Text("再生時間") }
                        )
                        FilterChip(
                            selected = trendMetric == RankingSortMetric.BY_PLAYS,
                            onClick = { trendByTime = false },
                            label = { Text("再生回数") }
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
                            metric = trendMetric,
                            scopeKey = scopeKey
                        )
                    } else {
                        val months = remember(
                            report.monthlyTrends, report.effectiveFilter, archiveEarliestEpochMs, archiveLatestEpochMs, archiveMonths
                        ) {
                            calendarTrendEntries(
                                report.monthlyTrends, report.effectiveFilter, archiveEarliestEpochMs, archiveLatestEpochMs,
                                archiveMonths, latestOnly = false
                            )
                        }
                        TrendBarChartCard(
                            title = "月別推移",
                            entries = months,
                            metric = trendMetric,
                            scopeKey = scopeKey,
                            comparisonFilter = report.effectiveFilter
                        )
                    }
                }
            }
        }

        // Top tracks within Artist or Album
        if (current == DetailSection.TRACKS) {
            item(key = "tracks", contentType = "heading") {
                Text(
                    text = "楽曲 上位${report.topTracks.size}件・$order",
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
            val maxTrackMetric = report.topTracks.maxOf {
                if (sortMetric == RankingSortMetric.BY_TIME) it.totalMsPlayed else it.playCount.toLong()
            }
            itemsIndexed(report.topTracks, key = { _, item -> "dd-track-${item.key}" }, contentType = { _, _ -> "ranking" }) { idx, item ->
                val (label, subtitle) = aliases.rankedLabels(item, RankingCategory.TRACKS)
                RankingRowCard(
                    rank = idx + 1,
                    item = item.copy(title = label, subtitle = subtitle),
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
        if (current == DetailSection.ALBUMS) {
            item(key = "albums", contentType = "heading") {
                Text(
                    text = "アルバム 上位${report.topAlbums.size}件・$order",
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
            val maxAlbumMetric = report.topAlbums.maxOf {
                if (sortMetric == RankingSortMetric.BY_TIME) it.totalMsPlayed else it.playCount.toLong()
            }
            itemsIndexed(report.topAlbums, key = { _, item -> "dd-album-${item.key}" }, contentType = { _, _ -> "ranking" }) { idx, item ->
                val (label, subtitle) = aliases.rankedLabels(item, RankingCategory.ALBUMS)
                RankingRowCard(
                    rank = idx + 1,
                    item = item.copy(title = label, subtitle = subtitle),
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
        if (current == DetailSection.DEVICES) {
            item(key = "devices", contentType = "devices") {
                DeviceBreakdownCard(shares = report.deviceShares)
            }
        }

        if (current == DetailSection.RECENT) {
            item(key = "recent", contentType = "heading") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "再生の記録",
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = if (diary.isEmpty()) {
                            "選択中の期間・条件に一致する記録はありません。"
                        } else {
                            String.format(Locale.JAPAN, "最新 %,d件 ／ 該当 %,d件・終了時刻（%s）",
                                report.recentPlays.size, report.totalMatchingPlays, report.effectiveFilter.zoneId.id)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(
                diary,
                key = { it.key },
                contentType = { if (it is ListeningDiaryItem.Day) "diary-heading" else "play" }
            ) { item ->
                when (item) {
                    is ListeningDiaryItem.Day -> {
                        Text(
                            item.title,
                            modifier = Modifier.padding(top = 4.dp).semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    is ListeningDiaryItem.Play -> {
                        val record = item.record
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
                                modifier = openTrack.heightIn(min = 48.dp)
                                    .semantics(mergeDescendants = true) {}
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(aliases.title(record), style = MaterialTheme.typography.titleMedium)
                                Text(aliases.creator(record), style = MaterialTheme.typography.bodyMedium)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        "${item.time} ・ ${deviceFamilyLabel(record.deviceFamily)}" +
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
                    }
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
    aliases: AliasPresentation,
    scopeCaption: String?,
    artworkState: ArtworkUiState,
    hasObservation: Boolean
) {
    val (kind, icon) = when (report.target) {
        is DeepDiveTarget.Artist -> "アーティスト" to Icons.Rounded.Person
        is DeepDiveTarget.Track -> "楽曲・エピソード" to Icons.Rounded.MusicNote
        is DeepDiveTarget.Album -> "アルバム" to Icons.Rounded.Album
    }
    val link = report.spotifyLinkTarget
    val representative = link?.scope == SpotifyLinkScope.REPRESENTATIVE_TRACK
    val summary = report.summary
    val highlight = remember(report) { detailHighlight(report) }
    var expanded by rememberSaveable(report.target, report.effectiveFilter) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp, 28.dp, 8.dp, 8.dp),
            color = Cover,
            contentColor = Page
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ArtworkThumbnailBox(artworkState, icon, representative)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (representative && artworkState is ArtworkUiState.Ready) "$kind ・ 画像は代表曲" else kind,
                            color = Ribbon, style = MaterialTheme.typography.labelLarge
                        )
                        Text(scopeCaption ?: periodSelectionLabel(report.periodSelection), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                // Do not constrain long titles to the narrow space alongside the artwork.
                Text(
                    aliases.targetTitle(report.target),
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis
                )
                aliases.targetSubtitle(report.target)?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.titleMedium,
                        maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DetailValue("総再生時間", if (hasObservation) listeningDurationLabel(summary.totalMsPlayed) else "不明")
                    DetailValue("再生回数", if (hasObservation) String.format(Locale.US, "%,d回", summary.totalPlays) else "不明")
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
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (!hasObservation) {
                    Text("この指定期間には取り込まれた記録がありません。")
                } else if (highlight == null) {
                    Text("期間・条件に一致する記録はありません。")
                } else {
                    highlight.peak?.let {
                        Text(it, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    highlight.firstAndLast?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
                Text(detailFilterCaption(report.effectiveFilter), style = MaterialTheme.typography.labelLarge)
                DetailDisclosure(
                    label = "タイトル・集計の詳細",
                    expanded = expanded,
                    onClick = { expanded = !expanded }
                )
                if (expanded) {
                    Text("該当する月 ${highlight?.activeMonths ?: 0}か月 ・ ${report.effectiveFilter.zoneId.id}",
                        style = MaterialTheme.typography.bodyMedium)
                    if (highlight != null) {
                        Text("期間内の再生終了時刻", style = MaterialTheme.typography.titleSmall)
                        detailMilestones(report).forEach { point ->
                            Text("${point.label}  ${point.timestamp}", style = MaterialTheme.typography.bodyMedium)
                        }
                        Text(skipRateLabel(summary), style = MaterialTheme.typography.bodyMedium)
                        Text("総再生時間  ${exactDuration(summary.totalMsPlayed)}",
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailDisclosure(label: String, expanded: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).semantics {
            stateDescription = if (expanded) "展開中" else "折りたたみ"
        }
    ) {
        Text(if (expanded) "${label}を閉じる" else "${label}を開く")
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
    var showSource by rememberSaveable(report.target) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val linkStatus = when {
        privacy.offlineOnlyMode -> "外部リンク停止"
        hasLink -> "操作時のみ外部リンクを開く"
        else -> null
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                listOfNotNull(artworkStatus, linkStatus).joinToString(" ・ "),
                style = type.bodyMedium,
                color = colors.onSurfaceVariant
            )
            if (representative) {
                val title = link?.representativeTitle?.takeUnless { it.isBlank() }
                Text(
                    title?.let { "画像・リンクの対象：代表曲「$it」" } ?: "画像・リンクの対象：代表曲",
                    style = type.bodyMedium
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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
                TextButton(onClick = onOpenDataSettings, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("通信設定")
                }
                if (artwork is ArtworkUiState.Failed && privacy.canFetchExternalArtwork) {
                    TextButton(onClick = onRetryArtwork, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("画像の取得を再試行")
                    }
                }
                if (representative && hasLink) {
                    TextButton(
                        onClick = { showSource = !showSource },
                        modifier = Modifier.heightIn(min = 48.dp).semantics {
                            stateDescription = if (showSource) "展開中" else "折りたたみ"
                        }
                    ) {
                        Text(if (showSource) "選び方を閉じる" else "代表曲の選び方")
                    }
                }
            }
            if (representative && hasLink && showSource) {
                Text(
                    "代表曲は、対象内でSpotifyリンクが判明している曲のうち、再生回数が最多の曲です。",
                    style = type.bodySmall, color = colors.onSurfaceVariant
                )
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
            modifier = Modifier.size(44.dp),
            contentScale = ContentScale.Fit
        )
    } else {
        Surface(modifier = Modifier.size(44.dp), shape = CircleShape, color = Ribbon, contentColor = Cover) {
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
