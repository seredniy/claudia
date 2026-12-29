package com.example.anthropic

import com.intellij.util.EnvironmentUtil
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.text.Normalizer

/**
 * Locations used by Claude Code. All features must resolve paths here so that they agree on the active profile.
 */
object ClaudePaths {
    private const val KEYCHAIN_SERVICE = "Claude Code-credentials"
    private const val MAX_ENCODED_LENGTH = 200
    private val NON_ALPHANUMERIC = Regex("[^a-zA-Z0-9]")

    private val userHome: String
        get() = System.getProperty("user.home")

    /** CLAUDE_CONFIG_DIR, read from the login shell too: a macOS IDE started from the Dock does not inherit it. */
    private val customConfigDir: String?
        get() = EnvironmentUtil.getValue("CLAUDE_CONFIG_DIR")?.takeIf { it.isNotBlank() }

    val configDir: Path
        get() = resolveConfigDir(customConfigDir, userHome)

    val projectsDir: Path
        get() = configDir.resolve("projects")

    val rulesDir: Path
        get() = configDir.resolve("rules")

    val credentialsFile: Path
        get() = configDir.resolve(".credentials.json")

    val keychainService: String
        get() = keychainService(customConfigDir)

    /** Directory where Claude Code keeps sessions and auto memory of the given project. May not exist yet. */
    fun projectDir(projectPath: String): Path = findProjectDir(projectsDir, projectPath)

    internal fun resolveConfigDir(customDir: String?, home: String): Path =
        if (customDir.isNullOrBlank()) Path.of(home, ".claude") else Path.of(customDir)

    /**
     * Claude Code stores each custom profile under its own Keychain entry, suffixed with a hash of the directory.
     * There is deliberately no fallback to the default entry: it belongs to another account.
     */
    internal fun keychainService(customDir: String?): String {
        if (customDir.isNullOrBlank()) return KEYCHAIN_SERVICE
        val normalized = Normalizer.normalize(customDir, Normalizer.Form.NFC)
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "$KEYCHAIN_SERVICE-${hash.take(8)}"
    }

    /** /Users/me/my.app_x -> -Users-me-my-app-x, C:\www -> C--www */
    internal fun encodeProjectPath(projectPath: String): String =
        projectPath.replace(NON_ALPHANUMERIC, "-")

    internal fun findProjectDir(projectsDir: Path, projectPath: String): Path {
        val default = projectsDir.resolve(encodeProjectPath(projectPath).take(MAX_ENCODED_LENGTH))
        // Claude Code uses the resolved working directory, the IDE may have opened the project via a symlink.
        val realPath = try {
            Path.of(projectPath).toRealPath().toString()
        } catch (_: Exception) {
            projectPath
        }
        return listOf(projectPath, realPath).distinct()
            .firstNotNullOfOrNull { findExisting(projectsDir, encodeProjectPath(it)) }
            ?: default
    }

    private fun findExisting(projectsDir: Path, encoded: String): Path? {
        if (encoded.length <= MAX_ENCODED_LENGTH) {
            return projectsDir.resolve(encoded).takeIf { Files.isDirectory(it) }
        }
        // Long names are cut and get a hash suffix.
        if (!Files.isDirectory(projectsDir)) return null
        val prefix = encoded.take(MAX_ENCODED_LENGTH) + "-"
        return Files.list(projectsDir).use { dirs ->
            dirs.filter { it.fileName.toString().startsWith(prefix) }.findFirst().orElse(null)
        }
    }
}
