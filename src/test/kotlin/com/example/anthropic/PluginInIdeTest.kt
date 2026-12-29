package com.example.anthropic

import com.example.anthropic.memory.MemoryCategory
import com.example.anthropic.memory.MemoryService
import com.example.anthropic.memory.MemoryViewerPanel
import com.example.anthropic.sessions.SessionService
import com.example.anthropic.sessions.model.SessionListItem
import com.example.anthropic.sessions.ui.SessionBrowserPanel
import com.example.anthropic.settings.AnthropicSettingsConfigurable
import com.example.anthropic.settings.AnthropicSettingsState
import com.example.anthropic.settings.ClaudeProjectConfigurable
import com.example.anthropic.settings.ClaudeProjectSettings
import com.example.anthropic.statusbar.AnthropicUsageWidget
import com.example.anthropic.statusbar.AnthropicUsageWidgetFactory
import com.example.anthropic.usage.UsageOutputParser
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.components.service
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.CustomStatusBarWidget
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.SwingUtilities

/** Runs the plugin inside a headless IDE. */
class PluginInIdeTest : BasePlatformTestCase() {
    private lateinit var profileDir: Path

    override fun setUp() {
        super.setUp()
        profileDir = Files.createTempDirectory("claude-profile")
        val sessions = Files.createDirectories(ClaudeProfile(profileDir.toString()).projectDir(project.basePath!!))
        Files.writeString(
            sessions.resolve("11111111-2222-3333-4444-555555555555.jsonl"),
            """{"type":"user","message":{"role":"user","content":"Hi"},"cwd":"/p","gitBranch":"main"}
              |{"type":"ai-title","aiTitle":"Work profile session"}""".trimMargin()
        )
        Files.writeString(
            Files.createDirectories(sessions.resolveSibling("${sessions.fileName}--claude-worktrees-x")).resolve("aaaa.jsonl"),
            """{"type":"user","message":{"role":"user","content":"In worktree"},"cwd":"/p"}"""
        )
        Files.writeString(Files.createDirectories(sessions.resolveSibling("-other")).resolve("bbbb.jsonl"),
            """{"type":"user","message":{"role":"user","content":"Other project"},"cwd":"/o"}""")
        Files.writeString(Files.createDirectories(profileDir.resolve("skills/deploy")).resolve("SKILL.md"), "skill")
        Files.writeString(Files.createDirectories(profileDir.resolve("commands/git")).resolve("sync.md"), "command")
        Files.writeString(Files.createDirectories(sessions.resolve("memory")).resolve("MEMORY.md"), "note")
    }

    override fun tearDown() {
        try {
            ClaudeProjectSettings.getInstance(project).loadState(ClaudeProjectSettings.State())
            profileDir.toFile().deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    private fun paint(component: JComponent) {
        component.setSize(400, 400)
        UIUtil.uiTraverser(component).forEach { it.doLayout() }
        val image = BufferedImage(400, 400, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        component.paint(graphics)
        graphics.dispose()
    }

    fun `test plugin is loaded`() {
        assertTrue(PluginManagerCore.getPlugin(PluginId.getId("com.sercraft.claudia"))!!.isEnabled)
    }

    fun `test project directory switches sessions and memory`() {
        val configurable = ClaudeProjectConfigurable(project)
        val form = configurable.createComponent()
        configurable.reset()
        assertFalse(configurable.isModified)

        val field = UIUtil.findComponentOfType(form, TextFieldWithBrowseButton::class.java)!!
        field.text = "/no/such/dir"
        try {
            configurable.apply()
            fail("missing directory must be rejected")
        } catch (_: ConfigurationException) {
        }

        field.text = profileDir.toString()
        assertTrue(configurable.isModified)
        configurable.apply()
        assertFalse(configurable.isModified)

        val service = SessionService.getInstance(project)
        PlatformTestUtil.waitWithEventsDispatching("sessions of the profile are not loaded", {
            service.getSessions().any { it.displayTitle == "Work profile session" }
        }, 10)
        PlatformTestUtil.waitWithEventsDispatching("memory of the profile is not loaded", {
            MemoryService.getInstance(project).getMemoryFiles().any { it.path.startsWith(profileDir) && it.displayName == "MEMORY.md" }
        }, 10)

        val panel = SessionBrowserPanel(project, testRootDisposable)
        @Suppress("UNCHECKED_CAST")
        val list = UIUtil.findComponentOfType(panel.mainPanel, JList::class.java) as JList<SessionListItem>
        assertEquals(3, list.model.size)
        assertEquals(
            setOf("deploy", "git/sync"),
            MemoryService.getInstance(project).getMemoryFiles()
                .filter { it.category == MemoryCategory.USER_SKILLS || it.category == MemoryCategory.USER_COMMANDS }
                .map { it.displayName }.toSet()
        )
        for (i in 0 until list.model.size) {
            paint(list.cellRenderer.getListCellRendererComponent(list, list.model.getElementAt(i), i, false, false) as JComponent)
        }
        paint(MemoryViewerPanel(project, testRootDisposable).mainPanel)

        service.showAllProjects()
        PlatformTestUtil.waitWithEventsDispatching("other projects are not loaded", {
            service.getSessions().any { it.displayTitle == "Other project" }
        }, 10)
        service.setSessionsDirectory(null)
    }

    fun `test existing file is not overwritten`() {
        val rule = Files.writeString(profileDir.resolve("rule.md"), "important")
        MemoryService.getInstance(project).createFile(rule, "# rule")
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        Thread.sleep(500)
        assertEquals("important", Files.readString(rule))
    }

    fun `test usage widget is created and disposed`() {
        val factory = AnthropicUsageWidgetFactory()
        val widget = factory.createWidget(project)
        paint((widget as CustomStatusBarWidget).component)
        factory.disposeWidget(widget)
        assertTrue(Disposer.isDisposed(widget))
    }

    fun `test weekly limit of a model is named on the bar`() {
        val settings = service<AnthropicSettingsState>()
        val widget = AnthropicUsageWidget(project)
        try {
            settings.displayMode = AnthropicSettingsState.UsageDisplayMode.SEVEN_DAY
            fun barText(output: String): String {
                widget.updateUI(UsageOutputParser.parse(output, Instant.now())!!)
                return widget.barText
            }
            assertEquals("7d Fable: 12%", barText("Current week (Fable): 12% used"))
            assertEquals("7d: 20%", barText("Current week (all models): 20% used\nCurrent week (Fable): 30% used"))
        } finally {
            settings.displayMode = AnthropicSettingsState.UsageDisplayMode.FIVE_HOUR
            Disposer.dispose(widget)
        }
    }

    fun `test terminal command is built off the UI thread`() {
        assertTrue(SwingUtilities.isEventDispatchThread())
        val command = AtomicReference<String>()
        var shellReadOnEdt = true
        var actionOnEdt = false
        SessionService.getInstance(project).prepareCommand("claude", {
            shellReadOnEdt = SwingUtilities.isEventDispatchThread()
            "/usr/bin/pwsh"
        }) {
            actionOnEdt = SwingUtilities.isEventDispatchThread()
            command.set(it)
        }
        PlatformTestUtil.waitWithEventsDispatching("command is not built", { command.get() != null }, 10)
        assertFalse("the shell must not be detected on EDT", shellReadOnEdt)
        assertTrue(actionOnEdt)
        assertTrue(command.get(), command.get().startsWith("Remove-Item"))
    }

    fun `test display settings are saved`() {
        val state = AnthropicSettingsState()
        assertFalse(state.timeBasedColoring)
        assertEquals(AnthropicSettingsState.ResetTimeDisplayMode.TIME_REMAINING, state.resetTimeDisplayMode)
        val configurable = AnthropicSettingsConfigurable()
        configurable.createComponent()
        assertFalse(configurable.isModified)
        configurable.disposeUIResources()
    }
}
