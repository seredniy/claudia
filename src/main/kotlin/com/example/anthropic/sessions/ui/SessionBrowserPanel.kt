package com.example.anthropic.sessions.ui

import com.example.anthropic.sessions.ClaudeProjectInfo
import com.example.anthropic.sessions.SessionService
import com.example.anthropic.sessions.SessionSettings
import com.example.anthropic.sessions.SessionsChangedListener
import com.example.anthropic.sessions.live.LiveSession
import com.example.anthropic.sessions.live.LiveSessionListener
import com.example.anthropic.sessions.live.LiveSessionService
import com.example.anthropic.sessions.model.SessionEntry
import com.example.anthropic.tasks.DelegateToClaudeAction
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.components.service
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.example.anthropic.sessions.model.SessionListItem
import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.JBColor
import com.intellij.ui.PopupHandler
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Font
import java.awt.datatransfer.StringSelection
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * Main panel for the Session Browser tool window.
 */
class SessionBrowserPanel(private val project: Project, private val parentDisposable: Disposable) {
    val mainPanel: JPanel = JPanel(BorderLayout())
    private val service: SessionService = SessionService.getInstance(project)
    private var listModel = DefaultListModel<SessionListItem>()
    private val sessionList = object : JBList<SessionListItem>(listModel) {
        override fun getToolTipText(event: MouseEvent): String? {
            val index = locationToIndex(event.point)
            if (index < 0) return null
            val cellBounds = getCellBounds(index, index) ?: return null
            if (!cellBounds.contains(event.point)) return null
            val item = model.getElementAt(index)
            if (item is SessionListItem.Session) {
                return buildSessionTooltip(item.entry)
            }
            return null
        }
    }
    private val searchField = SearchTextField(false)
    private val emptyLabel = JLabel("No sessions found", SwingConstants.CENTER)
    private var allSessions: List<SessionEntry> = emptyList()
    private val liveService = service<LiveSessionService>()
    private var liveSessions: List<LiveSession> = emptyList()
    private var hoveredIndex: Int = -1
    private var selectedBranch: String? = null
    private val cardLayout = java.awt.CardLayout()
    private val centerPanel = JPanel(cardLayout)
    private val statusLabel = JLabel()
    private var statusTimer: Timer? = null

    init {
        setupUI()
        loadSessions()
        subscribeToChanges()
    }

    /**
     * Get the selected session entry, skipping headers.
     */
    private fun getSelectedSession(): SessionEntry? = getSelectedItem()?.entry

    private fun getSelectedItem(): SessionListItem.Session? = sessionList.selectedValue as? SessionListItem.Session

    /** Attach to a background session, or resume a saved one. */
    private fun openSelectedSession() {
        val item = getSelectedItem() ?: return
        val live = item.live
        when {
            live?.backgroundId != null -> service.attach(live.backgroundId)
            live?.isRunning == true -> showStatus("Already open in another terminal")
            else -> service.resumeSession(item.entry.sessionId, item.entry.projectPath)
        }
    }

    private fun deleteSelectedSession() {
        val item = getSelectedItem() ?: return
        if (item.live != null) {
            showStatus("Stop or remove the session first")
            return
        }
        val session = item.entry
        val confirm = Messages.showYesNoDialog(
            project,
            "Delete session '${session.displayTitle}'?\n\nSession ID: ${session.sessionId}",
            "Delete Session",
            Messages.getWarningIcon()
        )
        if (confirm == Messages.YES) service.deleteSession(session)
    }

    private fun renameSelectedSession() {
        val session = getSelectedSession() ?: return
        val name = Messages.showInputDialog(project, "Session name:", "Rename Session", null, session.displayTitle, null)
        if (!name.isNullOrBlank() && name != session.displayTitle) {
            service.rename(session, name)
            showStatus("Renaming...")
        }
    }

    private fun removeBackgroundSession(backgroundId: String) {
        val confirm = Messages.showYesNoDialog(
            project,
            "Remove this background session from the list?\n\n" +
                "Its worktree is deleted if it has no unsaved work. The conversation is kept.",
            "Remove Background Session",
            Messages.getQuestionIcon()
        )
        if (confirm == Messages.YES) service.removeBackground(backgroundId)
    }

    private fun setupUI() {
        // Top panel: search + buttons in one row.
        val toolbar = createToolbar()
        val topPanel = JPanel(BorderLayout())

        searchField.textEditor.emptyText.text = "Search sessions..."
        searchField.textEditor.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = filterSessions()
            override fun removeUpdate(e: DocumentEvent) = filterSessions()
            override fun changedUpdate(e: DocumentEvent) = filterSessions()
        })

        topPanel.add(searchField, BorderLayout.CENTER)
        topPanel.add(toolbar.component, BorderLayout.EAST)
        mainPanel.add(topPanel, BorderLayout.NORTH)

        // Session list.
        val cellRenderer = SessionCellRenderer { hoveredIndex }
        sessionList.cellRenderer = cellRenderer
        sessionList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        sessionList.fixedCellHeight = -1

        // Tooltip: fast appearance, wider dismiss.
        val ttm = ToolTipManager.sharedInstance()
        ttm.registerComponent(sessionList)
        ttm.initialDelay = 300
        ttm.dismissDelay = 15000

        // Hover highlight.
        sessionList.addMouseMotionListener(object : java.awt.event.MouseMotionAdapter() {
            override fun mouseMoved(e: MouseEvent) {
                val index = sessionList.locationToIndex(e.point)
                val bounds = sessionList.getCellBounds(index, index)
                val newHovered = if (index >= 0 && bounds != null && bounds.contains(e.point)) {
                    val item = listModel.getElementAt(index)
                    if (item is SessionListItem.Session) index else -1
                } else -1
                if (newHovered != hoveredIndex) {
                    hoveredIndex = newHovered
                    sessionList.repaint()
                }
            }
        })
        sessionList.addMouseListener(object : MouseAdapter() {
            override fun mouseExited(e: MouseEvent) {
                if (hoveredIndex != -1) {
                    hoveredIndex = -1
                    sessionList.repaint()
                }
            }
        })

        // Double-click to resume.
        sessionList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) {
                    openSelectedSession()
                }
            }
        })

        // Right-click context menu.
        sessionList.addMouseListener(object : PopupHandler() {
            override fun invokePopup(comp: java.awt.Component, x: Int, y: Int) {
                val index = sessionList.locationToIndex(java.awt.Point(x, y))
                if (index >= 0) {
                    val item = listModel.getElementAt(index)
                    if (item is SessionListItem.Session) {
                        sessionList.selectedIndex = index
                        val group = createContextMenuGroup(item)
                        val popupMenu = ActionManager.getInstance()
                            .createActionPopupMenu("SessionBrowserContext", group)
                        popupMenu.component.show(comp, x, y)
                    }
                }
            }
        })

        // Keyboard shortcuts.
        sessionList.inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "resumeSession")
        sessionList.actionMap.put("resumeSession", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent?) {
                openSelectedSession()
            }
        })

        sessionList.inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "deleteSession")
        sessionList.inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, 0), "deleteSession")
        sessionList.actionMap.put("deleteSession", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent?) {
                deleteSelectedSession()
            }
        })

        // Empty state.
        emptyLabel.foreground = JBColor.GRAY
        emptyLabel.border = JBUI.Borders.empty(20)

        // Card layout for switching between list and empty state.
        centerPanel.add(JBScrollPane(sessionList), "list")
        centerPanel.add(emptyLabel, "empty")
        mainPanel.add(centerPanel, BorderLayout.CENTER)

        // Status bar at bottom.
        statusLabel.foreground = JBColor.GRAY
        statusLabel.font = statusLabel.font.deriveFont(Font.PLAIN, 11f)
        statusLabel.border = JBUI.Borders.empty(4, 8)
        statusLabel.isVisible = false
        mainPanel.add(statusLabel, BorderLayout.SOUTH)
    }

    private fun createToolbar(): ActionToolbar {
        val group = DefaultActionGroup().apply {
            add(object : AnAction("New Session", "Start a new Claude Code session", AllIcons.General.Add) {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun actionPerformed(e: AnActionEvent) {
                    service.newSession()
                }
            })
            add(object : AnAction("Delegate to Claude...", "Start a task in background", AllIcons.Actions.Lightning) {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun actionPerformed(e: AnActionEvent) = DelegateToClaudeAction.open(project, "")
            })
            add(createBranchFilterAction())
            add(createDirectoryPickerAction())
            add(object : AnAction("Refresh", "Reload sessions", AllIcons.Actions.Refresh) {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun actionPerformed(e: AnActionEvent) {
                    service.refresh()
                    liveService.refresh()
                    val sessionCount = listModel.elements().toList()
                        .count { it is SessionListItem.Session }
                    showStatus("Refreshed — $sessionCount sessions")
                }
            })
        }
        val toolbar = ActionManager.getInstance()
            .createActionToolbar("SessionBrowserToolbar", group, true)
        toolbar.targetComponent = mainPanel
        return toolbar
    }

    private fun createDirectoryPickerAction(): AnAction {
        return object : AnAction("Select Directory", "Choose sessions directory", AllIcons.Nodes.Folder) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT

            override fun actionPerformed(e: AnActionEvent) {
                val availableProjects = service.listAvailableProjects()
                val settings = SessionSettings.getInstance(project)

                val popupGroup = DefaultActionGroup().apply {
                    // Current project option.
                    val currentProjectLabel = if (!settings.isUsingCustomDirectory() && !settings.allProjects) {
                        "Current Project  ✓"
                    } else {
                        "Current Project"
                    }
                    add(object : AnAction(currentProjectLabel, "Use current project's sessions", null) {
                        override fun getActionUpdateThread() = ActionUpdateThread.EDT
                        override fun actionPerformed(e: AnActionEvent) {
                            selectedBranch = null
                            service.setSessionsDirectory(null)
                            showStatus("Switched to current project")
                        }
                    })

                    add(object : AnAction(if (settings.allProjects) "All Projects  ✓" else "All Projects", "Search sessions of all projects", null) {
                        override fun getActionUpdateThread() = ActionUpdateThread.EDT
                        override fun actionPerformed(e: AnActionEvent) {
                            selectedBranch = null
                            service.showAllProjects()
                            showStatus("Loading sessions of all projects...")
                        }
                    })

                    if (availableProjects.isNotEmpty()) {
                        addSeparator("Available Projects")

                        for (projectInfo in availableProjects) {
                            val isSelected = settings.customSessionsDirectory == projectInfo.directoryPath
                            val label = if (isSelected) {
                                "${projectInfo.decodedPath}  ✓"
                            } else {
                                projectInfo.decodedPath
                            }
                            add(object : AnAction(label, projectInfo.directoryPath, null) {
                                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                                override fun actionPerformed(e: AnActionEvent) {
                                    selectedBranch = null
                                    service.setSessionsDirectory(projectInfo.directoryPath)
                                    showStatus("Switched to ${projectInfo.decodedPath}")
                                }
                            })
                        }
                    }

                    // Recent directories.
                    val recentDirs = settings.recentDirectories.filter { recent ->
                        availableProjects.none { it.directoryPath == recent }
                    }
                    if (recentDirs.isNotEmpty()) {
                        addSeparator("Recent")
                        for (dir in recentDirs) {
                            val path = java.nio.file.Path.of(dir)
                            val name = path.fileName?.toString() ?: dir
                            val isSelected = settings.customSessionsDirectory == dir
                            val label = if (isSelected) "$name  ✓" else name
                            add(object : AnAction(label, dir, null) {
                                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                                override fun actionPerformed(e: AnActionEvent) {
                                    selectedBranch = null
                                    service.setSessionsDirectory(dir)
                                    showStatus("Switched to $name")
                                }
                            })
                        }
                    }

                    addSeparator()

                    // Browse action.
                    add(object : AnAction("Browse...", "Select custom directory", AllIcons.Actions.MenuOpen) {
                        override fun getActionUpdateThread() = ActionUpdateThread.EDT
                        override fun actionPerformed(e: AnActionEvent) {
                            val descriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor()
                            descriptor.title = "Select Claude Sessions Directory"
                            descriptor.description = "Select a directory containing sessions-index.json"

                            val initialDir = service.getClaudeProjectsDir()
                            val virtualFile = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
                                .findFileByNioFile(initialDir)

                            FileChooser.chooseFile(descriptor, project, virtualFile) { selected ->
                                val selectedPath = selected.path
                                selectedBranch = null
                                service.setSessionsDirectory(selectedPath)
                                showStatus("Switched to ${selected.name}")
                            }
                        }
                    })
                }

                val popup = ActionManager.getInstance()
                    .createActionPopupMenu("DirectoryPickerPopup", popupGroup)

                val component = e.inputEvent?.component ?: return
                popup.component.show(component, 0, component.height)
            }

            override fun update(e: AnActionEvent) {
                val settings = SessionSettings.getInstance(project)
                e.presentation.text = if (settings.isUsingCustomDirectory() || settings.allProjects) {
                    service.getSessionsDirectoryDisplayName()
                } else {
                    "Select Directory"
                }
            }
        }
    }

    private fun createBranchFilterAction(): AnAction {
        return object : AnAction("Filter by Branch", "Filter sessions by git branch", AllIcons.General.Filter) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT

            override fun actionPerformed(e: AnActionEvent) {
                val branches = allSessions
                    .mapNotNull { it.gitBranch?.takeIf { b -> b.isNotBlank() } }
                    .distinct()
                    .sorted()

                if (branches.isEmpty()) {
                    showStatus("No branches found")
                    return
                }

                val popupGroup = DefaultActionGroup().apply {
                    // "All branches" option.
                    add(object : AnAction(if (selectedBranch == null) "All branches  ✓" else "All branches") {
                        override fun getActionUpdateThread() = ActionUpdateThread.EDT
                        override fun actionPerformed(e: AnActionEvent) {
                            selectedBranch = null
                            filterSessions()
                        }
                    })

                    addSeparator()

                    // Branch options.
                    for (branch in branches) {
                        val label = if (branch == selectedBranch) "$branch  ✓" else branch
                        add(object : AnAction(label) {
                            override fun getActionUpdateThread() = ActionUpdateThread.EDT
                            override fun actionPerformed(e: AnActionEvent) {
                                selectedBranch = branch
                                filterSessions()
                            }
                        })
                    }
                }

                val popup = ActionManager.getInstance()
                    .createActionPopupMenu("BranchFilterPopup", popupGroup)

                val component = e.inputEvent?.component ?: return
                popup.component.show(component, 0, component.height)
            }

            override fun update(e: AnActionEvent) {
                // Highlight icon when filter is active.
                if (selectedBranch != null) {
                    e.presentation.text = "Branch: $selectedBranch"
                    e.presentation.icon = com.intellij.execution.runners.ExecutionUtil
                        .getLiveIndicator(AllIcons.General.Filter)
                } else {
                    e.presentation.text = "Filter by Branch"
                    e.presentation.icon = AllIcons.General.Filter
                }
            }
        }
    }

    private fun createContextMenuGroup(item: SessionListItem.Session): ActionGroup {
        val session = item.entry
        val live = item.live
        val backgroundId = live?.backgroundId

        fun DefaultActionGroup.item(text: String, icon: Icon? = null, action: () -> Unit) {
            add(object : AnAction(text, null, icon) {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun actionPerformed(e: AnActionEvent) = action()
            })
        }

        return DefaultActionGroup().apply {
            if (backgroundId != null) {
                item("Open in Terminal", AllIcons.Actions.Execute) { service.attach(backgroundId) }
                item("Show Logs") { service.showLogs(backgroundId) }
                if (live.isActive || live.isRunning) {
                    item("Stop", AllIcons.Actions.Suspend) { service.stopBackground(backgroundId) }
                }
                item("Remove from List...", AllIcons.General.Remove) { removeBackgroundSession(backgroundId) }
            } else if (live == null) {
                item("Resume Session", AllIcons.Actions.Execute) {
                    service.resumeSession(session.sessionId, session.projectPath)
                }
            }
            if (session.fullPath != null) {
                item("Fork Session", AllIcons.Vcs.Branch) { service.forkSession(session.sessionId, session.projectPath) }
                // A running session would overwrite the name.
                if (live?.isRunning != true) item("Rename...", AllIcons.Actions.Edit) { renameSelectedSession() }
            }
            addSeparator()
            session.pullRequest?.let { item("Open ${it.label}", AllIcons.General.Web) { BrowserUtil.browse(it.url) } }
            item("Copy Session ID", AllIcons.Actions.Copy) {
                CopyPasteManager.getInstance().setContents(StringSelection(session.sessionId))
            }
            if (live == null) {
                addSeparator()
                item("Delete Session...", AllIcons.General.Remove) { deleteSelectedSession() }
            }
        }
    }

    private fun loadSessions() {
        allSessions = service.getSessions()
        liveSessions = liveService.getSessions(project)
        filterSessions()
    }

    private fun filterSessions() {
        val items = SessionListBuilder.build(allSessions, liveSessions, searchField.text, selectedBranch)
        val selectedId = getSelectedItem()?.entry?.sessionId

        // Batch update: build new model and swap in one operation to avoid per-element repaint.
        val newModel = DefaultListModel<SessionListItem>().apply { addAll(items) }
        cardLayout.show(centerPanel, if (items.isEmpty()) "empty" else "list")
        listModel = newModel
        sessionList.model = newModel
        // The list is updated while the user works with it.
        sessionList.selectedIndex = items.indexOfFirst { it is SessionListItem.Session && it.entry.sessionId == selectedId }
    }

    private fun showStatus(text: String) {
        statusTimer?.stop()
        statusLabel.text = text
        statusLabel.isVisible = true
        statusTimer = Timer(2000) {
            statusLabel.isVisible = false
            mainPanel.revalidate()
        }
        statusTimer?.isRepeats = false
        statusTimer?.start()
        mainPanel.revalidate()
    }

    private fun buildSessionTooltip(session: SessionEntry): String {
        val sb = StringBuilder("<html><body><div style='width:320px;padding:4px'>")

        // First prompt.
        val prompt = session.firstPrompt?.takeIf { it.isNotBlank() }
        if (prompt != null) {
            val escaped = prompt.take(150)
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            sb.append("<div style='margin-bottom:6px'>")
            sb.append("<b>First prompt</b><br>")
            sb.append("<span style='color:gray'>$escaped")
            if (prompt.length > 150) sb.append("...")
            sb.append("</span></div>")
        }

        // Metadata table.
        sb.append("<table cellpadding='1' cellspacing='0'>")

        session.gitBranch?.takeIf { it.isNotBlank() }?.let {
            sb.append("<tr><td><b>Branch</b>&nbsp;&nbsp;</td><td>${StringUtil.escapeXmlEntities(it)}</td></tr>")
        }

        sb.append("<tr><td><b>Messages</b>&nbsp;&nbsp;</td><td>${session.messageCount}</td></tr>")

        session.costUsd?.let {
            sb.append("<tr><td><b>Cost</b>&nbsp;&nbsp;</td><td>${SessionCellRenderer.formatCost(it)} (API prices)</td></tr>")
        }
        if (session.linesAdded != null && session.linesRemoved != null) {
            sb.append("<tr><td><b>Lines</b>&nbsp;&nbsp;</td><td>+${session.linesAdded} −${session.linesRemoved}</td></tr>")
        }
        session.projectPath?.let {
            sb.append("<tr><td><b>Directory</b>&nbsp;&nbsp;</td><td>${StringUtil.escapeXmlEntities(it)}</td></tr>")
        }

        val created = formatExactDate(session.created)
        sb.append("<tr><td><b>Created</b>&nbsp;&nbsp;</td><td>$created</td></tr>")

        val modified = formatExactDate(session.modified)
        sb.append("<tr><td><b>Modified</b>&nbsp;&nbsp;</td><td>$modified</td></tr>")

        sb.append("<tr><td><b>ID</b>&nbsp;&nbsp;</td><td><code>${session.sessionId}</code></td></tr>")

        sb.append("</table></div></body></html>")
        return sb.toString()
    }

    private fun formatExactDate(isoDate: String): String {
        return try {
            val instant = Instant.parse(isoDate)
            TOOLTIP_DATE_FORMATTER.format(instant)
        } catch (e: Exception) {
            isoDate
        }
    }

    private fun subscribeToChanges() {
        ApplicationManager.getApplication().messageBus.connect(parentDisposable)
            .subscribe(LiveSessionService.TOPIC, LiveSessionListener {
                ApplicationManager.getApplication().invokeLater({ loadSessions() }, project.disposed)
            })
        project.messageBus.connect(parentDisposable)
            .subscribe(SessionService.SESSIONS_CHANGED_TOPIC,
                object : SessionsChangedListener {
                    override fun onSessionsChanged() {
                        ApplicationManager.getApplication().invokeLater {
                            loadSessions()
                        }
                    }
                })
    }

    companion object {
        private val TOOLTIP_DATE_FORMATTER = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")
            .withZone(ZoneId.systemDefault())
    }
}
