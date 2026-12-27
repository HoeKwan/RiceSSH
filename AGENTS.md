# RiceSSH Development Guide

## Overview

RiceSSH is a native Android SSH client built with Kotlin, Jetpack Compose, and Material 3.
The application ID is `com.rice.ssh`, with `minSdk = 26` and `targetSdk = 37`. Build settings
in `app/build.gradle.kts` are authoritative; see `README.md` for the project layout and build
commands.

## Scope

Read this guide before changing any of the following:

- Adding, refactoring, or removing Kotlin source files, resources, or dependencies
- Changing UI, security lock, terminal, sync, or transport behavior
- Changing database schemas, preferences, or persisted models
- Preparing a commit, build, or APK release

## Conventions

- All user-facing text must use string resources. `res/values/strings.xml` is the English
  default, and `res/values-zh-rCN/strings.xml` holds Simplified Chinese translations.
- Follow Material 3 patterns and keep UI text out of Kotlin source code.
- Place code by responsibility under `data`, `mosh`, `service`, `ssh`, `terminal`, or `ui`.
- The project is in active development and uses destructive database migration
  (`fallbackToDestructiveMigration`). When models change, update entities, mappers, and sync
  payloads together so there is a single source of truth.
- Keep the project compilable and remove code, resources, and configuration that are no longer
  used.
- Write comments and documentation in English. Use KDoc for public classes and non-obvious APIs,
  and reserve inline comments for rationale, invariants, or protocol details.
- Create one Git commit per completed change with a clear description.
- Keep `ricessh-signing.jks` local. It is excluded by `.gitignore` and must not be committed.

## Build and Verification

Run from the project root with `JAVA_HOME` and `ANDROID_HOME` configured:

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleRelease
```

Completion requires a successful build producing both debug and release APKs. Compilation is
the default verification step; run device tests only when explicitly requested by the user.

## License and Third Parties

- RiceSSH is licensed under the MIT License; see `LICENSE`.
- The Mosh protocol implementation is based on Termish; see `THIRD_PARTY_NOTICES.md`.