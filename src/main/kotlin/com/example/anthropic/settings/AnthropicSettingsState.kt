package com.example.anthropic.settings

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

@State(
    name = "AnthropicSettings",
    storages = [Storage("anthropic-usage.xml")]
)
@Service(Service.Level.APP)
class AnthropicSettingsState : PersistentStateComponent<AnthropicSettingsState.State> {

    private var myState = State()

    data class State(
        var enableSessionBrowser: Boolean = true,
        var enableUsageBar: Boolean = true,
        var enableSendToClaude: Boolean = true,
        var enableMemoryViewer: Boolean = true,
        var refreshIntervalMinutes: Int = 10,
        var showNotifications: Boolean = true,
        var notifyAtPercentage: Int = 90,
        var useManualToken: Boolean = false,  // Not used since 1.0.9, see removeLegacyToken().
        var notifySessions: Boolean = true,
        var displayMode: UsageDisplayMode = UsageDisplayMode.FIVE_HOUR,  // Which limit to show in status bar
        var resetTimeDisplayMode: ResetTimeDisplayMode = ResetTimeDisplayMode.TIME_REMAINING,
        var timeBasedColoring: Boolean = false
    )

    /**
     * Which usage limit to display in the status bar.
     */
    enum class UsageDisplayMode {
        FIVE_HOUR,
        SEVEN_DAY
    }

    /**
     * Whether to show time remaining or absolute reset clock time in the status bar.
     */
    enum class ResetTimeDisplayMode {
        TIME_REMAINING,
        RESET_TIME
    }

    override fun getState(): State = myState

    override fun loadState(state: State) {
        myState = state
    }

    // Convenience accessors — feature toggles.
    var enableSessionBrowser: Boolean
        get() = myState.enableSessionBrowser
        set(value) {
            myState.enableSessionBrowser = value
        }

    var enableUsageBar: Boolean
        get() = myState.enableUsageBar
        set(value) {
            myState.enableUsageBar = value
        }

    var enableSendToClaude: Boolean
        get() = myState.enableSendToClaude
        set(value) {
            myState.enableSendToClaude = value
        }

    var enableMemoryViewer: Boolean
        get() = myState.enableMemoryViewer
        set(value) {
            myState.enableMemoryViewer = value
        }

    // Convenience accessors.
    var refreshIntervalMinutes: Int
        get() = myState.refreshIntervalMinutes
        set(value) {
            myState.refreshIntervalMinutes = value
        }

    var showNotifications: Boolean
        get() = myState.showNotifications
        set(value) {
            myState.showNotifications = value
        }

    var notifyAtPercentage: Int
        get() = myState.notifyAtPercentage
        set(value) {
            myState.notifyAtPercentage = value
        }

    var notifySessions: Boolean
        get() = myState.notifySessions
        set(value) {
            myState.notifySessions = value
        }

    var displayMode: UsageDisplayMode
        get() = myState.displayMode
        set(value) {
            myState.displayMode = value
        }

    var resetTimeDisplayMode: ResetTimeDisplayMode
        get() = myState.resetTimeDisplayMode
        set(value) {
            myState.resetTimeDisplayMode = value
        }

    var timeBasedColoring: Boolean
        get() = myState.timeBasedColoring
        set(value) {
            myState.timeBasedColoring = value
        }

    /**
     * Delete the token entered in versions before 1.0.9, the plugin does not use tokens anymore.
     */
    fun removeLegacyToken() {
        if (!myState.useManualToken) return
        PasswordSafe.instance.set(CredentialAttributes("ClaudeUsagePlugin", "claude-oauth-access-token"), null)
        myState.useManualToken = false
    }
}
