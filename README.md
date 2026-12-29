# Claudia

[![Version](https://img.shields.io/jetbrains/plugin/v/29889)](https://plugins.jetbrains.com/plugin/29889-claudia)
[![Downloads](https://img.shields.io/jetbrains/plugin/d/29889)](https://plugins.jetbrains.com/plugin/29889-claudia)

Manage [Claude Code](https://code.claude.com) sessions from your JetBrains IDE. This is an independent plugin, not made by Anthropic.

## Install

`Settings` → `Plugins` → `Marketplace` → search for **Claudia**, or open the [Marketplace page](https://plugins.jetbrains.com/plugin/29889-claudia).

You need a JetBrains IDE 2024.2 or later and Claude Code installed and signed in.

## Features

### Claude Sessions

The tool window on the right shows sessions of the current project.

- **Live status**: sessions that are working or waiting for you are on top. You get a notification when a session needs input or a background task ends.
- **Saved sessions**: resume, fork, rename or delete them. Each one shows its branch, cost and pull request.
- **Search**: by title, prompt, branch or PR, in this project, in another one or in all projects.
- **Background sessions**: open them in the terminal, read logs, stop or remove them.

### Delegate to Claude

Select code, or put the caret on a TODO, then right-click → **Delegate to Claude...** and describe the task. Claude works on it in background, optionally in a separate git worktree, so your files stay untouched.

Claude Code has to trust the project first: start it there once and accept the prompt.

### Send to Claude

Adds `@path/to/file` to the open terminal. Right-click a file or folder, or press `Cmd+Shift+.` on macOS and `Ctrl+Alt+.` on Windows and Linux.

### Usage Bar

Shows the 5-hour or 7-day limit of your Claude plan in the status bar. Right-click it to switch, hover it for all limits. It can also show the reset time, or color the bar by comparing usage with the elapsed time.

### Claude Memory

Memory files, rules, skills, agents, commands, settings and `.mcp.json` of the user and the project in one tree.

## Settings

`Settings` → `Tools` → `Claudia Settings`. Every feature can be turned off there.

**Several Claude accounts.** The plugin uses `CLAUDE_CONFIG_DIR`, or `~/.claude` when it is not set. To use another account in one project, open `Project Account`, choose a separate config directory, start a new session from Claude Sessions and sign in.

## Privacy

The plugin does not read, store or send your Claude credentials. It asks the installed Claude Code and reads its local files:

| Data | Source |
|---|---|
| Plan limits | `claude -p /usage`, costs no tokens |
| Live sessions | `claude agents --json --all` |
| Saved sessions | `projects/` in the Claude config directory |

The format of saved sessions is internal to Claude Code, so details may disappear after its update until the plugin is updated too.

## Troubleshooting

- **`Usage: n/a`**: hover the bar to see the reason, or use `Check Claude Code` in the settings. Limits are available only with a Claude subscription.
- **No live status**: update Claude Code. The plugin is developed with 2.1.358.
- **Something else**: please [open an issue](https://github.com/seredniy/claudia/issues) and add the lines with `com.example.anthropic` from `Help` → `Show Log`.

## Development

See [BUILD_INSTRUCTIONS.md](BUILD_INSTRUCTIONS.md).

Thanks to [@JPedroBorges](https://github.com/JPedroBorges) for the reset time option and [@toxeh](https://github.com/toxeh) for coloring by pace.

## License

[MIT](LICENSE)
