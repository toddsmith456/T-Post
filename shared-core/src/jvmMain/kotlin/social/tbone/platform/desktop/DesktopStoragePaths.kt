package social.tbone.platform.desktop

import social.tbone.platform.PlatformStoragePaths
import java.io.File

/**
 * XDG Base Directory compliant storage paths for Linux (Debian, Fedora, Arch,
 * Alpine, Flatpak), macOS (`~/Library/Application Support`), and Windows (`%APPDATA%`).
 */
class DesktopStoragePaths(
    private val env: Map<String, String> = System.getenv(),
    private val osName: String = System.getProperty("os.name").orEmpty(),
    private val userHome: String = System.getProperty("user.home").orEmpty().ifBlank { "." },
    private val appDirName: String = "tpost",
) : PlatformStoragePaths {

    override val dataDir: String by lazy { resolveDir("XDG_DATA_HOME", ".local/share", "Library/Application Support", "APPDATA") }
    override val configDir: String by lazy { resolveDir("XDG_CONFIG_HOME", ".config", "Library/Preferences", "APPDATA") }
    override val cacheDir: String by lazy { resolveDir("XDG_CACHE_HOME", ".cache", "Library/Caches", "LOCALAPPDATA") }

    override fun ensureDirectories() {
        listOf(dataDir, configDir, cacheDir).forEach { File(it).mkdirs() }
    }

    private fun resolveDir(xdgVar: String, linuxFallback: String, macFallback: String, winVar: String): String {
        val lowerOs = osName.lowercase()
        val base = when {
            lowerOs.contains("mac") -> File(userHome, macFallback).path
            lowerOs.contains("win") -> env[winVar]?.takeIf { it.isNotBlank() } ?: File(userHome, "AppData/Roaming").path
            else -> env[xdgVar]?.takeIf { it.isNotBlank() } ?: File(userHome, linuxFallback).path
        }
        return File(base, appDirName).path
    }
}
