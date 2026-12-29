package social.tbone.core.platform

import java.io.File

/**
 * Locates executables on the user's PATH.
 *
 * Platform code lives under `core/platform` (and in per-mechanism backends in
 * `core/net` / `core/store`) so that porting to a new desktop OS means adding
 * a backend, not hunting Linux-isms through shared logic. Everything here is
 * plain `java.io.File`: on Windows the caller passes an `.exe` name, on POSIX
 * the candidate must be executable.
 */
object PathLookup {

    /** PATH entries as files, in order. Injectable for tests. */
    fun pathDirs(pathEnv: String? = System.getenv("PATH")): List<File> =
        pathEnv.orEmpty()
            .split(File.pathSeparator)
            .filter { it.isNotBlank() }
            .map { File(it) }

    /** First executable named [name] found in [dirs], or null. */
    fun find(name: String, dirs: List<File> = pathDirs()): File? =
        dirs.firstOrNull { dir ->
            val candidate = File(dir, name)
            candidate.isFile && (isWindows() || candidate.canExecute())
        }

    fun isWindows(): Boolean = System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)
}
