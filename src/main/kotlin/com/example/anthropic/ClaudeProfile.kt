package com.example.anthropic

import com.intellij.util.EnvironmentUtil
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.text.Normalizer

/**
 * Claude Code profile and the locations it uses. All features must resolve paths here to agree on the account.
 *
 * @param customDir value of CLAUDE_CONFIG_DIR, null for the default ~/.claude
 */
data class ClaudeProfile(val customDir: String?) {
    val configDir: Path
        get() = if (customDir == null) Path.of(userHome, ".claude") else Path.of(customDir)

    val projectsDir: Path
        get() = configDir.resolve("projects")

    val rulesDir: Path
        get() = configDir.resolve("rules")

    val credentialsFile: Path
        get() = configDir.resolve(".credentials.json")

    /** Directory where Claude Code keeps sessions and auto memory of the given project. May not exist yet. */
    fun projectDir(projectPath: String): Path = findProjectDir(projectsDir, projectPath)

    /**
     * Claude Code stores each custom profile under its own Keychain entry, suffixed with a hash of the directory.
     * There is deliberately no fallback to the default entry: it belongs to another account.
     */
    val keychainService: String by lazy {
        if (customDir == null) return@lazy KEYCHAIN_SERVICE
        val normalized = Normalizer.normalize(customDir, Normalizer.Form.NFC)
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        "$KEYCHAIN_SERVICE-${hash.take(8)}"
    }

    companion object {
        private const val KEYCHAIN_SERVICE = "Claude Code-credentials"
        private const val MAX_ENCODED_LENGTH = 200
        private val NON_ALPHANUMERIC = Regex("[^a-zA-Z0-9]")

        private val userHome: String
            get() = System.getProperty("user.home")

        /**
         * Profile of the environment the IDE runs in.
         * The login shell is checked too: a macOS IDE started from the Dock does not inherit the variable.
         */
        val default: ClaudeProfile
            get() = ClaudeProfile(EnvironmentUtil.getValue("CLAUDE_CONFIG_DIR")?.takeIf { it.isNotBlank() })

        /** Profile for a directory entered by the user, null when it is empty. */
        fun fromSetting(directory: String, home: String = userHome): ClaudeProfile? {
            val trimmed = directory.trim()
            if (trimmed.isEmpty()) return null
            val expanded = if (trimmed == "~" || trimmed.startsWith("~/")) home + trimmed.drop(1) else trimmed
            // No trailing separator: the Keychain entry depends on the exact string.
            val path = Path.of(expanded)
            return ClaudeProfile(path.toString().takeIf { path != Path.of(home, ".claude") })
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
}
