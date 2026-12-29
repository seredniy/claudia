package com.example.anthropic.sessions.live

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.file.InvalidPathException
import java.nio.file.Path

enum class LiveStatus(val label: String) {
    WAITING("Needs input"),
    WORKING("Working"),
    IDLE("Idle"),
    DONE("Done"),
    FAILED("Failed"),
    STOPPED("Stopped")
}

/**
 * Session listed by `claude agents --json --all`: running, or a background one that has ended.
 *
 * @param backgroundId short id for `claude attach|logs|stop|rm`, null for sessions running in a terminal
 * @param isRunning whether the session has a process
 */
data class LiveSession(
    val sessionId: String?,
    val backgroundId: String?,
    val name: String?,
    val cwd: String,
    val startedAt: Long,
    val status: LiveStatus,
    val waitingFor: String?,
    val isRunning: Boolean
) {
    val key: String
        get() = sessionId ?: backgroundId ?: "$cwd@$startedAt"

    /** Running or expected to continue, unlike ended background sessions. */
    val isActive: Boolean
        get() = status == LiveStatus.WAITING || status == LiveStatus.WORKING || (isRunning && backgroundId == null)

    fun belongsTo(projectPath: String): Boolean = try {
        Path.of(cwd).startsWith(Path.of(projectPath))
    } catch (_: InvalidPathException) {
        false
    }

    companion object {
        /** Throws [com.google.gson.JsonParseException] when the output is not JSON. Unknown entries are skipped. */
        fun parse(json: String): List<LiveSession> =
            JsonParser.parseString(json).asListOrEmpty().mapNotNull { (it as? JsonObject)?.let(::fromJson) }

        private fun JsonElement.asListOrEmpty(): List<JsonElement> = if (isJsonArray) asJsonArray.toList() else emptyList()

        private fun fromJson(json: JsonObject): LiveSession? {
            fun string(key: String) = json.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }

            val processStatus = string("status")
            val status = when (string("state")) {
                "blocked" -> LiveStatus.WAITING
                "working" -> LiveStatus.WORKING
                "done" -> LiveStatus.DONE
                "failed" -> LiveStatus.FAILED
                "stopped" -> LiveStatus.STOPPED
                else -> when (processStatus) {
                    "waiting" -> LiveStatus.WAITING
                    "busy" -> LiveStatus.WORKING
                    else -> LiveStatus.IDLE
                }
            }
            return LiveSession(
                sessionId = string("sessionId"),
                backgroundId = string("id"),
                name = string("name"),
                cwd = string("cwd") ?: return null,
                startedAt = json.get("startedAt")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0,
                status = status,
                waitingFor = string("waitingFor"),
                isRunning = processStatus != null
            )
        }
    }
}

/**
 * Finds sessions the user should be told about.
 */
internal class LiveSessionChanges {
    private var previous: Map<String, LiveStatus>? = null

    /** Returns nothing for the first list: these sessions did not change while the IDE was watching. */
    fun update(sessions: List<LiveSession>): List<LiveSession> {
        val before = previous
        previous = sessions.associate { it.key to it.status }
        if (before == null) return emptyList()

        return sessions.filter { session ->
            val old = before[session.key]
            old != session.status && when (session.status) {
                LiveStatus.WAITING -> true
                LiveStatus.DONE, LiveStatus.FAILED -> old == LiveStatus.WORKING || old == LiveStatus.WAITING
                else -> false
            }
        }
    }
}
