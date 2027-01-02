package gg.valkyria.npc;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import java.lang.reflect.*;
import java.util.*;

/** Transient presentation layer; no Citizens global registry or saves.yml changes. */
final class CitizensRenderers {
    record Wanted(Villager anchor,String skin,String name){}
    static final class Overlay {
        final Wanted wanted;final Object npc;final Set<UUID> hidden=new HashSet<>();
        long missingSince;
        Overlay(Wanted wanted,Object npc){this.wanted=wanted;this.npc=npc;}
    }
    final LegacyNpcPlugin plugin;final Plugin citizens;
    final Class<?> npcType,regType,skinType;
    final Object registry;final Listener listener=new Listener(){};
    final Map<UUID,Overlay> overlays=new HashMap<>();
    final Map<UUID,Long> retries=new HashMap<>();
    int nextId=1_000_000+new Random().nextInt(100_000);
    CitizensRenderers(LegacyNpcPlugin plugin,Plugin citizens)throws ReflectiveOperationException{
        this.plugin=plugin;this.citizens=citizens;
        ClassLoader cl=citizens.getClass().getClassLoader();
        Class<?> api=Class.forName("net.citizensnpcs.api.CitizensAPI",true,cl);
        npcType=Class.forName("net.citizensnpcs.api.npc.NPC",true,cl);
        regType=Class.forName("net.citizensnpcs.api.npc.NPCRegistry",true,cl);
        skinType=Class.forName("net.citizensnpcs.trait.SkinTrait",true,cl);
        // A dedicated memory registry is not persisted alongside real Citizens NPCs.
        registry=Objects.requireNonNull(api.getMethod("createInMemoryNPCRegistry",String.class).invoke(null,"valkyria-skins-"+UUID.randomUUID()));
        Class<? extends Event> event=Class.forName("net.citizensnpcs.api.event.NPCRightClickEvent",true,cl).asSubclass(Event.class);
        Method getNPC=event.getMethod("getNPC"),getClicker=event.getMethod("getClicker");
        Bukkit.getPluginManager().registerEvent(event,listener,EventPriority.HIGHEST,(l,e)->{
            try{
                Object clicked=getNPC.invoke(e);
                for(Overlay overlay:overlays.values())if(overlay.npc==clicked){
                    Entity displayed=entity(overlay);
                    if(displayed==null||!(getClicker.invoke(e) instanceof Player p))return;
                    if(e instanceof Cancellable c)c.setCancelled(true);
                    plugin.rendererClick(p,overlay.wanted.anchor());return;
                }
            }catch(Exception|LinkageError ex){plugin.getLogger().warning("Citizens display click failed: "+ex);}
        },plugin,false);
    }
    private Object create(Wanted wanted)throws ReflectiveOperationException{
        String name=ChatColor.translateAlternateColorCodes('&',wanted.name());
        Object npc=regType.getMethod("createNPC",EntityType.class,UUID.class,int.class,String.class)
            .invoke(registry,EntityType.PLAYER,UUID.randomUUID(),nextId++,name);
        try{
            npcType.getMethod("setProtected",boolean.class).invoke(npc,true);
            Object trait=npcType.getMethod("getOrAddTrait",Class.class).invoke(npc,skinType);
            // Apply before spawn, so Citizens does not overwrite the requested skin.
            skinType.getMethod("setSkinName",String.class,boolean.class).invoke(trait,wanted.skin(),true);
            if(!Boolean.TRUE.equals(npcType.getMethod("spawn",Location.class).invoke(npc,wanted.anchor().getLocation())))
                throw new IllegalStateException("Citizens display did not spawn");
            return npc;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){destroy(npc);throw e;}
    }
    private Entity entity(Overlay overlay)throws ReflectiveOperationException{
        if(!Boolean.TRUE.equals(npcType.getMethod("isSpawned").invoke(overlay.npc)))return null;
        Object raw=npcType.getMethod("getEntity").invoke(overlay.npc);
        return raw instanceof Entity e&&e.isValid()?e:null;
    }
    private void destroy(Object npc){
        try{regType.getMethod("deregister",npcType).invoke(registry,npc);}
        catch(Exception|LinkageError e){plugin.getLogger().warning("Could not remove temporary skin renderer: "+e);}
    }
    private void showOriginal(Overlay overlay){
        for(UUID id:overlay.hidden){Player p=Bukkit.getPlayer(id);if(p!=null)try{p.showEntity(plugin,overlay.wanted.anchor());}catch(RuntimeException ignored){}}
        overlay.hidden.clear();
    }
    private void remove(UUID id){
        Overlay o=overlays.remove(id);if(o!=null){showOriginal(o);destroy(o.npc);}
    }
    void sync(Map<UUID,Wanted> wanted){
        for(UUID id:new ArrayList<>(overlays.keySet())){
            Overlay o=overlays.get(id);Wanted w=wanted.get(id);
            if(w==null||!w.skin().equals(o.wanted.skin())||!w.name().equals(o.wanted.name()))remove(id);
        }
        retries.keySet().retainAll(wanted.keySet());
        long now=System.currentTimeMillis();
        for(var entry:wanted.entrySet()){
            UUID id=entry.getKey();Wanted w=entry.getValue();
            if(now<retries.getOrDefault(id,0L))continue;
            try{
                Overlay o=overlays.get(id);
                if(o==null){o=new Overlay(w,create(w));overlays.put(id,o);}
                Entity display=entity(o);
                if(display==null){
                    showOriginal(o);
                    if(o.missingSince==0)o.missingSince=now;
                    if(now-o.missingSince>10_000){remove(id);retries.put(id,now+30_000);}
                    continue;
                }
                o.missingSince=0;
                Location at=w.anchor().getLocation(),old=display.getLocation();
                if(old.getWorld()!=at.getWorld()||old.distanceSquared(at)>.04||Math.abs(old.getYaw()-at.getYaw())>5){
                    npcType.getMethod("teleport",Location.class,PlayerTeleportEvent.TeleportCause.class).invoke(o.npc,at,PlayerTeleportEvent.TeleportCause.PLUGIN);
                    display=entity(o);
                    if(display==null||display.getWorld()!=at.getWorld()||display.getLocation().distanceSquared(at)>.25){showOriginal(o);continue;}
                }
                // Never persist invisibility on the villager. Per-viewer hiding disappears
                // naturally on disconnect/restart and is reversed on disable or failure.
                o.hidden.removeIf(uuid->Bukkit.getPlayer(uuid)==null);
                for(Player viewer:Bukkit.getOnlinePlayers()){
                    if(o.hidden.add(viewer.getUniqueId()))viewer.hideEntity(plugin,w.anchor());
                }
            }catch(Exception|LinkageError e){
                remove(id);retries.put(id,now+30_000);
                plugin.getLogger().warning("Skin renderer failed for "+id+"; showing original NPC: "+e);
            }
        }
    }
    void close(){
        HandlerList.unregisterAll(listener);
        for(UUID id:new ArrayList<>(overlays.keySet()))remove(id);
        retries.clear();
    }
}
