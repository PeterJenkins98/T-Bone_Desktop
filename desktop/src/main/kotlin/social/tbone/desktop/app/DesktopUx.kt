package social.tbone.desktop.app

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import social.tbone.core.Log
import social.tbone.core.util.LinkCleaner
import social.tbone.desktop.ui.BoneButton
import social.tbone.desktop.ui.Type
import social.tbone.desktop.ui.colors
import java.awt.Desktop
import java.io.File

/**
 * Desktop-only interactions that have no Android equivalent.
 *
 * Android used intents for "open in browser" and the MediaStore for saving files.
 * On the JVM the equivalents are `java.awt.Desktop` and an AWT file dialog, both
 * wrapped here so the UI layer stays free of AWT specifics.
 */
object DesktopUx {

    /** Set by AppCore from the F4 confirm-links setting; queried on every open. */
    var confirmRequired: () -> Boolean = { false }

    private var pendingExternalLink by mutableStateOf<String?>(null)

    fun openExternal(url: String) {
        // F8 link cleaning at the single choke point: every browser hand-off
        // (feed links, profile links, composer previews) passes through here.
        val cleaned = if (url.startsWith("http://") || url.startsWith("https://")) {
            LinkCleaner.stripTrackingParams(url)
        } else {
            url
        }
        // F4 confirm-external-links: web links wait for the dialog (mounted
        // by AppShell); non-web schemes hand off immediately as before.
        val isWeb = cleaned.startsWith("http://") || cleaned.startsWith("https://")
        if (isWeb && confirmRequired()) {
            pendingExternalLink = cleaned
        } else {
            openNow(cleaned)
        }
    }

    private fun openNow(cleaned: String) {
        runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(java.net.URI(cleaned))
            } else {
                // No registered browser (headless/server): say so instead of failing silently.
                Log.w("DesktopUx", "no browser available to open $cleaned")
            }
        }.onFailure { Log.w("DesktopUx", "could not open $cleaned: ${it.message}") }
    }

    /** Confirmation dialog for an http(s) link held by [openExternal]; no-op when idle. */
    @Composable
    fun ExternalLinkConfirmDialog() {
        val url = pendingExternalLink ?: return
        AlertDialog(
            onDismissRequest = { pendingExternalLink = null },
            title = { Text("OPEN EXTERNAL LINK?", style = Type.button, color = colors.text) },
            text = { Text(url, style = Type.bodyDim, color = colors.textDim) },
            confirmButton = {
                BoneButton("open in browser", primary = true) {
                    pendingExternalLink = null
                    openNow(url)
                }
            },
            dismissButton = {
                BoneButton("cancel") { pendingExternalLink = null }
            },
            containerColor = colors.surface,
        )
    }

    /** Native "save as" dialog; returns the chosen file or null if cancelled. */
    fun chooseSaveFile(parentTitle: String, suggestedName: String): File? {
        return runCatching {
            val dialog = java.awt.FileDialog(
                null as java.awt.Frame?,
                "Save image",
                java.awt.FileDialog.SAVE,
            )
            dialog.file = suggestedName
            dialog.isVisible = true
            val dir = dialog.directory
            val name = dialog.file
            if (dir == null || name == null) null else File(dir, name)
        }.getOrNull()
    }

    /** Native "open file" dialog; returns the chosen file or null if cancelled. */
    fun chooseOpenFile(parentTitle: String): File? {
        return runCatching {
            val dialog = java.awt.FileDialog(
                null as java.awt.Frame?,
                parentTitle,
                java.awt.FileDialog.LOAD,
            )
            dialog.isVisible = true
            val dir = dialog.directory
            val name = dialog.file
            if (dir == null || name == null) null else File(dir, name)
        }.getOrNull()
    }

    fun openInFileManager(file: File) {
        runCatching {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(file.parentFile ?: file)
        }
    }
}

/** Shared error surface: nothing fails silently in the UI. */
@Composable
fun ErrorDialog(message: String?, onDismiss: () -> Unit) {
    if (message == null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("SOMETHING WENT WRONG", style = Type.button, color = colors.danger) },
        text = { Text(message, style = Type.bodyDim, color = colors.text) },
        confirmButton = { BoneButton("dismiss", onClick = onDismiss) },
        containerColor = colors.surface,
    )
}
