package pt.pauloliveira.wradio.ui.common

import kotlinx.coroutines.flow.SharingStarted

private const val STOP_TIMEOUT_MS = 5_000L

/** Outlives a configuration change, so rotating the screen does not restart the upstream flows. */
val WhileUiSubscribed: SharingStarted = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS)
