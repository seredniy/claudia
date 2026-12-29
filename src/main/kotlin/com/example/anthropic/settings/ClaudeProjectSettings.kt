package com.example.anthropic.settings

import com.example.anthropic.ClaudeProfile
import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project

/**
 * Claude account of a single project. Stored in the workspace file, which is not shared via VCS;
 * the token itself is kept in the IDE password storage.
 */
@State(name = "ClaudiaProjectSettings", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
@Service(Service.Level.PROJECT)
class ClaudeProjectSettings(private val project: Project) : PersistentStateComponent<ClaudeProjectSettings.State> {
    data class State(
        // Empty means the default profile: CLAUDE_CONFIG_DIR or ~/.claude.
        var configDirectory: String = "",
        var useProjectToken: Boolean = false
    )

    private var myState = State()

    override fun getState(): State = myState

    override fun loadState(state: State) {
        myState = state
    }

    var configDirectory: String
        get() = myState.configDirectory
        set(value) {
            myState.configDirectory = value.trim()
        }

    var useProjectToken: Boolean
        get() = myState.useProjectToken
        set(value) {
            myState.useProjectToken = value
        }

    /** Null when the project uses the default profile. */
    val profileOverride: ClaudeProfile?
        get() = ClaudeProfile.fromSetting(configDirectory)

    val profile: ClaudeProfile
        get() = profileOverride ?: ClaudeProfile.default

    fun getAccessToken(): String? = PasswordSafe.instance.getPassword(credentialAttributes())

    fun setAccessToken(token: String?) {
        val credentials = token?.takeIf { it.isNotBlank() }?.let { Credentials(CREDENTIAL_USER, it) }
        PasswordSafe.instance.set(credentialAttributes(), credentials)
    }

    private fun credentialAttributes() =
        CredentialAttributes("ClaudeUsagePlugin.project.${project.locationHash}", CREDENTIAL_USER)

    companion object {
        private const val CREDENTIAL_USER = "claude-oauth-access-token"

        fun getInstance(project: Project): ClaudeProjectSettings = project.service()
    }
}
