package com.example.anthropic.services

import com.example.anthropic.ClaudeProfile
import com.example.anthropic.api.AnthropicApiService
import com.example.anthropic.settings.AnthropicSettingsState
import com.example.anthropic.settings.ClaudeProjectSettings

/**
 * Whose usage is shown in a project. Projects with equal accounts share one tracker.
 */
internal sealed interface ClaudeAccount {
    /** Prepares the service for a request. Returns an error message when there is nothing to authorize with. */
    fun authorize(api: AnthropicApiService): String?

    data class Token(private val value: String?) : ClaudeAccount {
        override fun authorize(api: AnthropicApiService): String? {
            if (value.isNullOrBlank()) return "No access token configured."
            api.initializeWithToken(value)
            return null
        }

        // Keep the token out of logs.
        override fun toString() = "manual token"
    }

    data class Profile(private val profile: ClaudeProfile) : ClaudeAccount {
        // Claude Code rotates the token, so this is called before every request.
        override fun authorize(api: AnthropicApiService): String? =
            if (api.initializeWithAutoDiscovery(profile)) null
            else "No Claude Code credentials found for ${profile.configDir}. Please install Claude Code and sign in."

        override fun toString() = profile.configDir.toString()
    }

    companion object {
        /** Project settings win over the global ones. Reads the password storage, do not call on EDT. */
        fun resolve(project: ClaudeProjectSettings, global: AnthropicSettingsState): ClaudeAccount = when {
            project.useProjectToken -> Token(project.getAccessToken())
            project.profileOverride != null -> Profile(project.profile)
            global.useManualToken -> Token(global.getSecureAccessToken())
            else -> Profile(project.profile)
        }
    }
}
