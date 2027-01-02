# Valkyria-NPC

**Version 2.1.0 - Citizens-backed management**

[Download Valkyria-NPC-2.1.0.jar](https://github.com/fives8738-droid/Valkyria-NPC/releases/download/v2.1.0/Valkyria-NPC-2.1.0.jar) | [Direct committed JAR](https://github.com/fives8738-droid/Valkyria-NPC/blob/main/dist/Valkyria-NPC-2.1.0.jar?raw=true) | [Releases](https://github.com/fives8738-droid/Valkyria-NPC/releases) | [Builds](https://github.com/fives8738-droid/Valkyria-NPC/actions)

Standalone Paper NPC management with optional Citizens integration. Built against Paper 1.21.11 API / Java 21; runtime and Citizens compatibility with 26.3 must be verified. This is a fresh implementation, not a verified recreation of the legacy ValkyriaNPC JAR or its saved-data format. Back up the original JAR and plugin folder before installing. Do not run both JARs simultaneously.

## Install

Install on a Paper backend, not Velocity. Citizens is optional and must match the server version if installed. Restart to create `plugins/ValkyriaNPC/config.yml` and use `/vnpc` to manage NPCs. The new plugin stores its own entries in `managed-npcs.yml`; it does not import or overwrite legacy NPC data files. Existing Citizens NPCs can be bound explicitly.

```yaml
integrations:
  citizens:
    enabled: true
npc-provider: auto
click-cooldown-ms: 500
```

- `auto`: new NPCs use Citizens when available, otherwise native Paper mannequins.
- `native`: new NPCs use Paper mannequins even when Citizens is installed.
- `citizens`: new NPCs require Citizens.
- Existing records retain their original provider. Use /mnpc convert <id> citizens to migrate an owned native NPC explicitly, retaining its name, skin, permission, actions and ID. No automatic provider conversion or duplicate NPC creation. If Citizens is unavailable or disabled, native NPCs still work; existing Citizens NPCs are not managed by ValkyriaNPC until integration is restored.
- Native NPCs are immovable, invulnerable, nonpersistent mannequins reconstructed from the plugin's YAML in loaded chunks. Java server/client versions must support mannequins.
- Managed Citizens NPCs are real Citizens NPCs in its global registry, tracked by UUID. Citizens persists the entities; Valkyria stores actions and bindings. If a Citizens record is missing it is reported, not silently recreated.
- NPC names and messages support legacy `&` color codes.

## Commands

Use `/mnpc`, `/vnpc` or `/valkyrianpc`; Citizens keeps its own `/npc` command.

| Command | Description |
| --- | --- |
| `/vnpc create <id> [display name]` | Create at your current location with the configured provider |
| `/vnpc createwith <native\|citizens> <id> [display name]` | Explicit provider |
| `/vnpc bind <id> <Citizens numeric ID>` | Bind an existing Citizens NPC without owning/deleting it |
| `/vnpc list` | List managed NPCs |
| `/vnpc info <id>` | Show provider, ownership, Citizens ID and action count |
| `/vnpc move <id>` | Move an owned NPC to your location |
| `/vnpc rename <id> <name>` | Rename an owned NPC |
| `/mnpc set <id> <Minecraft username>` (alias: skin) | Apply player skin to an owned NPC |
| `/vnpc action <id> add <player\|console> <command>` | Run command on right-click |
| `/vnpc action <id> clear` | Clear actions |
| `/vnpc permission <id> <permission\|none>` | Optional individual interaction permission |
| `/vnpc remove <id>` | Remove an owned NPC, or unbind an external NPC |
| `/vnpc reload` | Reload data, config and integrations |

IDs accept lowercase letters, numbers, dashes and underscores. Player actions use the player's existing permissions. Console actions are privileged and must only be configured by trusted admins. Both support `{player}` and `{uuid}` placeholders. Right-clicks are rate-limited by configured cooldown. External Citizens bindings only manage click actions; appearance and location remain under Citizens control.

## Example: Hub Factions NPC

```text
/vnpc createwith citizens factions &c&lFactions
/vnpc skin factions Notch
/vnpc info factions
```

If Valkyria-ServerSelector is installed, use its Citizens ID from `/vnpc info factions`:

```text
/vss bindnpc factions <Citizens ID>
```

Do **not** also add a transfer action to the same NPC: one click should request only one transfer.

Alternatively, when using a native NPC, configure a player action using ServerSelector's direct command:

```text
/vnpc action factions add player valkyriaserverselector:factions
```

For an existing Citizens NPC, `/vnpc bind factions <Citizens ID>` allows Valkyria to manage additional click actions without owning it. If all you need is ServerSelector's direct transfer, binding directly with `/vss bindnpc` is sufficient.

## Permissions

| Permission | Default |
| --- | --- |
| `valkyria.npc.admin` | OP |
| `valkyria.npc.use` | Everyone |

## Build and verify

```bash
mvn clean package
```

The JAR is in `target/Valkyria-NPC-2.1.0.jar`. GitHub Actions publishes a versioned JAR release after successful main builds.

Runtime testing checklist:
- Create a native NPC without Citizens, reload, restart, unload/reload the chunk: exactly one NPC and skin/name preserved.
- Test click actions, permission and cooldown, and remove/move behavior.
- Install Citizens, create an owned NPC, confirm numeric ID works with ServerSelector, restart and verify no duplicates.
- Bind and unbind an existing Citizens NPC; ensure unbinding never deletes it.
- Toggle Citizens off and confirm native functionality continues.
- Test on Paper 26.3 with the intended Citizens build before rolling out.


## Valkyria merchant integration (2.1.0)
Create and manage an NPC using Valkyria commands; Citizens is only the rendering provider when available:
```text
/mnpc create clwarzone_dealer &4&lWarzone Dealer
/mnpc set clwarzone_dealer FiveS_OCE
/warzonedealer setnpc clwarzone_dealer
```
No Citizens commands or numeric IDs needed. Dealer 0.2.0 uses the live entity and handles right-click through the managed NPC event, including native NPCs. A handled click suppresses generic command actions; the Dealer's own permission, territory, distance and combat checks still apply. Existing native records can be explicitly converted with /mnpc convert <id> citizens. The existing Citizens registry and data ownership remain unchanged.
