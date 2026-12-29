package social.tbone.core.net

import social.tbone.core.Log
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Finds a tor binary. Order:
 *   1. `$TBONE_TOR_BIN` (explicit override — packaging and power users),
 *   2. `<dataDir>/tor/tor` (drop-in bundled location; Phase 8 packaging puts a
 *      real binary there or beside the app, per-arch),
 *   3. `tor` on PATH (e.g. Debian's `tor` package on trixie).
 *
 * Pure candidate construction so the search order is unit-testable without a
 * real tor installed.
 */
internal object TorBinaries {

    fun executableName(): String = if (social.tbone.core.platform.PathLookup.isWindows()) "tor.exe" else "tor"

    fun candidates(
        dataDir: File,
        envBin: String?,
        pathDirs: List<File>,
    ): List<File> = buildList {
        envBin?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
        add(File(File(dataDir, "tor"), executableName()))
        pathDirs.forEach { add(File(it, executableName())) }
    }

    fun find(
        dataDir: File,
        envBin: String? = System.getenv("TBONE_TOR_BIN"),
        pathDirs: List<File> = social.tbone.core.platform.PathLookup.pathDirs(),
    ): File? = candidates(dataDir, envBin, pathDirs).firstOrNull { f ->
        f.isFile && (social.tbone.core.platform.PathLookup.isWindows() || f.canExecute())
    }
}

/** torrc rendering + ephemeral port choice. Pure functions, unit-tested. */
internal object TorConfig {

    /** An ephemeral port the OS just said is free (small race before tor binds; tor fails loudly if taken). */
    fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private fun quoted(path: File): String {
        val p = path.absolutePath
        return if (p.contains(' ') || p.contains('\t')) "\"$p\"" else p
    }

    fun renderTorrc(dataDirectory: File, socksPort: Int, controlPort: Int): String = """
        DataDirectory ${quoted(dataDirectory)}
        SocksPort 127.0.0.1:$socksPort
        ControlPort 127.0.0.1:$controlPort
        CookieAuthentication 1
        ClientOnly 1
        AutomapHostsOnResolve 1
    """.trimIndent() + "\n"
}

/**
 * Minimal Tor control-port client: cookie AUTHENTICATE + GETINFO/SHUTDOWN.
 * Just enough to report bootstrap progress and shut tor down cleanly.
 */
internal object TorControl {

    fun cookieHex(cookieFile: File): String? = runCatching {
        if (!cookieFile.isFile) return null
        cookieFile.readBytes().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** Bootstrap progress 0..100, or null when unreachable/unparseable. */
    fun bootstrapPercent(controlPort: Int, cookieFile: File): Int? {
        val cookie = cookieHex(cookieFile) ?: return null
        val reply = request(controlPort, cookie, "GETINFO status/bootstrap-phase") ?: return null
        return Regex("""PROGRESS=(\d+)""").find(reply)?.groupValues?.get(1)?.toIntOrNull()
    }

    fun shutdown(controlPort: Int, cookieFile: File) {
        val cookie = cookieHex(cookieFile) ?: return
        runCatching { request(controlPort, cookie, "SHUTDOWN", timeoutMs = 2_000) }
    }

    private fun request(port: Int, cookieHex: String, command: String, timeoutMs: Int = 2_000): String? = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
            socket.soTimeout = timeoutMs
            val out = socket.getOutputStream()
            val input = socket.getInputStream()
            fun send(line: String) {
                out.write((line + "\r\n").toByteArray(Charsets.US_ASCII))
                out.flush()
            }
            fun readLine(): String? {
                val sb = StringBuilder()
                while (true) {
                    val b = input.read()
                    if (b == -1) return if (sb.isEmpty()) null else sb.toString()
                    if (b == '\n'.code) return sb.toString().trimEnd('\r')
                    sb.append(b.toChar())
                }
            }
            send("AUTHENTICATE $cookieHex")
            val auth = readLine() ?: return null
            if (!auth.startsWith("250")) return null
            send(command)
            val sb = StringBuilder()
            while (true) {
                val line = readLine() ?: break
                sb.append(line).append('\n')
                if (line.startsWith("250 OK") || line.startsWith("250 closing")) break
                if (line.startsWith("5")) break // error reply
            }
            sb.toString()
        }
    }.getOrNull()
}

/**
 * Owns a tor child process for TorMode.BUNDLED (desktop roadmap F1).
 *
 * Android has no equivalent — Orbot is a separate app the system starts. On
 * desktop there is no Orbot, so either the user runs tor themselves (PROXY
 * mode, handled by probing) or the app manages one (this class). The manager
 * is deliberately boring: find binary → write torrc with ephemeral ports →
 * spawn → wait for bootstrap (control port, log as fallback) → expose SOCKS.
 *
 * [start] blocks; callers run it on Dispatchers.IO. It is idempotent while
 * RUNNING and stops cleanly via the control port first, then SIGTERM/SIGKILL.
 * Nothing here claims anonymity on its own: AppCore only routes traffic once
 * [start] has succeeded or a probe answered (see Transport.resolveMode).
 */
class TorManager(private val dataDir: File) {

    enum class TorState { STOPPED, STARTING, RUNNING, FAILED }

    @Volatile
    var state: TorState = TorState.STOPPED
        private set

    @Volatile
    var failureMessage: String? = null
        private set

    private val lock = Any()
    private var process: Process? = null
    private var socksPort: Int? = null
    private var controlPort: Int? = null

    private val torDir: File get() = File(dataDir, "tor")
    private val torDataDir: File get() = File(torDir, "data")
    private val torrcFile: File get() = File(torDir, "torrc")
    private val logFile: File get() = File(torDir, "tor.log")
    private val cookieFile: File get() = File(torDataDir, "control_auth_cookie")

    fun managedProbe(): ProxyProbe? =
        if (state == TorState.RUNNING) socksPort?.let { ProxyProbe(ProxyKind.SOCKS, it) } else null

    fun findBinary(): File? = TorBinaries.find(dataDir)

    /**
     * Starts tor (or returns the running instance's endpoint). On success the
     * returned probe is the SOCKS endpoint to route through.
     */
    fun start(timeoutMs: Long = BOOTSTRAP_TIMEOUT_MS): Result<ProxyProbe> = synchronized(lock) {
        managedProbe()?.let { return Result.success(it) }

        val binary = findBinary() ?: return fail(
            "No tor binary found. Looked for \$TBONE_TOR_BIN, ${File(torDir, TorBinaries.executableName()).path}, " +
                "and `tor` on PATH. Install Tor (e.g. `sudo apt install tor`) or use Tor mode PROXY " +
                "with a Tor you run yourself."
        )

        val socks = TorConfig.freePort()
        val control = TorConfig.freePort()
        torDataDir.mkdirs()
        torrcFile.writeText(TorConfig.renderTorrc(torDataDir, socks, control))
        logFile.parentFile?.mkdirs()
        if (!logFile.exists()) logFile.createNewFile()

        state = TorState.STARTING
        failureMessage = null
        Log.i("TorManager", "starting ${binary.absolutePath} (socks 127.0.0.1:$socks, control 127.0.0.1:$control)")

        val proc = runCatching {
            ProcessBuilder(binary.absolutePath, "-f", torrcFile.absolutePath)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
                .start()
        }.getOrElse { return fail("Could not start tor (${binary.name}): ${it.message}") }
        process = proc
        socksPort = socks
        controlPort = control

        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive) {
                return fail("tor exited during startup (code ${proc.exitValue()}). Last log lines:\n${logTail()}")
            }
            val bootstrapped = TorControl.bootstrapPercent(control, cookieFile) == 100 ||
                logTailContains("Bootstrapped 100%")
            if (bootstrapped) {
                state = TorState.RUNNING
                Log.i("TorManager", "tor bootstrapped; SOCKS on 127.0.0.1:$socks")
                return Result.success(ProxyProbe(ProxyKind.SOCKS, socks))
            }
            Thread.sleep(POLL_MS)
        }
        fail("tor did not bootstrap within ${timeoutMs / 1000}s. Last log lines:\n${logTail()}")
    }

    /** Stops the managed tor, if running. Safe to call repeatedly. */
    fun stop() = synchronized(lock) {
        val proc = process ?: run {
            state = TorState.STOPPED
            return
        }
        controlPort?.let { TorControl.shutdown(it, cookieFile) }
        val exited = runCatching { proc.waitFor(5, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false)
        if (!exited && proc.isAlive) {
            proc.destroy()
            val termExited = runCatching { proc.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false)
            if (!termExited && proc.isAlive) proc.destroyForcibly()
        }
        process = null
        socksPort = null
        controlPort = null
        state = TorState.STOPPED
        Log.i("TorManager", "tor stopped")
    }

    private fun fail(message: String): Result<ProxyProbe> {
        state = TorState.FAILED
        failureMessage = message
        Log.w("TorManager", message.lines().firstOrNull() ?: message)
        // Reap a still-running child (timeout path) so we never leak tor processes.
        process?.let { proc ->
            if (proc.isAlive) proc.destroyForcibly()
        }
        process = null
        socksPort = null
        controlPort = null
        return Result.failure(IllegalStateException(message))
    }

    private fun logTailContains(needle: String): Boolean = runCatching {
        logFile.isFile && logFile.readText().contains(needle)
    }.getOrDefault(false)

    private fun logTail(lines: Int = 5): String = runCatching {
        if (!logFile.isFile) "(no tor log yet)"
        else logFile.readLines().takeLast(lines).joinToString("\n").ifBlank { "(tor log is empty)" }
    }.getOrDefault("(could not read tor log)")

    companion object {
        const val BOOTSTRAP_TIMEOUT_MS = 60_000L
        private const val POLL_MS = 500L
    }
}
