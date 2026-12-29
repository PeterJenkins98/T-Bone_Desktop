package social.tbone.core.platform

import social.tbone.core.Log
import java.io.File

/**
 * OS desktop notifications (roadmap F6). Android parity here is *in-app while
 * running* — there is no push server on either platform by design — so the
 * desktop equivalent is a local OS notification for activity that arrives
 * while the app is running/minimized. Backends live in `core/platform` so
 * other OSes (Windows toast, macOS notification centre) slot in beside this
 * one without touching callers.
 */
interface Notifier {
    fun notify(title: String, body: String)
}

/** Used where no OS notifier exists (headless, unsupported platform). */
object NoOpNotifier : Notifier {
    override fun notify(title: String, body: String) {}
}

/**
 * Linux backend: `notify-send` from libnotify (present on Debian/Ubuntu
 * desktops; `sudo apt install libnotify-bin` otherwise). Fire-and-forget:
 * the child is reaped on a daemon thread. If the binary is missing the
 * notifier quietly does nothing — the in-app inbox remains the record.
 */
class LinuxNotifier(private val binary: File? = PathLookup.find("notify-send")) : Notifier {

    val available: Boolean get() = binary != null

    override fun notify(title: String, body: String) {
        val bin = binary ?: return
        runCatching {
            val proc = ProcessBuilder(buildCommand(bin.absolutePath, title, body)).start()
            Thread { runCatching { proc.waitFor() } }.apply { isDaemon = true }.start()
        }.onFailure { Log.w("Notifier", "notify-send failed: ${it.message}") }
    }

    companion object {
        /** Pure command construction (unit-tested). */
        fun buildCommand(binaryPath: String, title: String, body: String): List<String> =
            listOf(binaryPath, "--app-name=T-Bone Desktop", title, body)

        /** Linux → notify-send; anything else → no-op for now. */
        fun create(): Notifier =
            if (PathLookup.isWindows()) NoOpNotifier else LinuxNotifier()
    }
}
