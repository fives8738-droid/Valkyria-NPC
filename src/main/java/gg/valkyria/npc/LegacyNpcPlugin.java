package gg.valkyria.npc;

import com.mira.npc.MiraNPCPlugin;
import com.mira.npc.model.NpcDefinition;
import com.mira.npc.service.NpcService;
import com.mira.npc.listener.NpcInteractionListener;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;

/**
 * Additive adapter over the exact legacy NPC implementation.
 * GUI, definitions, placement, protection, and ordinary commands are legacy code.
 */
public final class LegacyNpcPlugin extends MiraNPCPlugin implements Listener {
    private NpcService service;
    private Field placedField;
    private NpcInteractionListener legacyListener;
    private CommandExecutor legacyCommand;
    private TabCompleter legacyTabs;
    private final Map<String,String> skins=new HashMap<>();
    private boolean skinDataValid=true;
    private CitizensRenderers renderers;
    private BukkitTask task;
    private boolean warned;
    private static final NamespacedKey INSTANCE=Objects.requireNonNull(NamespacedKey.fromString("miranpc:instance_id"));

    @Override public void onEnable(){
        try{backupAndRecoverMissingLegacy();}catch(IOException e){
            getLogger().severe("Cannot safely prepare legacy NPC data: "+e);Bukkit.getPluginManager().disablePlugin(this);return;
        }
        super.onEnable();
        try{
            Field field=MiraNPCPlugin.class.getDeclaredField("npcService");field.setAccessible(true);
            service=(NpcService)field.get(this);
            placedField=NpcService.class.getDeclaredField("placedYaml");placedField.setAccessible(true);
            for(var registered:HandlerList.getRegisteredListeners(this)){
                if(registered.getListener() instanceof NpcInteractionListener listener){legacyListener=listener;break;}
            }
            if(legacyListener==null)throw new IllegalStateException("Original interaction listener missing");
            PluginCommand command=Objects.requireNonNull(getCommand("valkyrianpc"));
            legacyCommand=command.getExecutor();legacyTabs=command.getTabCompleter();
            // Register replacement right-click forwarding ONLY. All old protections,
            // GUI event handling and left-click behavior stay registered.
            Bukkit.getPluginManager().registerEvents(this,this);
            PlayerInteractEntityEvent.getHandlerList().unregister(legacyListener);
            command.setExecutor(this::command);command.setTabCompleter(this::tabs);
            loadSkins();
            task=Bukkit.getScheduler().runTaskTimer(this,this::tick,45,20);
        }catch(Exception|LinkageError e){getLogger().severe("Optional NPC adapter could not start; original NPC manager remains active: "+e);}
    }
    @Override public void onDisable(){
        if(task!=null)task.cancel();
        if(renderers!=null){renderers.close();renderers=null;}
    }
    private void backupAndRecoverMissingLegacy() throws IOException{
        Path base=getDataFolder().toPath();Files.createDirectories(base);
        Path previous=base.resolveSibling("MiraNPC");
        for(String file:List.of("config.yml","npcs.yml","placed.yml")){
            Path src=previous.resolve(file),dest=base.resolve(file);
            if(!Files.exists(dest)&&Files.isRegularFile(src,LinkOption.NOFOLLOW_LINKS)&&!Files.isSymbolicLink(previous))Files.copy(src,dest);
        }
        Path backup=base.resolve("backup-before-2.2.0");Files.createDirectories(backup);
        for(String file:List.of("config.yml","npcs.yml","placed.yml","managed-npcs.yml","skins.yml")){
            Path src=base.resolve(file),dest=backup.resolve(file);
            if(Files.isRegularFile(src,LinkOption.NOFOLLOW_LINKS)&&!Files.exists(dest))Files.copy(src,dest);
        }
    }
    private void loadSkins(){
        try{
            YamlConfiguration y=new YamlConfiguration();File file=new File(getDataFolder(),"skins.yml");
            if(file.exists())y.load(file);
            Map<String,String> safe=new HashMap<>();
            ConfigurationSection section=y.getConfigurationSection("skins");
            if(y.contains("skins")&&section==null)throw new IOException("Invalid skins section");
            if(section!=null)for(String id:section.getKeys(false)){
                String name=section.getString(id,"");if(!name.matches("[A-Za-z0-9_]{1,16}"))throw new IOException("Invalid skin for "+id);
                safe.put(id,name);
            }
            skins.clear();skins.putAll(safe);skinDataValid=true;
        }catch(Exception e){skinDataValid=false;getLogger().warning("Skin config ignored, original villagers kept: "+e);}
    }
    private void saveSkins() throws IOException{
        YamlConfiguration y=new YamlConfiguration();y.createSection("skins",new TreeMap<>(skins));
        Path target=getDataFolder().toPath().resolve("skins.yml"),temp=Files.createTempFile(getDataFolder().toPath(),"skins-",".tmp");
        try{y.save(temp.toFile());Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        finally{Files.deleteIfExists(temp);}
    }
    private boolean command(CommandSender sender,Command command,String label,String[] args){
        if(args.length>0&&(args[0].equalsIgnoreCase("set")||args[0].equalsIgnoreCase("skin"))){
            if(!sender.hasPermission("miranpc.admin")){sender.sendMessage("No permission.");return true;}
            if(args.length!=3){sender.sendMessage("Usage: /mnpc set <NPC> <Minecraft username|none>");return true;}
            String id=args[1].toLowerCase(Locale.ROOT),skin=args[2];
            if(!hasManagedNpc(id)){sender.sendMessage("Unknown NPC: "+id);return true;}
            if(!skinDataValid){sender.sendMessage("Skin data could not be loaded. Fix skins.yml before making changes.");return true;}
            if(!skin.equalsIgnoreCase("none")&&!skin.matches("[A-Za-z0-9_]{1,16}")){sender.sendMessage("Invalid Minecraft username.");return true;}
            String old=skins.get(id);
            if(skin.equalsIgnoreCase("none"))skins.remove(id);else skins.put(id,skin);
            try{saveSkins();}catch(IOException e){if(old==null)skins.remove(id);else skins.put(id,old);sender.sendMessage("Skin could not be saved; old setting preserved.");getLogger().warning(e.toString());return true;}
            sender.sendMessage("Skin setting saved for "+id+". Original NPC and placements preserved.");
            return true;
        }
        if(args.length==1&&args[0].equalsIgnoreCase("reload")&&sender.hasPermission("miranpc.admin")){
            reloadConfig();loadSkins();warned=false;
        }
        return legacyCommand.onCommand(sender,command,label,args);
    }
    private List<String> tabs(CommandSender sender,Command command,String label,String[] args){
        if(!sender.hasPermission("miranpc.admin"))return List.of();
        if(args.length==2&&(args[0].equalsIgnoreCase("set")||args[0].equalsIgnoreCase("skin")))return getManagedNpcIds().stream().filter(x->x.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        if(args.length==3&&(args[0].equalsIgnoreCase("set")||args[0].equalsIgnoreCase("skin"))){
            List<String> names=new ArrayList<>();names.add("none");for(Player p:Bukkit.getOnlinePlayers())names.add(p.getName());
            return names.stream().filter(x->x.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
        }
        List<String> result=new ArrayList<>();if(legacyTabs!=null){List<String> old=legacyTabs.onTabComplete(sender,command,label,args);if(old!=null)result.addAll(old);}
        if(args.length==1&&"set".startsWith(args[0].toLowerCase(Locale.ROOT)))result.add("set");return result;
    }

    // Shared named-NPC interface used by Warzone Dealer 0.2.0.
    public List<String> getManagedNpcIds(){return service==null?List.of():service.definitions().stream().map(NpcDefinition::id).sorted().toList();}
    public boolean hasManagedNpc(String id){return service!=null&&id!=null&&service.definition(id).isPresent();}
    public boolean canUseManagedNpc(Player player,String id){return player!=null&&player.isOnline()&&hasManagedNpc(id);}
    private ConfigurationSection placements(){
        if(service==null||placedField==null)return null;
        try{return ((YamlConfiguration)placedField.get(service)).getConfigurationSection("instances");}
        catch(Exception e){return null;}
    }
    private Villager live(ConfigurationSection s,String instance){
        if(s==null)return null;
        try{
            Entity entity=Bukkit.getEntity(UUID.fromString(s.getString("entity","")));
            if(entity instanceof Villager v&&matches(v,s,instance))return v;
        }catch(IllegalArgumentException ignored){}
        World world=Bukkit.getWorld(s.getString("world",""));
        int x=((int)Math.floor(s.getDouble("x")))>>4,z=((int)Math.floor(s.getDouble("z")))>>4;
        if(world!=null&&world.isChunkLoaded(x,z))for(Entity entity:world.getChunkAt(x,z).getEntities())
            if(entity instanceof Villager v&&matches(v,s,instance))return v;
        return null;
    }
    private boolean matches(Villager v,ConfigurationSection s,String instance){
        return v.isValid()&&service.isNpc(v)&&instance.equals(v.getPersistentDataContainer().get(INSTANCE,PersistentDataType.STRING))
            &&service.definition(v).map(NpcDefinition::id).filter(s.getString("npc","")::equals).isPresent();
    }
    public Entity getManagedNpcEntity(String id){
        if(!hasManagedNpc(id))return null;
        ConfigurationSection entries=placements();if(entries==null)return null;
        Villager found=null;int count=0;
        for(String instance:entries.getKeys(false)){
            ConfigurationSection s=entries.getConfigurationSection(instance);
            if(s==null||!id.equals(s.getString("npc")))continue;
            if(++count>1)return null; // never silently choose between multiple physical locations
            found=live(s,instance);
        }
        return found;
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void rightClick(PlayerInteractEntityEvent event){
        if(legacyListener==null||event.getHand()!=EquipmentSlot.HAND||!(event.getRightClicked() instanceof Villager v)||!service.isNpc(v))return;
        if(claim(event.getPlayer(),v)){event.setCancelled(true);return;}
        legacyListener.onRightClick(event);
    }
    private boolean claim(Player player,Villager anchor){
        if(!anchor.isValid()||anchor.getWorld()!=player.getWorld()||anchor.getLocation().distanceSquared(player.getLocation())>64)return false;
        NpcDefinition def=service.definition(anchor).orElse(null);if(def==null)return false;
        ManagedNpcInteractEvent event=new ManagedNpcInteractEvent(def.id(),player,anchor);
        Bukkit.getPluginManager().callEvent(event);return event.isHandled();
    }
    void rendererClick(Player player,Villager anchor){
        if(!player.isOnline()||!anchor.isValid()||!service.isNpc(anchor)||anchor.getWorld()!=player.getWorld()||anchor.getLocation().distanceSquared(player.getLocation())>64)return;
        if(!claim(player,anchor))legacyListener.onRightClick(new PlayerInteractEntityEvent(player,anchor,EquipmentSlot.HAND));
    }
    @EventHandler public void quit(PlayerQuitEvent event){if(renderers!=null)for(var overlay:renderers.overlays.values())overlay.hidden.remove(event.getPlayer().getUniqueId());}
    private void tick(){
        try{
            Plugin citizens=Bukkit.getPluginManager().getPlugin("Citizens");
            boolean enabled=skinDataValid&&getConfig().getBoolean("integrations.citizens.enabled",true)&&citizens!=null&&citizens.isEnabled();
            if(!enabled||skins.isEmpty()){if(renderers!=null){renderers.close();renderers=null;}return;}
            if(renderers==null){if(warned)return;renderers=new CitizensRenderers(this,citizens);}
            Map<UUID,CitizensRenderers.Wanted> wanted=new HashMap<>();
            ConfigurationSection entries=placements();if(entries!=null)for(String instance:entries.getKeys(false)){
                ConfigurationSection s=entries.getConfigurationSection(instance);if(s==null)continue;
                String id=s.getString("npc",""),skin=skins.get(id);if(skin==null)continue;
                Villager anchor=live(s,instance);if(anchor==null)continue;
                String name=anchor.customName()==null?service.definition(anchor).map(NpcDefinition::displayName).orElse(id):net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().serialize(anchor.customName());
                wanted.put(anchor.getUniqueId(),new CitizensRenderers.Wanted(anchor,skin,name));
            }
            renderers.sync(wanted);
        }catch(Exception|LinkageError e){
            if(renderers!=null){renderers.close();renderers=null;}
            if(!warned){warned=true;getLogger().warning("Citizens renderer unavailable; original NPCs remain usable. /mnpc reload to retry: "+e);}
        }
    }
}
