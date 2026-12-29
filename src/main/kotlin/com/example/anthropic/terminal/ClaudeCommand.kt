package com.example.anthropic.terminal

import com.example.anthropic.ClaudeProfile

/**
 * Builds a command line that starts Claude Code with the right environment in the given shell.
 *
 * CLAUDECODE is always cleared: it is inherited when the IDE was launched from a Claude Code terminal and
 * makes `claude` think it is nested. CLAUDE_CONFIG_DIR is changed only when the project overrides the profile.
 */
internal object ClaudeCommand {
    enum class Shell { POSIX, POWERSHELL, CMD }

    fun shellOf(shellPath: String, isWindows: Boolean): Shell {
        val name = shellPath.lowercase().substringAfterLast('/').substringAfterLast('\\').removeSuffix(".exe")
        return when {
            name == "powershell" || name == "pwsh" -> Shell.POWERSHELL
            name == "cmd" || (isWindows && name.isBlank()) -> Shell.CMD
            else -> Shell.POSIX
        }
    }

    fun build(command: String, shell: Shell, profileOverride: ClaudeProfile?): String {
        val directory = profileOverride?.customDir
        val unset = listOfNotNull("CLAUDECODE", "CLAUDE_CONFIG_DIR".takeIf { profileOverride != null && directory == null })
        return when (shell) {
            Shell.POSIX -> {
                val set = directory?.let { "CLAUDE_CONFIG_DIR='${it.replace("'", "'\\''")}' " }.orEmpty()
                "env ${unset.joinToString("") { "-u $it " }}$set$command"
            }
            Shell.POWERSHELL -> {
                val set = directory?.let { "\$env:CLAUDE_CONFIG_DIR = '${it.replace("'", "''")}'; " }.orEmpty()
                unset.joinToString("") { "Remove-Item Env:$it -ErrorAction SilentlyContinue; " } + set + command
            }
            Shell.CMD -> {
                val set = directory?.let { "set \"CLAUDE_CONFIG_DIR=$it\" && " }.orEmpty()
                unset.joinToString("") { "set \"$it=\" && " } + set + command
            }
        }
    }
}
