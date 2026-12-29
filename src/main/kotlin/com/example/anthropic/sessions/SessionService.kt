package com.example.anthropic.sessions

import com.example.anthropic.cli.ClaudeCli
import com.example.anthropic.cli.ClaudeCliException
import com.example.anthropic.sessions.live.LiveSessionService
import com.example.anthropic.sessions.model.SessionEntry
import com.example.anthropic.sessions.parser.SessionIndexParser
import com.example.anthropic.sessions.parser.SessionJsonlScanner
import com.example.anthropic.settings.ClaudeProjectSettings
import com.example.anthropic.terminal.ClaudeCommand
import com.example.anthropic.terminal.ClaudeTerminal
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.messages.Topic
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.attribute.FileTime
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.name
import kotlin.io.path.deleteIfExists

@Service(Service.Level.PROJECT)
class SessionService(private val project: Project) : Disposable {
    private val log = logger<SessionService>()
    @Volatile
    private var cachedSessions: List<SessionEntry> = emptyList()
    private var watcherThread: Thread? = null
    private val sessionFileCache = ConcurrentHashMap<Path, Pair<FileTime, SessionEntry>>()

    companion object {
        private val ID = Regex("[A-Za-z0-9_-]+")

        val SESSIONS_CHANGED_TOPIC = Topic.create(
            "Claude Sessions Changed",
            SessionsChangedListener::class.java
        )

        fun getInstance(project: Project): SessionService =
            project.getService(SessionService::class.java)

    }

    private val projectSettings: ClaudeProjectSettings
        get() = ClaudeProjectSettings.getInstance(project)

    /**
     * Directory with sessions of all projects of the active profile.
     */
    fun getClaudeProjectsDir(): Path = projectSettings.profile.projectsDir

    private val settings: SessionSettings
        get() = SessionSettings.getInstance(project)

    init {
        startFileWatcher()
        refresh()
    }

    /**
     * Watch the sessions directory for changes using NIO WatchService.
     * Detects new/modified/deleted .jsonl files and sessions-index.json updates.
     */
    private fun startFileWatcher() {
        watcherThread?.interrupt()

        val dir = getSessionsDirectory()
        watcherThread = thread(isDaemon = true, name = "claude-sessions-watcher") {
            try {
                // Claude Code creates the directory with the first session of the project.
                if (!dir.exists()) {
                    while (!dir.exists()) Thread.sleep(2000)
                    refresh()
                }

                FileSystems.getDefault().newWatchService().use { watchService ->
                    dir.register(
                        watchService,
                        StandardWatchEventKinds.ENTRY_CREATE,
                        StandardWatchEventKinds.ENTRY_MODIFY,
                        StandardWatchEventKinds.ENTRY_DELETE
                    )

                    while (!Thread.currentThread().isInterrupted) {
                        val key = watchService.poll(2, java.util.concurrent.TimeUnit.SECONDS) ?: continue
                        val relevant = key.pollEvents().any { event ->
                            val context = event.context()?.toString() ?: return@any false
                            context == "sessions-index.json" || context.endsWith(".jsonl")
                        }
                        key.reset()
                        if (relevant) {
                            // Small delay to let the file finish writing.
                            Thread.sleep(200)
                            refresh()
                        }
                    }
                }
            } catch (e: InterruptedException) {
                // Watcher stopped or restarted.
            } catch (e: Exception) {
                log.warn("File watcher error: ${e.message}", e)
            }
        }
    }

    /**
     * Decode encoded project path back to display format.
     * -Users-smidl-Desktop-ccup -> /Users/smidl/Desktop/ccup
     * E-laragon-www-wpforms -> E:\laragon\www\wpforms (Windows)
     */
    private fun decodeProjectPath(encodedName: String): String {
        val parts = encodedName.split("-").filter { it.isNotEmpty() }
        if (parts.isEmpty()) return encodedName

        // Check if first part looks like a Windows drive letter (single letter).
        val firstPart = parts.first()
        return if (firstPart.length == 1 && firstPart[0].isLetter()) {
            // Windows path: E-laragon-www -> E:\laragon\www
            "${firstPart}:\\${parts.drop(1).joinToString("\\")}"
        } else {
            // Unix path: -Users-smidl -> /Users/smidl
            "/${parts.joinToString("/")}"
        }
    }

    /**
     * Get path to sessions-index.json.
     * Uses custom directory if set, otherwise uses current project path.
     */
    fun getSessionsIndexPath(): Path {
        val customDir = settings.customSessionsDirectory
        if (customDir != null) {
            return Path.of(customDir, "sessions-index.json")
        }

        val projectPath = project.basePath ?: return getClaudeProjectsDir().resolve("sessions-index.json")
        return projectSettings.profile.projectDir(projectPath).resolve("sessions-index.json")
    }

    /**
     * Get the current sessions directory (without sessions-index.json).
     */
    fun getSessionsDirectory(): Path {
        return getSessionsIndexPath().parent
    }

    /**
     * Get display name for the current sessions directory.
     */
    fun getSessionsDirectoryDisplayName(): String {
        if (settings.allProjects) return "All Projects"
        val customDir = settings.customSessionsDirectory
        if (customDir != null) {
            // Extract the last component (encoded project path).
            val path = Path.of(customDir)
            return path.fileName?.toString() ?: customDir
        }
        return "Current Project"
    }

    /**
     * Set custom sessions directory and refresh.
     */
    fun setSessionsDirectory(path: String?) {
        settings.allProjects = false
        settings.customSessionsDirectory = path
        if (path != null) {
            settings.addRecentDirectory(path)
        }
        reload()
    }

    fun showAllProjects() {
        settings.allProjects = true
        settings.customSessionsDirectory = null
        reload()
    }

    /**
     * Load sessions again after the directory has changed.
     */
    fun reload() {
        sessionFileCache.clear()
        restartFileWatcher()
        refresh()
    }

    /**
     * List available Claude project directories.
     * Includes directories with sessions-index.json or any .jsonl session files.
     */
    fun listAvailableProjects(): List<ClaudeProjectInfo> {
        val projectsDir = getClaudeProjectsDir()
        if (!projectsDir.exists()) return emptyList()

        return try {
            Files.list(projectsDir).use { stream ->
                stream
                    .filter { Files.isDirectory(it) }
                    .filter { dir ->
                        try {
                            Files.exists(dir.resolve("sessions-index.json")) ||
                                Files.list(dir).use { files ->
                                    files.anyMatch { it.toString().endsWith(".jsonl") }
                                }
                        } catch (e: Exception) {
                            false
                        }
                    }
                    .map { dir ->
                        val name = dir.fileName.toString()
                        val decodedPath = decodeProjectPath(name)
                        ClaudeProjectInfo(
                            directoryPath = dir.toString(),
                            encodedName = name,
                            decodedPath = decodedPath
                        )
                    }
                    .toList()
                    .sortedBy { it.decodedPath }
            }
        } catch (e: Exception) {
            log.warn("Failed to list Claude projects: ${e.message}")
            emptyList()
        }
    }

    /**
     * Restart file watcher for new directory.
     */
    private fun restartFileWatcher() {
        startFileWatcher()
    }

    private fun sessionDirectories(): List<Path> {
        val current = getSessionsDirectory()
        val projectPath = project.basePath
        val others = when {
            settings.allProjects -> listDirectories(getClaudeProjectsDir())
            settings.customSessionsDirectory != null || projectPath == null -> emptyList()
            // Sessions started with --worktree are saved next to the ones of the project.
            else -> listDirectories(getClaudeProjectsDir()).filter { it.name.startsWith("${current.name}--claude-worktrees-") }
        }
        return (listOf(current) + others).distinct()
    }

    private fun listDirectories(parent: Path): List<Path> = list(parent) { Files.isDirectory(it) }

    private fun listSessionFiles(directory: Path): List<Path> =
        list(directory) { it.extension == "jsonl" && Files.isRegularFile(it) }

    private fun list(directory: Path, filter: (Path) -> Boolean): List<Path> {
        if (!directory.exists()) return emptyList()
        return try {
            Files.list(directory).use { stream -> stream.filter(filter).toList() }
        } catch (e: IOException) {
            log.warn("Failed to list $directory: ${e.message}")
            emptyList()
        }
    }

    /**
     * Load sessions from disk with incremental caching.
     * Only re-parses .jsonl files whose modification time has changed.
     * Must be called from a background thread.
     */
    @Synchronized
    private fun loadSessions(): List<SessionEntry> {
        val files = sessionDirectories().flatMap(::listSessionFiles)

        // Incremental cache: remove deleted, only re-parse changed files.
        sessionFileCache.keys.retainAll(files.toSet())
        files.parallelStream().forEach { file ->
            try {
                val mtime = Files.getLastModifiedTime(file)
                if (sessionFileCache[file]?.first != mtime) {
                    val entry = SessionJsonlScanner.parseSessionFile(file)
                    if (entry != null) {
                        sessionFileCache[file] = mtime to entry
                    } else {
                        sessionFileCache.remove(file)
                    }
                }
            } catch (e: Exception) {
                log.warn("Failed to check session file $file: ${e.message}")
            }
        }

        val scannedSessions = sessionFileCache.values
            .map { it.second }
            .filter { !it.isSidechain && it.messageCount > 0 && it.firstPrompt != null }
            .sortedByDescending { it.modified }

        // Enrich with summaries from sessions-index.json.
        val indexPath = getSessionsIndexPath()
        val indexMap = try {
            SessionIndexParser.parse(indexPath).associateBy { it.sessionId }
        } catch (e: Exception) {
            emptyMap()
        }

        return scannedSessions.map { scanned ->
            val indexed = indexMap[scanned.sessionId]
            // Titles from the session file are newer than the index, which current versions no longer write.
            if (scanned.summary == null && indexed?.summary != null) {
                scanned.copy(summary = indexed.summary)
            } else {
                scanned
            }
        }
    }

    /**
     * Get cached sessions (never triggers I/O on the calling thread).
     */
    fun getSessions(): List<SessionEntry> = cachedSessions

    /**
     * Refresh sessions from disk and notify listeners.
     * Runs I/O on a background thread, then updates UI on EDT.
     */
    fun refresh() {
        ApplicationManager.getApplication().executeOnPooledThread {
            val sessions = loadSessions()
            ApplicationManager.getApplication().invokeLater({
                cachedSessions = sessions
                project.messageBus.syncPublisher(SESSIONS_CHANGED_TOPIC).onSessionsChanged()
            }, project.disposed)
        }
    }

    /**
     * Start a new Claude Code session in the IDE terminal.
     */
    fun newSession() {
        executeInTerminal("claude")
    }

    /**
     * Resume a session in the IDE terminal.
     */
    fun resumeSession(sessionId: String, projectPath: String? = null) {
        executeInTerminal("claude --resume ${requireId(sessionId)}", projectPath)
    }

    /**
     * Fork a session in the IDE terminal.
     */
    fun forkSession(sessionId: String, projectPath: String? = null) {
        executeInTerminal("claude --resume ${requireId(sessionId)} --fork-session", projectPath)
    }

    /**
     * Delete a session: remove the .jsonl file, update sessions-index.json, and refresh.
     * Runs all I/O on a background thread.
     */
    fun deleteSession(session: SessionEntry) {
        ApplicationManager.getApplication().executeOnPooledThread {
            try {
                val fullPath = session.fullPath
                if (fullPath != null) {
                    Path.of(fullPath).deleteIfExists()
                }
                if (fullPath != null) {
                    removeFromIndex(session.sessionId, Path.of(fullPath).resolveSibling("sessions-index.json"))
                }
                val sessions = loadSessions()
                ApplicationManager.getApplication().invokeLater({
                    cachedSessions = sessions
                    project.messageBus.syncPublisher(SESSIONS_CHANGED_TOPIC).onSessionsChanged()
                }, project.disposed)
            } catch (e: Exception) {
                log.warn("Failed to delete session ${session.sessionId}: ${e.message}", e)
            }
        }
    }

    /**
     * Remove a session entry from sessions-index.json by sessionId.
     */
    private fun removeFromIndex(sessionId: String, indexPath: Path) {
        if (!indexPath.exists()) return

        try {
            val json = indexPath.toFile().readText(Charsets.UTF_8)
            val index = com.google.gson.Gson().fromJson(
                json,
                com.example.anthropic.sessions.model.SessionsIndex::class.java
            ) ?: return

            val filtered = index.entries.filter { it.sessionId != sessionId }
            val updated = index.copy(entries = filtered)

            val gson = com.google.gson.GsonBuilder().setPrettyPrinting().create()
            indexPath.toFile().writeText(gson.toJson(updated), Charsets.UTF_8)
        } catch (e: Exception) {
            log.warn("Failed to update sessions-index.json: ${e.message}", e)
        }
    }

    /** Open a background session in the IDE terminal. */
    fun attach(backgroundId: String) = executeInTerminal("claude attach ${requireId(backgroundId)}")

    /** Show recent output of a background session in the IDE terminal. */
    fun showLogs(backgroundId: String) = executeInTerminal("claude logs ${requireId(backgroundId)}")

    fun stopBackground(backgroundId: String) =
        runInBackground("Session was not stopped", listOf("stop", requireId(backgroundId)), ClaudeCli.scratchDirectory)

    /** Remove a background session from the list with its worktree. The conversation is kept. */
    fun removeBackground(backgroundId: String) =
        runInBackground("Session was not removed", listOf("rm", requireId(backgroundId)), ClaudeCli.scratchDirectory)

    /** `/rename` is handled by Claude Code itself and does not call the model. */
    fun rename(session: SessionEntry, name: String) {
        val directory = Path.of(session.projectPath ?: return)
        if (!directory.exists()) {
            notifyError("Session was not renamed", "Its directory does not exist anymore: $directory")
            return
        }
        val arguments = listOf("-p", "/rename ${name.replace(Regex("\\s+"), " ").trim()}", "--resume", requireId(session.sessionId), "--safe-mode")
        runInBackground("Session was not renamed", arguments, directory)
    }

    private fun runInBackground(errorTitle: String, arguments: List<String>, directory: Path) {
        ApplicationManager.getApplication().executeOnPooledThread {
            try {
                ClaudeCli.instance.run(projectSettings.profile, arguments, directory)
            } catch (e: ClaudeCliException) {
                notifyError(errorTitle, e.message.orEmpty())
            }
            service<LiveSessionService>().refresh()
            refresh()
        }
    }

    private fun notifyError(title: String, text: String) {
        NotificationGroupManager.getInstance().getNotificationGroup("Claude Sessions")
            .createNotification(title, StringUtil.escapeXmlEntities(text), NotificationType.ERROR)
            .notify(project)
    }

    /** Ids come from files and become a part of a shell command. */
    private fun requireId(id: String): String {
        require(ID.matches(id)) { "Unexpected session id: $id" }
        return id
    }

    private fun executeInTerminal(command: String, workingDirectory: String? = null) {
        prepareCommand(command) {
            ClaudeTerminal.run(project, it, workingDirectory ?: project.basePath, "Claude Session")
        }
    }

    /** Runs [action] on EDT with the command adapted to the shell of the IDE terminal. */
    internal fun prepareCommand(command: String, shellPath: () -> String = ::shellPath, action: (String) -> Unit) {
        val application = ApplicationManager.getApplication()
        // The IDE may detect the shell on first access, which is forbidden on EDT.
        application.executeOnPooledThread {
            val shell = ClaudeCommand.shellOf(shellPath(), SystemInfo.isWindows)
            val shellCommand = ClaudeCommand.build(command, shell, projectSettings.profileOverride)
            application.invokeLater({ action(shellCommand) }, project.disposed)
        }
    }

    private fun shellPath(): String =
        org.jetbrains.plugins.terminal.TerminalProjectOptionsProvider.getInstance(project).shellPath

    override fun dispose() {
        watcherThread?.interrupt()
        watcherThread = null
        sessionFileCache.clear()
        log.info("Disposing SessionService")
    }
}

interface SessionsChangedListener {
    fun onSessionsChanged()
}

/**
 * Info about a Claude project directory.
 */
data class ClaudeProjectInfo(
    val directoryPath: String,
    val encodedName: String,
    val decodedPath: String
)
