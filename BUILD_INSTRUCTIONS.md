# Build Instructions

JDK 21 or later is required to run Gradle. The JDK 21 toolchain for compilation is downloaded automatically.

```bash
./gradlew test buildPlugin
```

The plugin is saved to `build/distributions/claudia-<version>.zip`. Install it with `Settings` → `Plugins` → ⚙️ → `Install Plugin from Disk...`

On Windows use `gradlew.bat`.

## Tasks

| Task | Description |
|------|-------------|
| `test` | Unit tests and tests in a headless IDE |
| `buildPlugin` | Build the ZIP |
| `runIde` | Run PhpStorm with the plugin |
| `verifyPlugin` | Check compatibility with 2024.2, 2025.3 and 2026.3 |

`verifyPlugin` downloads the IDEs. To check an installed one instead:

```bash
./gradlew verifyPlugin -PverifyIde="$HOME/Applications/PhpStorm.app"
```

## No JDK installed

Use the one bundled with the IDE, for example on macOS:

```bash
export JAVA_HOME="$HOME/Applications/PhpStorm.app/Contents/jbr/Contents/Home"
```

## Release

1. Update `pluginVersion` in `gradle.properties` and the change notes in `plugin.xml`.
2. Merge to `master`, then build from it, so the published code is always in the repository.
3. Run `test` and `verifyPlugin`, install the ZIP and check `idea.log`.
4. Upload the ZIP to [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/29889-claudia).
