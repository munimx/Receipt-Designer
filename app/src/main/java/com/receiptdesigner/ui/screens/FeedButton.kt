package com.receiptdesigner.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.receiptdesigner.R
import com.receiptdesigner.app
import com.receiptdesigner.printer.PrintState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Its text changes while it is held. */
internal const val FEED_BUTTON = "feed"

/** Moves paper only while a finger is on it. */
@Composable
fun FeedButton(state: PrintState, address: String, modifier: Modifier = Modifier) {
    val app = LocalContext.current.app
    // Connecting takes seconds, so it cannot wait for the finger.
    if (address.isNotEmpty()) LifecycleResumeEffect(address) {
        app.preparePrinter(address)
        onPauseOrDispose { app.printer.release() }
    }
    val enabled = address.isNotEmpty() && state !is PrintState.Sending
    val colors = MaterialTheme.colorScheme
    val content = if (enabled) colors.primary else colors.onSurface.copy(alpha = 0.38f)
    Surface(
        modifier.fillMaxWidth().testTag(FEED_BUTTON)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                if (!enabled) disabled()
            }
            // Not a Button: that lets go as soon as the finger drifts and the page scrolls.
            .pointerInput(enabled, address) {
                if (!enabled) return@pointerInput
                coroutineScope {
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        // Refused for a moment if the last hold is still ending.
                        val start = launch { while (!app.feedPaper(address)) delay(10) }
                        try {
                            do {
                                val changes = awaitPointerEvent().changes
                                changes.forEach { it.consume() }
                            } while (changes.any { it.pressed })
                        } finally { // also when the screen closes under the finger
                            start.cancel()
                            app.printer.stopFeeding()
                        }
                    }
                }
            },
        shape = ButtonDefaults.outlinedShape,
        color = if (state is PrintState.Feeding) colors.secondaryContainer else colors.surface,
        contentColor = if (state is PrintState.Feeding) colors.onSecondaryContainer else content,
        border = BorderStroke(1.dp, if (enabled) colors.outline else colors.onSurface.copy(alpha = 0.12f)),
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_arrow_upward), null)
            Text(
                stringResource(
                    when {
                        state !is PrintState.Feeding -> R.string.screens_feed
                        state.moving -> R.string.screens_feeding
                        else -> R.string.screens_feed_connecting
                    },
                ),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}
