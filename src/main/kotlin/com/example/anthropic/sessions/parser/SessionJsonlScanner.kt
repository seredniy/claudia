package com.example.anthropic.sessions.parser

import com.example.anthropic.sessions.model.PullRequest
import com.example.anthropic.sessions.model.SessionEntry
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.intellij.openapi.diagnostic.logger
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.nameWithoutExtension

/**
 * Scans .jsonl session files directly to build session entries.
 * This is the primary session discovery mechanism, independent of sessions-index.json.
 */
object SessionJsonlScanner {
    private val log = logger<SessionJsonlScanner>()
    private val gson = Gson()
    private val typeRegex = """"type"\s*:\s*"([^"]+)"""".toRegex()
    private val timestampRegex = """"timestamp"\s*:\s*"([^"]+)"""".toRegex()

    internal fun parseSessionFile(file: Path): SessionEntry? {
        val sessionId = file.nameWithoutExtension

        try {
            val mtime = Files.getLastModifiedTime(file).toInstant()
            var firstUserMessage: JsonObject? = null
            var firstPrompt: String? = null
            var createdTimestamp: String? = null
            var messageCount = 0
            var customTitle: String? = null
            var aiTitle: String? = null
            var summary: String? = null
            var cost: JsonObject? = null
            var pullRequest: PullRequest? = null

            BufferedReader(InputStreamReader(Files.newInputStream(file), Charsets.UTF_8)).use { reader ->
                reader.lineSequence().forEach { line ->
                    if ("\"type\"" !in line) return@forEach
                    val typeMatch = typeRegex.find(line) ?: return@forEach
                    val type = typeMatch.groupValues[1]

                    when (type) {
                        "user" -> {
                            messageCount++
                            // Only parse JSON while we still need metadata from user messages.
                            if (firstUserMessage == null || firstPrompt == null) {
                                try {
                                    val parsed = gson.fromJson(line, JsonObject::class.java)
                                    if (firstUserMessage == null) {
                                        firstUserMessage = parsed
                                    }
                                    if (firstPrompt == null && parsed.boolean("isMeta") != true) {
                                        val text = extractPromptText(parsed.getAsJsonObject("message"))
                                        if (!text.isNullOrBlank()) {
                                            firstPrompt = text
                                        }
                                    }
                                } catch (_: Exception) { }
                            }
                        }
                        "assistant", "message" -> messageCount++
                        // Titles are rewritten as the session goes on, the last one is current.
                        "custom-title" -> customTitle = readString(line, "customTitle") ?: customTitle
                        "ai-title" -> aiTitle = readString(line, "aiTitle") ?: aiTitle
                        "cost-state" -> cost = readObject(line) ?: cost
                        "pr-link" -> pullRequest = readObject(line)?.let(::toPullRequest) ?: pullRequest
                        "summary" -> summary = readString(line, "summary") ?: summary
                        "file-history-snapshot" -> {
                            if (createdTimestamp == null) {
                                createdTimestamp = timestampRegex.find(line)?.groupValues?.getOrNull(1)
                            }
                        }
                    }
                }
            }

            val isSidechain = firstUserMessage?.boolean("isSidechain") ?: false
            val gitBranch = firstUserMessage?.string("gitBranch")
            val cwd = firstUserMessage?.string("cwd")
            val userTimestamp = firstUserMessage?.string("timestamp")

            return SessionEntry(
                sessionId = sessionId,
                summary = customTitle ?: aiTitle ?: summary,
                firstPrompt = firstPrompt,
                messageCount = messageCount,
                created = userTimestamp ?: createdTimestamp ?: mtime.toString(),
                modified = mtime.toString(),
                gitBranch = gitBranch,
                projectPath = cwd,
                isSidechain = isSidechain,
                fullPath = file.toString(),
                costUsd = cost?.number("totalCostUSD")?.toDouble(),
                linesAdded = cost?.number("totalLinesAdded")?.toInt(),
                linesRemoved = cost?.number("totalLinesRemoved")?.toInt(),
                pullRequest = pullRequest
            )
        } catch (e: Exception) {
            log.warn("Failed to parse session file $file: ${e.message}")
            return null
        }
    }

    private fun readObject(line: String): JsonObject? = try {
        gson.fromJson(line, JsonObject::class.java)
    } catch (_: Exception) {
        null
    }

    private fun readString(line: String, key: String): String? = readObject(line)?.string(key)

    private fun toPullRequest(json: JsonObject): PullRequest? {
        val url = json.string("prUrl")?.takeIf { it.startsWith("https://") } ?: return null
        return PullRequest(json.number("prNumber")?.toInt() ?: return null, url)
    }

    private fun JsonObject.number(key: String): Number? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asNumber

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }

    private fun JsonObject.boolean(key: String): Boolean? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asBoolean

    /**
     * Internal Claude Code tags that appear as user messages but aren't real prompts.
     */
    private val internalPrefixes = listOf(
        "<local-command",
        "<command-name>",
        "<command-message>",
        "<task-notification>",
        "[Request interrupted",
        "Base directory for this skill"
    )

    private fun isInternalMessage(text: String): Boolean {
        val trimmed = text.trimStart()
        return internalPrefixes.any { trimmed.startsWith(it) }
    }

    private fun extractPromptText(message: JsonObject?): String? {
        if (message == null) return null
        val content = message.get("content") ?: return null

        val text = when {
            content.isJsonPrimitive -> content.asString
            content.isJsonArray -> {
                var found: String? = null
                for (element in content.asJsonArray) {
                    if (element.isJsonObject) {
                        val obj = element.asJsonObject
                        if (obj.get("type")?.asString == "text") {
                            found = obj.get("text")?.asString
                            break
                        }
                    }
                }
                found
            }
            else -> null
        }

        if (text.isNullOrBlank() || isInternalMessage(text)) return null
        return text
    }
}