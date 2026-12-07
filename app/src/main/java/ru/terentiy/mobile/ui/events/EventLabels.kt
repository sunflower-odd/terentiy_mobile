package ru.terentiy.mobile.ui.events

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import ru.terentiy.mobile.R
import ru.terentiy.mobile.domain.EventKind
import ru.terentiy.mobile.domain.FallEvent

@Composable
internal fun FallEvent.title(): String = stringResource(
    when (kind) {
        EventKind.FALL -> R.string.event_fall
        EventKind.ZONE_ENTER -> R.string.notification_zone_enter
        EventKind.ZONE_EXIT -> R.string.notification_zone_exit
        EventKind.DETECTION_LOST -> R.string.notification_detection_lost
        EventKind.CAMERA_SHIFTED -> R.string.notification_camera_shifted
        EventKind.CAMERA_VIEW_UNAVAILABLE -> R.string.notification_camera_view_unavailable
    },
)

@Composable
internal fun FallEvent.subtitle(): String = zoneName.orEmpty().ifBlank {
    if (kind == EventKind.FALL) stringResource(R.string.event_basis) else ""
}
