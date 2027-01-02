package social.tbone.desktop.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import social.tbone.core.diagnostics.DiagnosticsOptions
import social.tbone.core.diagnostics.DiagnosticsReport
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

/**
 * F5 diagnostics export dialog (G0.2): logs and performance are independent
 * toggles, as upstream; the log section can be narrowed to WARN/ERROR and a
 * time range. Everything written has been redacted (relay hosts only — no
 * paths, ids or keys); the performance block is counts and timings only.
 */
@Composable
fun DiagnosticsDialog(app: AppCore, onMessage: (String) -> Unit, onDismiss: () -> Unit) {
    var includeLogs by remember { mutableStateOf(true) }
    var crashesOnly by remember { mutableStateOf(false) }
    var includePerformance by remember { mutableStateOf(true) }
    var rangeMs by remember { mutableStateOf(0L) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("SHARE DIAGNOSTICS", style = Type.button, color = colors.text) },
        text = {
            Column {
                Text(
                    "Log text is redacted before writing (relay hosts only — no paths, " +
                        "pubkeys, event ids or secrets). Performance is counts and timings only.",
                    style = Type.caption, color = colors.textMute,
                )
                Spacer(Modifier.height(10.dp))
                Row {
                    BoneButton(if (includeLogs) "logs: on" else "logs: off", primary = includeLogs) {
                        includeLogs = !includeLogs
                    }
                    Spacer(Modifier.width(8.dp))
                    BoneButton(
                        if (crashesOnly) "crashes only: on" else "crashes only: off",
                        primary = crashesOnly, enabled = includeLogs,
                    ) { crashesOnly = !crashesOnly }
                    Spacer(Modifier.width(8.dp))
                    BoneButton(
                        if (includePerformance) "performance: on" else "performance: off",
                        primary = includePerformance,
                    ) { includePerformance = !includePerformance }
                }
                Spacer(Modifier.height(8.dp))
                Row {
                    Text("range:  ", style = Type.caption, color = colors.textMute)
                    BoneButton("all", primary = rangeMs == 0L) { rangeMs = 0L }
                    Spacer(Modifier.width(6.dp))
                    BoneButton("last hour", primary = rangeMs == 3_600_000L) { rangeMs = 3_600_000L }
                    Spacer(Modifier.width(6.dp))
                    BoneButton("last 24h", primary = rangeMs == 86_400_000L) { rangeMs = 86_400_000L }
                }
            }
        },
        confirmButton = {
            BoneButton("save diagnostics…", primary = true) {
                val options = DiagnosticsOptions(
                    includeLogs = includeLogs,
                    crashesOnly = crashesOnly,
                    includePerformance = includePerformance,
                    rangeMs = rangeMs,
                )
                val text = app.buildDiagnostics(options)
                val name = DiagnosticsReport.suggestedFileName(options)
                app.scope.launch(Dispatchers.IO) {
                    val dest = DesktopUx.chooseSaveFile("Export diagnostics", name)
                    if (dest == null) {
                        onMessage("diagnostics export cancelled")
                    } else {
                        runCatching { dest.writeText(text, Charsets.UTF_8) }.fold(
                            onSuccess = { onMessage("diagnostics saved to ${dest.name}") },
                            onFailure = { onMessage("diagnostics export failed: ${it.message}") },
                        )
                    }
                }
                onDismiss()
            }
        },
        dismissButton = { BoneButton("cancel", onClick = onDismiss) },
        containerColor = colors.surface,
    )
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
