package com.example.anthropic.settings

import com.example.anthropic.ClaudeProfile
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project

/**
 * Claude account of a single project. Stored in the workspace file, which is not shared via VCS.
 */
@State(name = "ClaudiaProjectSettings", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
@Service(Service.Level.PROJECT)
class ClaudeProjectSettings : PersistentStateComponent<ClaudeProjectSettings.State> {
    data class State(
        // Empty means the default profile: CLAUDE_CONFIG_DIR or ~/.claude.
        var configDirectory: String = ""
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

    /** Null when the project uses the default profile. */
    val profileOverride: ClaudeProfile?
        get() = ClaudeProfile.fromSetting(configDirectory)

    val profile: ClaudeProfile
        get() = profileOverride ?: ClaudeProfile.default

    companion object {
        fun getInstance(project: Project): ClaudeProjectSettings = project.service()
    }
}
