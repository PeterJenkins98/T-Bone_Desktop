package social.tbone.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import social.tbone.core.platform.PathLookup
import java.io.File

/**
 * TorManager (roadmap F1): torrc rendering, binary discovery order, and the
 * process lifecycle against a fake tor (a python script that binds the
 * SOCKS port from the generated torrc and prints the bootstrap line) — so
 * the lifecycle is testable on machines with no tor installed, like CI.
 */
class TorManagerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun torrcPinsLoopbackPortsAndClientOnly() {
        val torrc = TorConfig.renderTorrc(File("/data/tor/data"), socksPort = 19050, controlPort = 19051)
        assertTrue(torrc.contains("DataDirectory /data/tor/data"))
        assertTrue(torrc.contains("SocksPort 127.0.0.1:19050"))
        assertTrue(torrc.contains("ControlPort 127.0.0.1:19051"))
        assertTrue(torrc.contains("CookieAuthentication 1"))
        assertTrue(torrc.contains("ClientOnly 1"))
        assertTrue(torrc.contains("AutomapHostsOnResolve 1"))
    }

    @Test
    fun freePortIsUsable() {
        val port = TorConfig.freePort()
        assertTrue(port in 1..65535)
    }

    @Test
    fun candidateOrderEnvThenDropInThenPath() {
        val dataDir = File("/data")
        val pathDir = File("/usr/bin")
        val candidates = TorBinaries.candidates(dataDir, envBin = "/opt/tor", pathDirs = listOf(pathDir))
        assertEquals(File("/opt/tor"), candidates[0])
        assertEquals(File(dataDir, "tor/${TorBinaries.executableName()}"), candidates[1])
        assertEquals(File(pathDir, TorBinaries.executableName()), candidates[2])
    }

    @Test
    fun findPrefersDropInOverPathAndEnvOverBoth() {
        assumeFalse(PathLookup.isWindows())
        val dataDir = tmp.newFolder("data")
        val pathDir = tmp.newFolder("path")
        val dropIn = File(dataDir, "tor/${TorBinaries.executableName()}").apply {
            parentFile.mkdirs(); writeText("#!/bin/sh\n"); setExecutable(true)
        }
        val onPath = File(pathDir, TorBinaries.executableName()).apply {
            writeText("#!/bin/sh\n"); setExecutable(true)
        }
        assertEquals(dropIn, TorBinaries.find(dataDir, envBin = null, pathDirs = listOf(pathDir)))
        // env wins even over the drop-in
        val envBin = tmp.newFile("envtor").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
        assertEquals(envBin, TorBinaries.find(dataDir, envBin = envBin.absolutePath, pathDirs = listOf(pathDir)))
    }

    @Test
    fun findReturnsNullWhenNothingExists() {
        val empty = tmp.newFolder("empty")
        assertNull(TorBinaries.find(empty, envBin = null, pathDirs = listOf(File(empty, "nope"))))
    }

    @Test
    fun startFailsTruthfullyWhenTorExitsImmediately() {
        assumeFalse(PathLookup.isWindows())
        val dataDir = tmp.newFolder("data")
        val fake = File(dataDir, "tor/${TorBinaries.executableName()}").apply {
            parentFile.mkdirs()
            writeText("#!/bin/sh\necho fake tor boom >&2\nexit 3\n")
            setExecutable(true)
        }
        assertTrue(fake.isFile)
        val manager = TorManager(dataDir)
        val result = manager.start(timeoutMs = 10_000)
        assertTrue("expected failure, got $result", result.isFailure)
        assertEquals(TorManager.TorState.FAILED, manager.state)
        assertTrue(manager.failureMessage?.contains("exited during startup") == true)
        manager.stop() // must be a safe no-op after failure
        assertEquals(TorManager.TorState.STOPPED, manager.state)
    }

    @Test
    fun fakeTorLifecycleStartReachableStop() {
        assumeFalse(PathLookup.isWindows())
        val pythonOk = runCatching {
            ProcessBuilder("python3", "--version").redirectErrorStream(true).start().waitFor() == 0
        }.getOrDefault(false)
        assumeTrue("fake tor needs python3 on PATH", pythonOk)

        val dataDir = tmp.newFolder("data")
        val fake = File(dataDir, "tor/${TorBinaries.executableName()}").apply {
            parentFile.mkdirs()
            writeText(
                """
                #!/usr/bin/env python3
                import re, socket, sys
                torrc_path = sys.argv[sys.argv.index("-f") + 1]
                text = open(torrc_path).read()
                port = int(re.search(r"SocksPort 127\.0\.0\.1:(\d+)", text).group(1))
                print("Bootstrapped 100% (fake tor)", flush=True)
                srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
                srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                srv.bind(("127.0.0.1", port))
                srv.listen(5)
                while True:
                    conn, _ = srv.accept()
                    conn.close()
                """.trimIndent() + "\n"
            )
            setExecutable(true)
        }
        assertTrue(fake.isFile)

        val manager = TorManager(dataDir)
        try {
            val result = manager.start(timeoutMs = 20_000)
            assertTrue("start failed: ${result.exceptionOrNull()?.message}", result.isSuccess)
            val probe = result.getOrThrow()
            assertEquals(ProxyKind.SOCKS, probe.kind)
            assertEquals(TorManager.TorState.RUNNING, manager.state)
            assertEquals(probe, manager.managedProbe())
            assertTrue("socks port should accept connections", Transport.isPortReachable(probe.port))

            val torrc = File(dataDir, "tor/torrc").readText()
            assertTrue(torrc.contains("SocksPort 127.0.0.1:${probe.port}"))

            // Idempotent while running.
            assertEquals(probe, manager.start(timeoutMs = 1_000).getOrThrow())
        } finally {
            manager.stop()
        }
        assertEquals(TorManager.TorState.STOPPED, manager.state)
        assertNull(manager.managedProbe())
    }
}
