package io.github.realmrlogan.stablefin.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import io.github.realmrlogan.stablefin.text.Format

/** Asks before something that cannot be undone. [keep] names the safe way out. */
@Composable
fun Confirm(title: String, detail: String, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit, keep: String = "Cancel") {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Words(title, Type.Section) },
        text = { Words(detail, Type.Body, color = Tide.Mist) },
        confirmButton = {
            ActionButton(action, {
                onDismiss()
                onConfirm()
            }, emphasis = Emphasis.Main)
        },
        dismissButton = { ActionButton(keep, onDismiss, emphasis = Emphasis.Outline) },
        containerColor = Tide.Hull,
    )
}

/** For a download that has not finished. */
@Composable
fun ConfirmCancel(title: String, bytes: Long, onConfirm: () -> Unit, onDismiss: () -> Unit) = Confirm(
    "Cancel this download?",
    if (bytes > 0) "The ${Format.size(bytes)} already downloaded of $title will be deleted." else "$title will be removed from the queue.",
    "Cancel download",
    onConfirm,
    onDismiss,
    keep = "Keep",
)
