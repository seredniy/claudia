package com.example.anthropic.sessions.model

import com.example.anthropic.sessions.live.LiveSession

/**
 * Represents an item in the session list — either a date group header or a session entry.
 */
sealed class SessionListItem {
    data class Header(val title: String) : SessionListItem()
    data class Session(val entry: SessionEntry, val live: LiveSession? = null) : SessionListItem()
}
