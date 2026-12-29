package com.example.anthropic.sessions.ui

import com.example.anthropic.sessions.live.LiveSession
import com.example.anthropic.sessions.live.LiveStatus
import com.example.anthropic.sessions.model.SessionEntry
import com.example.anthropic.sessions.model.SessionListItem
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

/**
 * Combines saved and live sessions into the list shown to the user.
 */
internal object SessionListBuilder {
    fun build(
        saved: List<SessionEntry>,
        live: List<LiveSession>,
        query: String,
        branch: String?,
        today: LocalDate = LocalDate.now()
    ): List<SessionListItem> {
        val liveById = live.associateBy { it.sessionId }
        val savedIds = saved.mapTo(HashSet()) { it.sessionId }
        // A new session has no file yet, and a session of a worktree may be saved elsewhere.
        val unsaved = live.filter { it.sessionId !in savedIds }.map { SessionListItem.Session(toEntry(it), it) }
        val all = (unsaved + saved.map { SessionListItem.Session(it, liveById[it.sessionId]) })
            .filter { branch == null || it.entry.gitBranch == branch }
            .filter { matches(it, query.trim()) }

        val (active, other) = all.partition { it.live?.isActive == true }
        val result = mutableListOf<SessionListItem>()
        if (active.isNotEmpty()) {
            result += SessionListItem.Header("Active")
            result += active.sortedWith(
                compareBy<SessionListItem.Session> { ORDER.indexOf(it.live?.status) }.thenByDescending { it.live?.startedAt }
            )
        }
        other.sortedByDescending { it.entry.modified }
            .groupBy { groupTitle(it.entry, today) }
            .forEach { (title, sessions) ->
                result += SessionListItem.Header(title)
                result += sessions
            }
        return result
    }

    private val ORDER = listOf(LiveStatus.WAITING, LiveStatus.WORKING, LiveStatus.IDLE)

    private fun matches(item: SessionListItem.Session, query: String): Boolean =
        query.isEmpty() || with(item.entry) {
            listOf(displayTitle, gitBranch, firstPrompt, sessionId, projectPath, pullRequest?.label, item.live?.name)
                .any { it?.contains(query, ignoreCase = true) == true }
        }

    private fun toEntry(live: LiveSession): SessionEntry {
        val started = Instant.ofEpochMilli(live.startedAt).toString()
        return SessionEntry(
            sessionId = live.sessionId ?: live.key,
            summary = live.name,
            firstPrompt = null,
            messageCount = 0,
            created = started,
            modified = started,
            gitBranch = null,
            projectPath = live.cwd,
            isSidechain = false,
            fullPath = null
        )
    }

    private fun groupTitle(session: SessionEntry, today: LocalDate): String {
        val date = try {
            Instant.parse(session.modified).atZone(ZoneId.systemDefault()).toLocalDate()
        } catch (_: DateTimeParseException) {
            LocalDate.MIN
        }
        return when {
            date >= today -> "Today"
            date == today.minusDays(1) -> "Yesterday"
            date >= today.with(DayOfWeek.MONDAY) -> "This Week"
            else -> "Older"
        }
    }
}
