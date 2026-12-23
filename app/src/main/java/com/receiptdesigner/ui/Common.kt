package com.receiptdesigner.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.receiptdesigner.R
import com.receiptdesigner.render.MonoBitmap
import com.receiptdesigner.render.RenderWarning
import com.receiptdesigner.render.WarningKind

/** The exact dots that will print, scaled with no smoothing (P1). Draws nothing for an empty receipt. */
@Composable
fun ReceiptImage(bitmap: MonoBitmap, modifier: Modifier = Modifier) {
    if (bitmap.height == 0) return
    val image = remember(bitmap) { bitmap.toBitmap().asImageBitmap() }
    Image(
        image,
        contentDescription = stringResource(R.string.receipt_preview, bitmap.width, bitmap.height),
        modifier = modifier.aspectRatio(bitmap.width.toFloat() / bitmap.height),
        contentScale = ContentScale.FillBounds,
        filterQuality = FilterQuality.None,
    )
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
    return stringResource(R.string.where_cell, row + 1, column + 1, text)
}

@Composable
fun IconAction(@DrawableRes icon: Int, @StringRes label: Int, enabled: Boolean = true, onClick: () -> Unit) =
    IconButton(onClick = onClick, enabled = enabled) { Icon(painterResource(icon), stringResource(label)) }
