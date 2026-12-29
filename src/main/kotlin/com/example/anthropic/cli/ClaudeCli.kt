package com.example.anthropic.cli

import com.example.anthropic.ClaudeProfile
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.EnvironmentUtil
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

/** The command could not be run or failed. The message can be shown to the user. */
class ClaudeCliException(message: String) : IOException(message)

/**
 * Runs the installed Claude Code without a terminal. Blocking, do not call on EDT.
 */
fun interface ClaudeCli {
    /** Returns the standard output. */
    @Throws(ClaudeCliException::class)
    fun run(profile: ClaudeProfile, arguments: List<String>, workingDirectory: Path): String

    companion object {
        private const val TIMEOUT_MS = 30_000

        val instance = ClaudeCli(::execute)

        /** Directory for commands that are not related to a project. */
        val scratchDirectory: Path by lazy {
            Files.createDirectories(PathManager.getSystemDir().resolve("claudia")).toRealPath()
        }

        val executable: Path?
            get() = find(EnvironmentUtil.getValue("PATH").orEmpty(), System.getProperty("user.home"), SystemInfo.isWindows)

        internal fun find(path: String, home: String, isWindows: Boolean): Path? {
            val names = if (isWindows) listOf("claude.exe", "claude.cmd") else listOf("claude")
            // An IDE started from the Dock may not see the PATH of the login shell.
            val directories = path.split(File.pathSeparator).filter { it.isNotBlank() } +
                listOf("$home/.local/bin", "$home/.claude/local", "/opt/homebrew/bin", "/usr/local/bin")
            return directories.asSequence()
                .mapNotNull {
                    try {
                        Path.of(it)
                    } catch (_: InvalidPathException) {
                        null
                    }
                }
                .flatMap { directory -> names.map(directory::resolve) }
                .firstOrNull { Files.isRegularFile(it) && Files.isExecutable(it) }
        }

        internal fun environment(parent: Map<String, String>, profile: ClaudeProfile): Map<String, String> {
            // CLAUDECODE is inherited when the IDE was started from a Claude Code terminal.
            val result = parent - setOf("CLAUDECODE", "CLAUDE_CONFIG_DIR")
            return if (profile.customDir == null) result else result + ("CLAUDE_CONFIG_DIR" to profile.customDir)
        }

        private fun execute(profile: ClaudeProfile, arguments: List<String>, workingDirectory: Path): String {
            val binary = executable ?: throw ClaudeCliException("Claude Code is not installed or not in PATH.")
            // A batch file cannot receive line breaks in arguments.
            val isBatch = binary.toString().endsWith(".cmd", ignoreCase = true)
            val command = GeneralCommandLine(binary.toString())
                .withParameters(if (isBatch) arguments.map { it.replace(Regex("\\R"), " ") } else arguments)
                .withWorkDirectory(workingDirectory.toFile())
                .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE)
                .withEnvironment(environment(EnvironmentUtil.getEnvironmentMap(), profile))
                .withCharset(StandardCharsets.UTF_8)

            val output = try {
                val handler = CapturingProcessHandler(command)
                // Otherwise Claude Code waits for piped input.
                handler.process.outputStream.close()
                handler.runProcess(TIMEOUT_MS, true)
            } catch (e: com.intellij.execution.ExecutionException) {
                throw ClaudeCliException("Cannot start Claude Code: ${e.message}")
            } catch (e: IOException) {
                throw ClaudeCliException("Cannot start Claude Code: ${e.message}")
            }

            if (output.isTimeout) throw ClaudeCliException("Claude Code did not answer in ${TIMEOUT_MS / 1000} seconds.")
            if (output.exitCode != 0) {
                val details = output.stderr.ifBlank { output.stdout }.trim().take(500)
                throw ClaudeCliException(details.ifEmpty { "Claude Code exited with code ${output.exitCode}." })
            }
            return output.stdout
        }
    }
}
