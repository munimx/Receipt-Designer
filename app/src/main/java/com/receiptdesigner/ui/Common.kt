package com.receiptdesigner.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.receiptdesigner.R
import com.receiptdesigner.model.GridRange
import com.receiptdesigner.render.MonoBitmap
import com.receiptdesigner.render.RenderWarning
import com.receiptdesigner.render.WarningKind
import com.receiptdesigner.ui.editor.rangeName
import kotlin.math.min
import kotlin.math.roundToInt

/** Android refuses to draw a bitmap above 100 MB, which a long, wide receipt would be in one piece. */
private const val TILE_ROWS = 2048

/** The exact dots that will print, scaled with no smoothing (P1). Draws nothing for an empty receipt. */
@Composable
fun ReceiptImage(bitmap: MonoBitmap, modifier: Modifier = Modifier) {
    if (bitmap.height == 0) return
    val tiles = remember(bitmap) {
        (0 until bitmap.height step TILE_ROWS).map { bitmap.toBitmap(it, min(TILE_ROWS, bitmap.height - it)).asImageBitmap() }
    }
    val description = stringResource(R.string.receipt_preview, bitmap.width, bitmap.height)
    Canvas(
        modifier.aspectRatio(bitmap.width.toFloat() / bitmap.height).semantics { contentDescription = description; role = Role.Image },
    ) {
        // Whole pixels, so that no hairline shows between two tiles.
        fun edge(row: Int) = (row * size.height / bitmap.height).roundToInt()
        tiles.forEachIndexed { i, tile ->
            val top = i * TILE_ROWS
            drawImage(
                tile, dstOffset = IntOffset(0, edge(top)),
                dstSize = IntSize(size.width.roundToInt(), edge(top + tile.height) - edge(top)), filterQuality = FilterQuality.None,
            )
        }
    }
}

@Composable
fun warningText(warning: RenderWarning): String {
    val text = stringResource(
        when (warning.kind) {
            WarningKind.CLIPPED -> R.string.warn_clipped
            WarningKind.UNSUPPORTED_CHARACTER -> R.string.warn_unsupported
            WarningKind.UNKNOWN_FIELD -> R.string.warn_unknown_field
            WarningKind.MISSING_REQUIRED -> R.string.warn_missing_required
            WarningKind.DOES_NOT_FIT -> R.string.warn_does_not_fit
            WarningKind.CODE_DOES_NOT_FIT -> R.string.warn_code_does_not_fit
            WarningKind.CODE_INVALID -> R.string.warn_code_invalid
            WarningKind.IMAGE_UNREADABLE -> R.string.warn_image_unreadable
            WarningKind.INVALID_VALUE -> R.string.warn_invalid_value
            WarningKind.TOO_TALL -> R.string.warn_too_tall
        },
        warning.detail,
    ).trim()
    val row = warning.row ?: return text
    val column = warning.column ?: return text
    // As in the editor's headers, where the user has to find the cell.
    return stringResource(R.string.where_cell, rangeName(GridRange(row, column, row, column)), text)
}

@Composable
fun IconAction(@DrawableRes icon: Int, @StringRes label: Int, enabled: Boolean = true, onClick: () -> Unit) =
    IconButton(onClick = onClick, enabled = enabled) { Icon(painterResource(icon), stringResource(label)) }
