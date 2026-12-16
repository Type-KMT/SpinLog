package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.SpotifyLinks
import io.github.typekmt.spinlog.core.model.TimelineQuery
import io.github.typekmt.spinlog.ui.MainUiState
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TIMELINE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm", Locale.US)

@Composable
fun TimelineTabContent(
    state: MainUiState,
    onSelectPeriod: (PeriodSelection) -> Unit,
    onToggle30s: (Boolean) -> Unit,
    onTogglePodcasts: (Boolean) -> Unit,
    onToggleVideos: (Boolean) -> Unit,
    onSearchChange: (String) -> Unit,
    onSelectDevice: (DeviceFamily?) -> Unit,
    onToggleOnlySkipped: (Boolean) -> Unit,
    onToggleSortNewestFirst: (Boolean) -> Unit,
    onLoadMore: () -> Unit,
    onOpenDeepDive: (DeepDiveTarget) -> Unit,
    modifier: Modifier = Modifier,
    input: TimelineQuery = state.timelineQuery,
    requestedLimit: Int? = state.timelinePage?.limit
) {
    val context = LocalContext.current
    val page = state.timelinePage
    val query = input
    val scopeCaption = formatPeriodScopeCaption(
        periodSelection = state.periodSelection,
        effectiveFilter = state.filter,
        archiveEarliestEpochMs = state.archiveEarliestEpochMs,
        archiveLatestEpochMs = state.archiveLatestEpochMs
    )
    // Keep the selected device removable even if a new period has no records on it.
    val availableDevices = remember(state.deviceBreakdown, query.deviceFamily) {
        (state.deviceBreakdown.map { it.deviceFamily } + listOfNotNull(query.deviceFamily)).distinct()
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "search", contentType = "search") {
            OutlinedTextField(
                value = query.searchText,
                onValueChange = onSearchChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("履歴を検索") },
                shape = MaterialTheme.shapes.large,
                supportingText = { Text("曲名・アーティスト・アルバム・端末。半角スペースですべての語を含む記録に絞り込みます。") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.searchText.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "検索クリア")
                        }
                    }
                }
            )
        }

        item(key = "period", contentType = "period") {
            PeriodSelectorStrip(
                selected = state.periodSelection,
                availableYears = state.availableYears,
                onSelect = onSelectPeriod,
                scopeCaption = scopeCaption
            )
        }

        item(key = "filters", contentType = "filters") {
            FilterChipRow(
                filter = state.filter,
                onToggleMin30s = onToggle30s,
                onTogglePodcasts = onTogglePodcasts,
                onToggleVideoTracks = onToggleVideos
            )
        }

        item(key = "devices", contentType = "devices") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "sort") {
                    FilterChip(
                        selected = query.sortNewestFirst,
                        onClick = { onToggleSortNewestFirst(!query.sortNewestFirst) },
                        label = { Text(if (query.sortNewestFirst) "新しい順" else "古い順") }
                    )
                }
                item(key = "skipped") {
                    FilterChip(
                        selected = query.onlySkipped,
                        onClick = { onToggleOnlySkipped(!query.onlySkipped) },
                        label = { Text("スキップのみ") }
                    )
                }
                item(key = "all-devices") {
                    FilterChip(
                        selected = query.deviceFamily == null,
                        onClick = { onSelectDevice(null) },
                        label = { Text("全端末") }
                    )
                }
                items(availableDevices, key = { it.name }) { family ->
                    FilterChip(
                        selected = query.deviceFamily == family,
                        onClick = {
                            onSelectDevice(if (query.deviceFamily == family) null else family)
                        },
                        label = { Text(deviceFamilyLabel(family)) }
                    )
                }
            }
        }

        // The text field must never wait for a scan or be overwritten by older results.
        if (input != state.timelineQuery || (requestedLimit != null && page != null && page.limit > requestedLimit)) {
            item(key = "searching", contentType = "status") {
                Text("検索中…", style = MaterialTheme.typography.bodyMedium)
            }
            return@LazyColumn
        }

        item(key = "counts", contentType = "counts") {
            val matchedCount = page?.totalMatchedCount ?: 0
            val shownCount = page?.items?.size ?: 0
            Text(
                text = String.format(
                    Locale.US,
                    "該当 %,d件（表示 %,d件）",
                    matchedCount,
                    shownCount
                ),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            val device = query.deviceFamily?.let { deviceFamilyLabel(it) } ?: "全端末"
            val sort = if (query.sortNewestFirst) "新しい順" else "古い順"
            Text(
                text = "$sort ・ $device" + (if (query.onlySkipped) " ・ スキップのみ" else "") +
                    " ・ ${state.filter.zoneId.id}",
                style = MaterialTheme.typography.bodySmall
            )
            if (query.onlySkipped || query.deviceFamily != null) {
                androidx.compose.material3.TextButton(onClick = {
                    if (query.onlySkipped) onToggleOnlySkipped(false)
                    if (query.deviceFamily != null) onSelectDevice(null)
                }) { Text("端末・スキップの絞り込みを解除") }
            }
        }

        if (page == null || page.items.isEmpty()) {
            item(key = "empty", contentType = "empty") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Text(
                        text = "条件に一致する再生履歴がありません。検索語や期間・フィルタ条件を調整してください。",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(page.items, key = { "tl-${it.recordHash}" }, contentType = { "play" }) { record ->
                val playedAtText = remember(record.playedAtEpochMs, state.filter.zoneId) {
                    TIMELINE_FORMATTER.format(Instant.ofEpochMilli(record.playedAtEpochMs).atZone(state.filter.zoneId))
                }
                val recordUri = record.spotifyTrackUri ?: record.spotifyEpisodeUri
                val showExternalLink = remember(recordUri, state.privacySettings.offlineOnlyMode) {
                    !state.privacySettings.offlineOnlyMode && SpotifyLinks.isValidSpotifyUri(recordUri)
                }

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
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(playedAtText, style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary)
                            Text(
                                text = state.aliasPresentation.title(record),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                            val creatorAndAlbum = buildString {
                                append(state.aliasPresentation.creator(record))
                                state.aliasPresentation.album(record)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                                    append(" ・ ")
                                    append(it)
                                }
                            }
                            Text(
                                text = creatorAndAlbum,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${listeningDurationLabel(record.msPlayed)} ・ ${deviceFamilyLabel(record.deviceFamily)}" +
                                    if (record.skipped == true) " ・ スキップ" else "",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (showExternalLink) {
                            IconButton(
                                onClick = {
                                    openInSpotify(
                                        context = context,
                                        rawUri = recordUri,
                                        offlineOnlyMode = state.privacySettings.offlineOnlyMode
                                    )
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = "Spotifyで開く",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }

            if (page.hasMore) {
                // A larger page for the same query extends this valid prefix. Keep it visible
                // so that the list does not collapse and jump to the start while loading.
                item(key = "load-more", contentType = "load-more") {
                    val loading = requestedLimit != null && requestedLimit > page.limit
                    OutlinedButton(
                        enabled = !loading,
                        onClick = onLoadMore,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (loading) "読み込み中…" else "さらに100件表示")
                    }
                }
            }
        }

        item(key = "end", contentType = "end") { Spacer(modifier = Modifier.height(16.dp)) }
    }
}
