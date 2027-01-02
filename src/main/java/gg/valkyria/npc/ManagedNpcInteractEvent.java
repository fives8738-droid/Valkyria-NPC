package gg.valkyria.npc;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
/** Fired on the main thread after permission, reach and click cooldown checks. */
public final class ManagedNpcInteractEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final String npcId;
    private final Player player;
    private final Entity entity;
    private boolean handled;
    public ManagedNpcInteractEvent(String npcId, Player player, Entity entity) {
        this.npcId=npcId; this.player=player; this.entity=entity;
    }
    public String getNpcId(){return npcId;}
    public Player getPlayer(){return player;}
    public Entity getEntity(){return entity;}
    public boolean isHandled(){return handled;}
    /** Claim the click to prevent configured generic command actions also firing. */
    public void setHandled(boolean handled){this.handled=handled;}
    @Override public HandlerList getHandlers(){return HANDLERS;}
    public static HandlerList getHandlerList(){return HANDLERS;}
}
