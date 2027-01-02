package gg.valkyria.npc;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.world.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;

public final class ValkyriaNPC extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private File file;
    private YamlConfiguration data;
    private NamespacedKey marker;
    private final Map<String, Mannequin> natives = new HashMap<>();
    private final Map<UUID, Map<String, Long>> cooldowns = new HashMap<>();
    private CitizensBridge citizens;
    private boolean ready;

    @Override public void onEnable() {
        saveDefaultConfig();
        getConfig().options().copyDefaults(true);
        saveConfig();
        marker = new NamespacedKey(this, "managed_npc");
        file = new File(getDataFolder(), "managed-npcs.yml");
        try { loadData(); } catch (Exception e) {
            getLogger().severe("Cannot read managed-npcs.yml; preserving existing data: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this); return;
        }
        Objects.requireNonNull(getCommand("vnpc")).setExecutor(this);
        getCommand("vnpc").setTabCompleter(this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTask(this, () -> {
            hookCitizens();
            ready = true;
            refreshNatives();
            auditCitizens();
        });
    }

    @Override public void onDisable() {
        ready = false;
        if (citizens != null) citizens.close();
        clearNatives();
        cooldowns.clear();
    }

    private void loadData() throws Exception {
        YamlConfiguration loaded = new YamlConfiguration();
        if (file.exists()) loaded.load(file);
        if (!loaded.isConfigurationSection("npcs")) {
            if (loaded.contains("npcs")) throw new IOException("npcs is not a section");
            loaded.createSection("npcs");
        }
        data = loaded;
    }
    private void saveData() throws IOException {
        Path target = file.toPath();
        Path temp = Files.createTempFile(target.getParent(), "vnpc-", ".tmp");
        try {
            data.save(temp.toFile());
            try { Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temp); }
    }
    private ConfigurationSection entry(String id) { return data.getConfigurationSection("npcs." + id); }
    private Set<String> ids() {
        ConfigurationSection npcs = data.getConfigurationSection("npcs");
        return npcs == null ? Set.of() : new TreeSet<>(npcs.getKeys(false));
    }
    private boolean goodId(String id) { return id.matches("[a-z0-9_-]{1,40}"); }
    private boolean goodSkin(String name) { return name.matches("[A-Za-z0-9_]{1,16}"); }
    @SuppressWarnings("deprecation")
    private String color(String text) { return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text); }
    private void tell(CommandSender sender, String text) {
        sender.sendMessage(color(getConfig().getString("messages.prefix", "&5&lValkyria &8>> &r") + text));
    }
    private void storeLocation(ConfigurationSection s, Location l) {
        s.set("world", l.getWorld().getName()); s.set("x", l.getX()); s.set("y", l.getY()); s.set("z", l.getZ());
        s.set("yaw", (double) l.getYaw()); s.set("pitch", (double) l.getPitch());
    }
    private Location location(ConfigurationSection s) {
        World world = Bukkit.getWorld(s.getString("world", ""));
        if (world == null) return null;
        return new Location(world, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"),
            (float) s.getDouble("yaw"), (float) s.getDouble("pitch"));
    }
    private boolean nativeEntry(ConfigurationSection s) { return s != null && s.getString("provider", "").equals("native"); }
    private boolean citizenEntry(ConfigurationSection s) { return s != null && s.getString("provider", "").equals("citizens"); }

    private void hookCitizens() {
        if (citizens != null) citizens.close();
        citizens = null;
        Plugin p = Bukkit.getPluginManager().getPlugin("Citizens");
        if (!getConfig().getBoolean("integrations.citizens.enabled", true)) return;
        if (p == null || !p.isEnabled()) { getLogger().info("Citizens unavailable; native provider remains available."); return; }
        try { citizens = new CitizensBridge(p); getLogger().info("Citizens provider ready."); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            getLogger().warning("Citizens provider unavailable: " + e.getMessage());
        }
    }
    private boolean citizensReady() { return citizens != null && citizens.plugin.isEnabled(); }
    private String provider(String requested) {
        String mode = requested.toLowerCase(Locale.ROOT);
        if (mode.equals("auto")) return citizensReady() ? "citizens" : "native";
        if (mode.equals("native") || mode.equals("citizens")) return mode;
        throw new IllegalArgumentException("Provider must be auto, native or citizens.");
    }
    private void auditCitizens() {
        for (String id : ids()) {
            ConfigurationSection s = entry(id);
            if (!citizenEntry(s)) continue;
            if (!citizensReady()) { getLogger().warning("Citizens NPC " + id + " not managed while integration is unavailable."); continue; }
            try {
                if (citizens.lookup(s) == null) getLogger().warning("Citizens NPC " + id + " is missing; use /vnpc bind or repair the Citizens data. No duplicate will be created.");
            } catch (ReflectiveOperationException | RuntimeException e) {
                getLogger().warning("Failed to resolve Citizens NPC " + id + ": " + e.getMessage());
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void spawnNative(String id, ConfigurationSection s) {
        Location l = location(s);
        if (l == null || !l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) return;
        Mannequin old = natives.get(id);
        if (old != null && old.isValid()) return;
        try {
            Mannequin m = l.getWorld().spawn(l, Mannequin.class, entity -> {
                entity.getPersistentDataContainer().set(marker, PersistentDataType.STRING, id);
                entity.setPersistent(false);
                entity.setInvulnerable(true);
                entity.setGravity(false);
                entity.setImmovable(true);
                entity.setCollidable(false);
                entity.setCustomName(color(s.getString("name", id)));
                entity.setCustomNameVisible(true);
                entity.setDescription(null);
                String skin = s.getString("skin", "");
                if (goodSkin(skin)) entity.setProfile(ResolvableProfile.resolvableProfile(Bukkit.createProfile(skin)));
            });
            natives.put(id, m);
        } catch (RuntimeException | LinkageError e) { getLogger().warning("Could not spawn native NPC " + id + ": " + e.getMessage()); }
    }
    private void removeNative(String id) {
        Mannequin m = natives.remove(id);
        if (m != null && m.isValid()) m.remove();
    }
    private void clearNatives() {
        for (String id : new ArrayList<>(natives.keySet())) removeNative(id);
    }
    private void refreshNatives() {
        for (String id : ids()) if (nativeEntry(entry(id))) spawnNative(id, entry(id));
    }
    private void refreshNative(String id) { removeNative(id); if (nativeEntry(entry(id))) spawnNative(id, entry(id)); }
    @EventHandler public void chunkLoad(ChunkLoadEvent event) {
        if (!ready) return;
        Bukkit.getScheduler().runTask(this, () -> {
            if (!ready) return;
            for (String id : ids()) {
                ConfigurationSection s = entry(id);
                if (!nativeEntry(s)) continue;
                Location l = location(s);
                if (l != null && l.getWorld().equals(event.getWorld()) &&
                    (l.getBlockX() >> 4) == event.getChunk().getX() && (l.getBlockZ() >> 4) == event.getChunk().getZ()) spawnNative(id, s);
            }
        });
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void chunkUnload(ChunkUnloadEvent event) {
        for (String id : new ArrayList<>(natives.keySet())) {
            Mannequin m = natives.get(id);
            if (m != null && m.getWorld().equals(event.getWorld()) &&
                (m.getLocation().getBlockX() >> 4) == event.getChunk().getX() &&
                (m.getLocation().getBlockZ() >> 4) == event.getChunk().getZ()) removeNative(id);
        }
    }
    @EventHandler public void worldLoad(WorldLoadEvent event) {
        if (ready) Bukkit.getScheduler().runTask(this, this::refreshNatives);
    }
    @EventHandler public void damage(EntityDamageEvent event) {
        if (event.getEntity().getPersistentDataContainer().has(marker, PersistentDataType.STRING)) event.setCancelled(true);
    }
    @EventHandler public void nativeClick(PlayerInteractEntityEvent event) {
        String id = event.getRightClicked().getPersistentDataContainer().get(marker, PersistentDataType.STRING);
        if (id == null) return;
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND && nativeEntry(entry(id))) interact(event.getPlayer(), id);
    }
    @EventHandler public void quit(PlayerQuitEvent e) { cooldowns.remove(e.getPlayer().getUniqueId()); }

    // Main-thread API for optional Valkyria integrations. No Citizens types leak out.
    public List<String> getManagedNpcIds() { return ready ? List.copyOf(ids()) : List.of(); }
    public boolean hasManagedNpc(String id) { return ready && id != null && goodId(id) && entry(id) != null; }
    public Entity getManagedNpcEntity(String id) {
        if (!hasManagedNpc(id)) return null;
        ConfigurationSection s = entry(id);
        try {
            Entity entity = null;
            if (nativeEntry(s)) entity = natives.get(id);
            else if (citizenEntry(s) && citizensReady()) {
                Object npc = citizens.lookup(s);
                if (npc != null && Boolean.TRUE.equals(citizens.npcType.getMethod("isSpawned").invoke(npc))) {
                    Object raw = citizens.npcType.getMethod("getEntity").invoke(npc);
                    if (raw instanceof Entity e) entity = e;
                }
            }
            return entity != null && entity.isValid() ? entity : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { return null; }
    }
    public boolean canUseManagedNpc(Player player, String id) {
        if (!hasManagedNpc(id) || !player.isOnline() || !player.hasPermission("valkyria.npc.use")) return false;
        String permission = entry(id).getString("permission", "");
        return permission.isBlank() || player.hasPermission(permission);
    }

    private void interact(Player player, String id) {
        if (!ready || !player.isOnline()) return;
        ConfigurationSection s = entry(id);
        if (s == null) return;
        if (!player.hasPermission("valkyria.npc.use")) {
            tell(player, getConfig().getString("messages.no-permission", "&cNo permission.")); return;
        }
        String permission = s.getString("permission", "");
        if (!permission.isBlank() && !player.hasPermission(permission)) {
            tell(player, getConfig().getString("messages.no-permission", "&cNo permission.")); return;
        }
        long now = System.currentTimeMillis();
        Map<String, Long> clicks = cooldowns.computeIfAbsent(player.getUniqueId(), key -> new HashMap<>());
        long cooldown = Math.max(0, getConfig().getLong("click-cooldown-ms", 500));
        if (now - clicks.getOrDefault(id, 0L) < cooldown) return;
        clicks.put(id, now);
        // A next-tick action avoids running commands inside an entity interaction callback.
        Bukkit.getScheduler().runTask(this, () -> {
            if (!ready || !canUseManagedNpc(player, id) || entry(id) != s) return;
            Entity entity = getManagedNpcEntity(id);
            if (entity == null || entity.getWorld() != player.getWorld() || entity.getLocation().distanceSquared(player.getLocation()) > 64) return;
            ManagedNpcInteractEvent event = new ManagedNpcInteractEvent(id, player, entity);
            Bukkit.getPluginManager().callEvent(event);
            if (event.isHandled()) return;
            for (Map<?, ?> action : s.getMapList("actions")) {
                if (!player.isOnline()) break;
                Object raw = action.get("command"), executor = action.get("as");
                if (!(raw instanceof String command) || command.isBlank()) continue;
                String expanded = command.replace("{player}", player.getName()).replace("{uuid}", player.getUniqueId().toString());
                if (expanded.startsWith("/")) expanded = expanded.substring(1);
                try {
                    if ("console".equals(executor)) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), expanded);
                    else if ("player".equals(executor)) player.performCommand(expanded);
                } catch (RuntimeException e) { getLogger().warning("NPC " + id + " action failed: " + e.getMessage()); }
            }
        });
    }

    private final class CitizensBridge {
        final Plugin plugin;
        final Class<?> npcType, registryType, skinType;
        final Object registry;
        final Listener listener = new Listener() {};
        CitizensBridge(Plugin plugin) throws ReflectiveOperationException {
            this.plugin = plugin;
            ClassLoader cl = plugin.getClass().getClassLoader();
            Class<?> api = Class.forName("net.citizensnpcs.api.CitizensAPI", true, cl);
            npcType = Class.forName("net.citizensnpcs.api.npc.NPC", true, cl);
            registryType = Class.forName("net.citizensnpcs.api.npc.NPCRegistry", true, cl);
            skinType = Class.forName("net.citizensnpcs.trait.SkinTrait", true, cl);
            registry = Objects.requireNonNull(api.getMethod("getNPCRegistry").invoke(null), "Citizens registry not initialized");
            Class<? extends Event> event = Class.forName("net.citizensnpcs.api.event.NPCRightClickEvent", true, cl).asSubclass(Event.class);
            Method getNPC = event.getMethod("getNPC"), getClicker = event.getMethod("getClicker");
            Bukkit.getPluginManager().registerEvent(event, listener, EventPriority.NORMAL, (l, e) -> {
                try {
                    UUID uuid = uuid(getNPC.invoke(e));
                    for (String id : ids()) {
                        ConfigurationSection s = entry(id);
                        if (citizenEntry(s) && uuid.toString().equals(s.getString("citizens-uuid"))) {
                            interact((Player) getClicker.invoke(e), id); break;
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException ex) {
                    getLogger().warning("Citizens click handling failed: " + ex.getMessage());
                }
            }, ValkyriaNPC.this, true);
        }
        void close() { HandlerList.unregisterAll(listener); }
        Object lookup(ConfigurationSection s) throws ReflectiveOperationException {
            String uuid = s.getString("citizens-uuid", "");
            if (uuid.isBlank()) return null;
            return registryType.getMethod("getByUniqueId", UUID.class).invoke(registry, UUID.fromString(uuid));
        }
        Object byId(int id) throws ReflectiveOperationException { return registryType.getMethod("getById", int.class).invoke(registry, id); }
        UUID uuid(Object npc) throws ReflectiveOperationException { return (UUID) npcType.getMethod("getUniqueId").invoke(npc); }
        int id(Object npc) throws ReflectiveOperationException { return (int) npcType.getMethod("getId").invoke(npc); }
        String name(Object npc) throws ReflectiveOperationException { return (String) npcType.getMethod("getName").invoke(npc); }
        void save() throws ReflectiveOperationException { registryType.getMethod("saveToStore").invoke(registry); }
        void destroy(Object npc) throws ReflectiveOperationException {
            registryType.getMethod("deregister", npcType).invoke(registry, npc); save();
        }
        Object create(String name, Location location) throws ReflectiveOperationException {
            Object npc = registryType.getMethod("createNPC", EntityType.class, String.class).invoke(registry, EntityType.PLAYER, color(name));
            try {
                npcType.getMethod("setProtected", boolean.class).invoke(npc, true);
                if (!Boolean.TRUE.equals(npcType.getMethod("spawn", Location.class).invoke(npc, location)))
                    throw new IllegalStateException("Citizens could not spawn the NPC.");
                save();
                return npc;
            } catch (ReflectiveOperationException | RuntimeException e) {
                try { destroy(npc); } catch (ReflectiveOperationException | RuntimeException ignored) {}
                throw e;
            }
        }
        void rename(Object npc, String name) throws ReflectiveOperationException {
            npcType.getMethod("setName", String.class).invoke(npc, color(name)); save();
        }
        void skin(Object npc, String name) throws ReflectiveOperationException {
            Object trait = npcType.getMethod("getOrAddTrait", Class.class).invoke(npc, skinType);
            skinType.getMethod("setSkinName", String.class).invoke(trait, name); save();
        }
        void move(Object npc, Location location) throws ReflectiveOperationException {
            if (Boolean.TRUE.equals(npcType.getMethod("isSpawned").invoke(npc)))
                npcType.getMethod("teleport", Location.class, PlayerTeleportEvent.TeleportCause.class).invoke(npc, location, PlayerTeleportEvent.TeleportCause.PLUGIN);
            else if (!Boolean.TRUE.equals(npcType.getMethod("spawn", Location.class).invoke(npc, location)))
                throw new IllegalStateException("Citizens could not spawn at that position.");
            save();
        }
    }

    private Object requireCitizen(ConfigurationSection s) throws ReflectiveOperationException {
        if (!citizensReady()) throw new IllegalStateException("Citizens integration is unavailable.");
        Object npc = citizens.lookup(s);
        if (npc == null) throw new IllegalStateException("Linked Citizens NPC is missing.");
        return npc;
    }
    private void ensureUniqueBinding(UUID uuid) {
        for (String id : ids()) if (uuid.toString().equals(entry(id).getString("citizens-uuid")))
            throw new IllegalArgumentException("Citizens NPC already bound as " + id);
    }
    private String join(String[] args, int from) { return String.join(" ", Arrays.copyOfRange(args, from, args.length)); }
    private void help(CommandSender sender) {
        tell(sender, "&e/vnpc create <id> [name] &7| /vnpc createwith <native|citizens> <id> [name]");
        tell(sender, "&e/vnpc bind <id> <Citizens ID> &7| /vnpc list &7| /vnpc info <id>");
        tell(sender, "&e/vnpc move <id> &7| /vnpc rename <id> <name> &7| /mnpc set <id> <username>");
        tell(sender, "&e/vnpc action <id> add <player|console> <command> &7| /vnpc action <id> clear");
        tell(sender, "&e/mnpc convert <id> citizens &7| migrate an owned native NPC");
        tell(sender, "&e/vnpc permission <id> <permission|none> &7| /vnpc remove <id> &7| /vnpc reload");
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("valkyria.npc.admin")) { tell(sender, "&cNo permission."); return true; }
        if (!ready) { tell(sender, "&cNPC provider is not ready."); return true; }
        try {
            if (args.length == 0 || args[0].equalsIgnoreCase("help")) { help(sender); return true; }
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("reload") && args.length == 1) {
                loadData(); reloadConfig(); getConfig().options().copyDefaults(true); saveConfig();
                hookCitizens(); clearNatives(); refreshNatives(); auditCitizens();
                tell(sender, "&aReloaded."); return true;
            }
            if (sub.equals("list")) {
                if (ids().isEmpty()) tell(sender, "&7No managed NPCs.");
                for (String id : ids()) tell(sender, "&e" + id + " &7(" + entry(id).getString("provider") + ")");
                return true;
            }
            if (sub.equals("create") || sub.equals("createwith")) {
                if (!(sender instanceof Player p)) throw new IllegalArgumentException("Stand at the NPC location in-game.");
                int index = sub.equals("createwith") ? 2 : 1;
                if (args.length <= index) { help(sender); return true; }
                String selected = provider(index == 2 ? args[1] : getConfig().getString("npc-provider", "auto"));
                String id = args[index].toLowerCase(Locale.ROOT);
                if (!goodId(id) || entry(id) != null) throw new IllegalArgumentException("Invalid or existing NPC ID.");
                String name = args.length > index + 1 ? join(args, index + 1) : id;
                if (name.length() > 80) throw new IllegalArgumentException("Name is too long.");
                if (selected.equals("citizens") && !citizensReady()) throw new IllegalStateException("Citizens provider is unavailable; use native or auto.");
                Object created = selected.equals("citizens") ? citizens.create(name, p.getLocation()) : null;
                try {
                    ConfigurationSection s = data.createSection("npcs." + id);
                    s.set("provider", selected); s.set("name", name); s.set("owned", true);
                    storeLocation(s, p.getLocation());
                    if (created != null) {
                        s.set("citizens-uuid", citizens.uuid(created).toString());
                        s.set("citizens-id", citizens.id(created));
                    }
                    saveData();
                } catch (Exception e) {
                    data.set("npcs." + id, null);
                    if (created != null) try { citizens.destroy(created); } catch (Exception ignored) {}
                    throw e;
                }
                if (selected.equals("native")) spawnNative(id, entry(id));
                tell(sender, "&aCreated " + id + " using " + selected + (created == null ? "." : " (Citizens ID " + citizens.id(created) + ")."));
                return true;
            }
            if (args.length < 2) { help(sender); return true; }
            String id = args[1].toLowerCase(Locale.ROOT);
            if (!goodId(id)) throw new IllegalArgumentException("Invalid NPC ID.");
            ConfigurationSection s = entry(id);
            if (sub.equals("bind") && args.length == 3) {
                if (!citizensReady()) throw new IllegalStateException("Citizens integration is unavailable.");
                if (s != null) throw new IllegalArgumentException("NPC ID already exists; choose a new one.");
                Object npc = citizens.byId(Integer.parseInt(args[2]));
                if (npc == null) throw new IllegalArgumentException("Citizens NPC not found.");
                ensureUniqueBinding(citizens.uuid(npc));
                s = data.createSection("npcs." + id);
                s.set("provider", "citizens"); s.set("name", citizens.name(npc)); s.set("owned", false);
                s.set("citizens-uuid", citizens.uuid(npc).toString()); s.set("citizens-id", citizens.id(npc));
                saveData(); tell(sender, "&aBound external Citizens NPC. Removing this binding will not delete it."); return true;
            }
            if (s == null) throw new IllegalArgumentException("Unknown NPC: " + id);
            if (sub.equals("info")) {
                tell(sender, "&e" + id + " &7provider=" + s.getString("provider") + ", owned=" + s.getBoolean("owned") + ", actions=" + s.getMapList("actions").size());
                if (citizenEntry(s)) tell(sender, "&7Citizens ID: " + s.getInt("citizens-id", -1));
                return true;
            }
            if (sub.equals("action") && args.length >= 3) {
                List<Map<?, ?>> actions = new ArrayList<>(s.getMapList("actions"));
                if (args[2].equalsIgnoreCase("clear") && args.length == 3) actions.clear();
                else if (args[2].equalsIgnoreCase("add") && args.length >= 5) {
                    String as = args[3].toLowerCase(Locale.ROOT);
                    if (!as.equals("player") && !as.equals("console")) throw new IllegalArgumentException("Action executor must be player or console.");
                    actions.add(Map.of("as", as, "command", join(args, 4)));
                } else { help(sender); return true; }
                s.set("actions", actions); saveData(); tell(sender, "&aActions saved."); return true;
            }
            if (sub.equals("permission") && args.length == 3) {
                s.set("permission", args[2].equalsIgnoreCase("none") ? null : args[2]); saveData(); tell(sender, "&aPermission saved."); return true;
            }
            if (sub.equals("remove") && args.length == 2) {
                if (citizenEntry(s) && s.getBoolean("owned")) citizens.destroy(requireCitizen(s));
                removeNative(id); data.set("npcs." + id, null); saveData(); tell(sender, "&aRemoved " + id + "."); return true;
            }
            if (!s.getBoolean("owned")) throw new IllegalArgumentException("External NPC: use Citizens to change its appearance/location. Valkyria manages its actions only.");
            if (sub.equals("convert") && args.length == 3 && args[2].equalsIgnoreCase("citizens")) {
                if (!nativeEntry(s)) throw new IllegalArgumentException("Only an owned native NPC can be converted.");
                if (!citizensReady()) throw new IllegalStateException("Citizens integration is unavailable.");
                Location at = location(s);
                if (at == null || !at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4))
                    throw new IllegalStateException("Load the NPC chunk first.");
                Object created = citizens.create(s.getString("name", id), at);
                try {
                    String skin = s.getString("skin", "");
                    if (goodSkin(skin)) citizens.skin(created, skin);
                    s.set("provider", "citizens"); s.set("citizens-uuid", citizens.uuid(created).toString());
                    s.set("citizens-id", citizens.id(created)); saveData();
                } catch (Exception e) {
                    s.set("provider", "native"); s.set("citizens-uuid", null); s.set("citizens-id", null);
                    try { citizens.destroy(created); } catch (Exception cleanup) { getLogger().severe("Conversion rollback could not remove Citizens NPC: " + cleanup); }
                    throw e;
                }
                removeNative(id); tell(sender, "&aConverted " + id + " to Citizens; actions and ID preserved."); return true;
            }
            if (sub.equals("move") && args.length == 2 && sender instanceof Player p) {
                if (citizenEntry(s)) citizens.move(requireCitizen(s), p.getLocation());
                storeLocation(s, p.getLocation()); saveData(); refreshNative(id); tell(sender, "&aMoved."); return true;
            }
            if (sub.equals("rename") && args.length >= 3) {
                String name = join(args, 2);
                if (name.length() > 80) throw new IllegalArgumentException("Name is too long.");
                if (citizenEntry(s)) citizens.rename(requireCitizen(s), name);
                s.set("name", name); saveData(); refreshNative(id); tell(sender, "&aRenamed."); return true;
            }
            if ((sub.equals("skin") || sub.equals("set")) && args.length == 3 && goodSkin(args[2])) {
                if (citizenEntry(s)) citizens.skin(requireCitizen(s), args[2]);
                s.set("skin", args[2]); saveData(); refreshNative(id); tell(sender, "&aSkin requested and saved for " + id + "."); return true;
            }
            help(sender);
        } catch (Exception | LinkageError e) {
            getLogger().warning("NPC command failed: " + e);
            tell(sender, "&c" + (e.getMessage() == null ? "Operation failed; check console." : e.getMessage()));
        }
        return true;
    }
    @Override public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (!sender.hasPermission("valkyria.npc.admin")) return List.of();
        Collection<String> candidates = List.of();
        if (args.length == 1) candidates = List.of("help", "create", "createwith", "bind", "list", "info", "move", "rename", "skin", "set", "convert", "action", "permission", "remove", "reload");
        else if (args.length == 2 && args[0].equalsIgnoreCase("createwith")) candidates = List.of("native", "citizens", "auto");
        else if (args.length == 2 && Set.of("info", "move", "rename", "skin", "set", "convert", "action", "permission", "remove").contains(args[0].toLowerCase(Locale.ROOT))) candidates = ids();
        else if (args.length == 3 && args[0].equalsIgnoreCase("convert")) candidates = List.of("citizens");
        else if (args.length == 3 && (args[0].equalsIgnoreCase("set") || args[0].equalsIgnoreCase("skin"))) candidates = Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        else if (args.length == 3 && args[0].equalsIgnoreCase("action")) candidates = List.of("add", "clear");
        else if (args.length == 4 && args[0].equalsIgnoreCase("action") && args[2].equalsIgnoreCase("add")) candidates = List.of("player", "console");
        String partial = args[args.length - 1].toLowerCase(Locale.ROOT);
        return candidates.stream().filter(x -> x.toLowerCase(Locale.ROOT).startsWith(partial)).toList();
    }
}
