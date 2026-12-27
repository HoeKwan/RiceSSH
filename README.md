# RiceSSH

RiceSSH is a modern Android SSH client built with Kotlin, Jetpack Compose, and Material 3.
It targets Android 17 conventions and provides terminal connections, session management,
secure storage, and encrypted synchronization.

## Features

- SSH, Mosh, Telnet, and local shell connections
- Persistent background sessions, terminal emulation, configurable key bars, and themes
- Identity, SSH key, and known-host management
- Local and remote port forwarding plus a SOCKS5 proxy
- Reusable snippets, connection groups, and quick connect
- In-app PIN or pattern lock with biometric unlock and configurable lock timeout
- End-to-end encrypted WebDAV sync
- English and Simplified Chinese UI resources

## Requirements

- Android 8.0 (API 26) or later
- JDK 17 or later
- Android SDK Platform 37 with matching build tools and platform tools
- Gradle Wrapper included in the repository

## Build

Set `JAVA_HOME` and `ANDROID_HOME` (or `ANDROID_SDK_ROOT`), then run from the project root:

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:assembleRelease
```

Build outputs:

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`

Debug and release builds share the local `ricessh-signing.jks` keystore. The keystore is
excluded by `.gitignore` and must never be committed or uploaded.

## Project structure

```text
app/src/main/java/com/rice/ssh/
├── data/          # Models, preferences, repositories, database, and sync
├── mosh/          # Mosh protocol implementation
├── service/       # Notifications and session service
├── ssh/           # Transports, session management, and port forwarding
├── terminal/      # Terminal emulation, themes, keys, and view
└── ui/            # Compose screens and shared components
```

## Documentation

- Development conventions and agent guidance: [AGENTS.md](AGENTS.md)
- Third-party notices: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)

## License

Licensed under the [MIT License](LICENSE).