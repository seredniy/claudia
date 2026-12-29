# Claudia

JetBrains IDE plugin for [Claude Code](https://code.claude.com) users. Independent, not made by Anthropic.

## Features

- **Live sessions**: see which Claude Code sessions are working or waiting for you, and get notified.
- **Session Browser**: search, resume, fork, rename and delete sessions of the project or of all projects.
- **Delegate to Claude**: start a background task from the selected code, a TODO or files, optionally in a separate git worktree.
- **Usage Bar**: 5-hour and 7-day plan limits in the status bar.
- **Memory and Configuration**: memory, rules, skills, agents, commands and settings in one tree.
- **Send to Claude**: add `@path/to/file` to the terminal from Project View or with `Cmd+Shift+.` / `Ctrl+Alt+.`.

## Configuration

`Settings` → `Tools` → `Claudia Settings`

To use another Claude account in one project, choose its config directory (`CLAUDE_CONFIG_DIR`) in `Project Account`.

## How it gets the data

| Data | Source |
|---|---|
| Plan limits | `claude -p /usage`, costs no tokens |
| Live sessions | `claude agents --json --all` |
| Saved sessions | `projects/` in the Claude config directory |

The plugin does not read or store Claude credentials. The format of saved sessions is internal to Claude Code and may change.

## Requirements

- JetBrains IDE 2024.2+
- Claude Code in `PATH`. Developed with 2.1.358; without `claude agents --json` the live status is not shown.

## Development

```bash
./gradlew test buildPlugin    # build/distributions/claudia-<version>.zip
./gradlew verifyPlugin        # compatibility with 2024.2, 2025.3 and 2026.3
```

JDK 21+ is required.

## License

MIT
