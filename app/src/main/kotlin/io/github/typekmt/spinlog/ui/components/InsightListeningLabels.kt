package io.github.typekmt.spinlog.ui.components

internal fun hourReading(hour: Int, count: Int, ms: Long): String =
    "${hour}時台　${count}回 ・ ${listeningDurationLabel(ms)}"
