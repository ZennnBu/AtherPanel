# AetherPanel security model

- The dashboard command requires the player to be OP.
- Every click inside a protected AetherPanel menu re-checks OP status.
- GUI clicks and drags are cancelled so menu controls cannot move items.
- Kick and ban actions require a separate confirmation screen.
- Staff actions are written to `plugins/AetherPanel/audit.yml`.
- The `aetherpanel.admin` permission does not bypass the OP requirement.
