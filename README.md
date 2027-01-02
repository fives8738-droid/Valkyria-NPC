# Valkyria-NPC 2.2.0 - original editor restored

[**Download Valkyria-NPC-2.2.0.jar**](https://github.com/fives8738-droid/Valkyria-NPC/blob/main/dist/Valkyria-NPC-2.2.0.jar?raw=true) | [Release](https://github.com/fives8738-droid/Valkyria-NPC/releases/tag/v2.2.0)

[**Emergency rollback: exact original ValkyriaNPC 0.1.8 JAR**](https://github.com/fives8738-droid/Valkyria-NPC/blob/main/dist/ValkyriaNPC_1.21.11-26.3-original-0.1.8.jar?raw=true)

The previous 2.0/2.1 rebuild did not preserve the original GUI or read its existing data. Do not install those builds. This release embeds the untouched original 0.1.8 classes, with a small additive adapter. All 21 original class files were verified byte-for-byte against the original JAR. The original `npcs.yml`, `placed.yml`, GUI, permissions, PDC keys, placement and command actions remain authoritative.

## Recovery / installation
1. Stop the backend. Back up the world, Citizens data, and the entire `plugins/ValkyriaNPC` folder. Do not delete anything inside it.
2. Remove the newer NPC JAR, not its data folder. Install **only one** NPC JAR. For immediate troubleshooting use the untouched original rollback JAR; for named Dealer linking and optional skin rendering use 2.2.0.
3. Restart and check `/mnpc` opens the original editor, and old NPCs can be clicked. The original restore runs shortly after startup.
4. If data was actually deleted, recover `npcs.yml` and `placed.yml` from your own server backup. The newer `managed-npcs.yml` is not the original format, and will not be deleted or silently imported. 2.2.0 creates a backup of existing data files before starting the original service.

## Citizens is optional presentation only
Default configuration: `integrations.citizens.enabled: true`. If missing, Citizens is optional and ordinary NPCs continue to use the original villager implementation. A skin is only requested for a definition you explicitly choose:

```text
/mnpc
/mnpc place clwarzone_dealer
/mnpc set clwarzone_dealer FiveS_OCE
/warzonedealer setnpc clwarzone_dealer
```

Use the original editor to create the definition before placing. Skip placement if already placed. Set only changes the separate skins.yml file. Use /mnpc set clwarzone_dealer none to restore the normal villager appearance. No provider conversion, no Citizens command, no persistent Citizens registry entries. A temporary player display uses Citizens' in-memory registry, and right-clicks forward to the original NPC. The actual legacy villager is never deleted or permanently made invisible. If the skin display is unavailable, the villager remains visible and usable. Citizens skin downloads are asynchronous; runtime compatibility must be verified.

## Commands and integrations
- /mnpc opens the original GUI; /mnpc place, remove, delete, reload remain original commands.
- /mnpc set <NPC> <username|none> selects/resets the skin for all placements of the named definition (miranpc.admin).
- Warzone Dealer 0.2.0 can link by name exactly as before. For a merchant use a definition with exactly one placement. Multiple placements deliberately fail closed instead of choosing an arbitrary NPC. Merchant click routes to its original anchor even when skinned; ordinary actions run through the original listener. Direct numeric Citizens links in Dealer are unchanged.
- No new resource pack required.

## Build
The original JAR is a binary dependency because its original source is unavailable. Maven copies the unmodified class files into the new JAR and compiles the adapter against them. Java 21 bytecode. Local compile and isolated Paper 26.3 startup checked: eight copied legacy placements were restored in a fresh world, with original definitions and placement metadata preserved. Citizens installation and actual player GUI/click testing still need verification. New implementation is limited to the three adapter source files; the original classes are kept intact. The abandoned rebuild source is excluded from compilation and is not the entrypoint.

Verify with `mvn -B clean package`. The JAR is in target/Valkyria-NPC-2.2.0.jar.

### Test order
Original GUI and existing clicks with Citizens off; enable Citizens; set one disposable NPC skin; click it; remove skin; use the existing original placement commands; restart and inspect for duplicate entities; verify named Dealer link, permissions, combat and territory restrictions.
