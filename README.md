# AetherPanel

AetherPanel is a premium, OP-only administration dashboard for Paper servers.

## Target
- Minecraft / Paper: 1.21.11
- Java: 25
- Build: Gradle
- Artifact: `AetherPanel-1.0.0.jar`

## Features
- OP-gated dashboard with a permission check on every protected menu interaction
- Live overview: online players, uptime, TPS and memory
- Online player browser with profile actions
- Player inventory and Ender Chest viewers
- Gamemode, flight, vanish, freeze/unfreeze and teleport controls
- Kick and temporary/permanent ban controls
- Server controls for weather, time, difficulty and maintenance mode
- Performance view and persistent moderation audit log
- Configurable messages, titles and limits

## Commands
- `/aetherpanel` — open dashboard
- `/apanel` — alias

The command and all GUI actions require the player to be OP. The `aetherpanel.admin`
permission alone never grants access.

## Build
Run `gradle clean test build` with JDK 25. GitHub Actions builds and uploads the
plugin JAR automatically on push or manual workflow dispatch.

## Install
Place the generated JAR in the server's `plugins` directory and restart the server.
Review `plugins/AetherPanel/config.yml` before enabling maintenance mode.
