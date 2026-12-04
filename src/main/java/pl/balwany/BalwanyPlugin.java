package pl.balwany;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowman;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public class BalwanyPlugin extends JavaPlugin implements Listener {

    private NamespacedKey key;
    private final Map<String, Location> points = new LinkedHashMap<>();
    private final Map<String, UUID> alive = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        key = new NamespacedKey(this, "balwan_id");
        loadPoints();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTask(this, () -> points.keySet().forEach(this::ensureSpawned));
    }

    @Override
    public void onDisable() {
        for (UUID u : alive.values()) {
            Entity e = Bukkit.getEntity(u);
            if (e != null) e.remove();
        }
        alive.clear();
    }

    private void loadPoints() {
        points.clear();
        ConfigurationSection sec = getConfig().getConfigurationSection("punkty");
        if (sec == null) return;
        for (String id : sec.getKeys(false)) {
            Location l = sec.getLocation(id);
            if (l != null) points.put(id, l);
        }
    }

    /** Spawnuje bałwana dla punktu, jeśli chunk jest załadowany i bałwan jeszcze nie żyje. */
    private void ensureSpawned(String id) {
        Location l = points.get(id);
        if (l == null || l.getWorld() == null) return;
        if (!l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) return;

        UUID u = alive.get(id);
        if (u != null) {
            Entity e = Bukkit.getEntity(u);
            if (e != null && e.isValid() && !e.isDead()) return;
        }

        boolean ai = getConfig().getBoolean("ai", false);
        Snowman s = l.getWorld().spawn(l, Snowman.class, sm -> {
            sm.getPersistentDataContainer().set(key, PersistentDataType.STRING, id);
            sm.setPersistent(false);          // nie zapisuje się w świecie - plugin sam go odradza
            sm.setRemoveWhenFarAway(false);
            sm.setAI(ai);
            sm.setDerp(false);
        });
        if (!s.isValid()) {
            getLogger().warning("Balwan #" + id + " nie pojawil sie - spawn zablokowany przez inny plugin lub ustawienia.");
            return;
        }
        alive.put(id, s.getUniqueId());
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent e) {
        int cx = e.getChunk().getX();
        int cz = e.getChunk().getZ();
        for (Map.Entry<String, Location> en : points.entrySet()) {
            Location l = en.getValue();
            if (l.getWorld() != null && l.getWorld().equals(e.getWorld())
                    && (l.getBlockX() >> 4) == cx && (l.getBlockZ() >> 4) == cz) {
                String id = en.getKey();
                Bukkit.getScheduler().runTask(this, () -> ensureSpawned(id));
            }
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        String id = e.getEntity().getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (id == null) return;

        if (!getConfig().getBoolean("drop-sniezki", false)) {
            e.getDrops().clear();
        }
        ItemStack drop = getConfig().getItemStack("drop");
        if (drop != null && !drop.getType().isAir()) {
            e.getDrops().add(drop.clone());
        }

        alive.remove(id);
        long ticks = Math.max(1, getConfig().getLong("czas-odradzania", 10)) * 20L;
        Bukkit.getScheduler().runTaskLater(this, () -> ensureSpawned(id), ticks);
    }

    /** Bałwany topią się w ciepłych biomach - blokujemy to, żeby nie ginęły same. */
    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Snowman
                && e.getEntity().getPersistentDataContainer().has(key, PersistentDataType.STRING)
                && (e.getCause() == EntityDamageEvent.DamageCause.MELTING
                || e.getCause() == EntityDamageEvent.DamageCause.FIRE_TICK
                || e.getCause() == EntityDamageEvent.DamageCause.FIRE
                || e.getCause() == EntityDamageEvent.DamageCause.DROWNING
                || e.getCause() == EntityDamageEvent.DamageCause.SUFFOCATION
                || e.getCause() == EntityDamageEvent.DamageCause.LAVA)) {
            e.setCancelled(true);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Tę komendę może użyć tylko gracz.");
            return true;
        }
        String name = cmd.getName().toLowerCase();

        switch (name) {
            case "ustawdrop" -> {
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (hand.getType().isAir()) {
                    getConfig().set("drop", null);
                    saveConfig();
                    p.sendMessage(ChatColor.YELLOW + "Usunięto drop bałwanów.");
                } else {
                    getConfig().set("drop", hand.clone());
                    saveConfig();
                    p.sendMessage(ChatColor.GREEN + "Ustawiono drop bałwanów: " + ChatColor.WHITE
                            + hand.getAmount() + "x " + hand.getType());
                }
            }
            case "dodajbalwana" -> {
                int next = getConfig().getInt("nastepne-id", 1);
                String id = String.valueOf(next);
                Location l = p.getLocation().clone();
                points.put(id, l);
                getConfig().set("punkty." + id, l);
                getConfig().set("nastepne-id", next + 1);
                saveConfig();
                ensureSpawned(id);
                p.sendMessage(ChatColor.GREEN + "Dodano bałwana #" + id + " - będzie się tu odradzał.");
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    UUID u = alive.get(id);
                    Entity ent = u == null ? null : Bukkit.getEntity(u);
                    if (ent == null || !ent.isValid()) {
                        p.sendMessage(ChatColor.RED + "Bałwan się nie pojawił - spawn jest zablokowany w tym miejscu (inny plugin lub ustawienia) albo zginął. Sprawdź konsolę.");
                    } else {
                        p.sendMessage(ChatColor.GREEN + "Bałwan stoi i żyje.");
                    }
                }, 20L);
            }
            case "usunbalwana" -> {
                String nearest = null;
                double best = 25; // 5 kratek do kwadratu
                for (Map.Entry<String, Location> en : points.entrySet()) {
                    Location l = en.getValue();
                    if (l.getWorld() == null || !l.getWorld().equals(p.getWorld())) continue;
                    double d = l.distanceSquared(p.getLocation());
                    if (d <= best) { best = d; nearest = en.getKey(); }
                }
                if (nearest == null) {
                    p.sendMessage(ChatColor.RED + "Nie ma bałwana w promieniu 5 kratek.");
                    return true;
                }
                UUID u = alive.remove(nearest);
                if (u != null) {
                    Entity e = Bukkit.getEntity(u);
                    if (e != null) e.remove();
                }
                points.remove(nearest);
                getConfig().set("punkty." + nearest, null);
                saveConfig();
                p.sendMessage(ChatColor.YELLOW + "Usunięto bałwana #" + nearest + ".");
            }
            default -> { return false; }
        }
        return true;
    }
}
