# AetherPanel

Premium OP-only administration dashboard for Paper 1.21.11.

## Requirements
- Paper 1.21.11
- Java 25
- No third-party plugin dependency

## Admin access
- `/aetherpanel` or `/apanel` opens the dashboard for OP players only.
- `/aetherpanel find <name>` searches online players.
- `/aetherpanel reload` reloads the configuration.
- Every protected GUI click re-checks OP status.
- `aetherpanel.admin` never bypasses the OP requirement.

## Player report intake
Player report submissions have a 30-second cooldown and the queue is capped at 200 open reports. Any player may submit a report with:
`/aetherpanel report <player> <reason>`

Only OP players can view and resolve reports in the admin panel.

## Included modules
- Player browser, profile, inventory and Ender Chest inspection
- Gamemode, flight, vanish, freeze and teleport controls
- Confirmed kick, temporary ban and permanent ban
- Active name-ban manager with unban action and paginated ban history
- Persistent player reports with open and resolved-history GUIs
- Loaded-world overview and per-world time, weather, difficulty and daylight-cycle controls
- Read-only plugin status and version overview
- Staff action analytics based on the persistent audit log
- Panel settings editor for maintenance, audit retention, temporary-ban duration and player page size
- TPS, memory, loaded chunk, entity, heap and uptime snapshots
- Persistent moderation audit log

## Safety boundaries
Plugin overview is intentionally read-only: unloading or hot-reloading arbitrary plugins can destabilize a live server. AetherPanel does not expose unsafe arbitrary plugin unload controls.

## Build
Run `gradle --no-daemon clean test build` with JDK 25.
GitHub Actions verifies the JAR structure and uploads `AetherPanel-1.1.2.jar`.
