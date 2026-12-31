package ru.heartwave;

import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class HeartWavePlugin extends JavaPlugin implements Listener {

    private static final String ITEM_NAME = "Сердце моря";
    private static final double WAVE_DISTANCE = 20.0;   // дальность волны в блоках
    private static final double WAVE_HEIGHT = 8.0;      // высота волны в блоках
    private static final double WAVE_WIDTH = 4.0;       // полуширина волны
    private static final double WAVE_DEPTH = 5.0;       // глубина зоны волны за фронтом
    private static final double DAMAGE_PER_HIT = 15.0;  // 5 сердец за каждый удар волны
    private static final double FINAL_DAMAGE = 13.0;     // 3 сердца добивающего удара
    private static final int COOLDOWN_MS = 15000;

    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private NamespacedKey key;

    @Override
    public void onEnable() {
        key = new NamespacedKey(this, "heart_wave");
        getServer().getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("heartwave")).setExecutor((sender, cmd, label, args) -> {
            if (sender instanceof Player p && p.hasPermission("heartwave.give")) {
                p.getInventory().addItem(createItem());
                p.sendMessage(ChatColor.AQUA + "Вы получили " + ITEM_NAME + "!");
                return true;
            }
            return false;
        });
        getLogger().info("HeartWave включён!");
    }

    private ItemStack createItem() {
        ItemStack item = new ItemStack(Material.HEART_OF_THE_SEA);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(ChatColor.AQUA + ITEM_NAME);
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isOurItem(ItemStack item) {
        if (item == null || item.getType() != Material.HEART_OF_THE_SEA) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Action a = e.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;

        ItemStack item = e.getItem();
        if (!isOurItem(item)) return;

        e.setCancelled(true);
        Player p = e.getPlayer();

        long now = System.currentTimeMillis();
        if (now - cooldowns.getOrDefault(p.getUniqueId(), 0L) < COOLDOWN_MS) return;

        cooldowns.put(p.getUniqueId(), now);
        item.setAmount(item.getAmount() - 1);
        p.getInventory().setItemInMainHand(item.getAmount() > 0 ? item : null);

        startWave(p);
    }

    private void startWave(Player caster) {
        caster.getWorld().playSound(caster.getLocation(), Sound.ENTITY_PLAYER_SPLASH, 2f, 0.8f);
        caster.sendMessage(ChatColor.AQUA + "Сердце моря пробуждает волну!");

        Location origin = caster.getLocation();
        Vector dir = origin.getDirection().setY(0).normalize();
        Vector perp = new Vector(-dir.getZ(), 0, dir.getX());

        Set<UUID> caught = new HashSet<>();
        Map<UUID, Integer> lastHit = new HashMap<>();

        new BukkitRunnable() {
            int ticks = 0;
            @Override public void run() {
                double dist = ticks * 0.5;
                if (dist > WAVE_DISTANCE) {
                    for (UUID id : caught) {
                        Player t = getServer().getPlayer(id);
                        if (t != null && t.isOnline() && !t.isDead()) {
                            t.damage(FINAL_DAMAGE, caster);
                            t.getWorld().playSound(t.getLocation(), Sound.ENTITY_PLAYER_SPLASH, 1.5f, 0.5f);
                            t.sendMessage(ChatColor.AQUA + "Волна сжимается и бьёт напоследок!");
                        }
                    }
                    cancel();
                    return;
                }

                Location front = origin.clone().add(dir.clone().multiply(dist));

                for (double side = -WAVE_WIDTH; side <= WAVE_WIDTH; side += 1.0) {
                    Location base = front.clone().add(perp.clone().multiply(side));
                    for (int h = 0; h <= WAVE_HEIGHT; h += 2) {
                        base.getWorld().spawnParticle(Particle.FALLING_WATER,
                                base.clone().add(0, h, 0), 6, 0.4, 0.6, 0.4, 0.02);
                    }
                    base.getWorld().spawnParticle(Particle.SPLASH,
                            base.clone().add(0, 0.5, 0), 8, 0.3, 0.3, 0.3, 0.1);
                }
                if (ticks % 10 == 0) {
                    front.getWorld().playSound(front, Sound.AMBIENT_UNDERWATER_ENTER, 1.5f, 1f);
                }

                for (Player t : front.getWorld().getPlayers()) {
                    if (t.equals(caster) || t.isDead() || t.getGameMode() == GameMode.SPECTATOR) continue;

                    Vector rel = t.getLocation().toVector().subtract(origin.toVector());
                    double along = rel.dot(dir);
                    Vector lateral = rel.clone().subtract(dir.clone().multiply(along));
                    double height = t.getLocation().getY() - origin.getY();

                    boolean inWave = along >= dist - WAVE_DEPTH && along <= dist + 1
                            && lateral.length() <= WAVE_WIDTH
                            && height >= -1 && height <= WAVE_HEIGHT;
                    if (!inWave) continue;

                    if (caught.add(t.getUniqueId())) {
                        t.setVelocity(dir.clone().multiply(0.8).setY(0.5));
                        t.sendMessage(ChatColor.AQUA + "Волна подхватывает тебя!");
                    }

                    int last = lastHit.getOrDefault(t.getUniqueId(), -100);
                    if (ticks - last >= 10) {
                        t.damage(DAMAGE_PER_HIT, caster);
                        t.getWorld().playSound(t.getLocation(), Sound.ENTITY_PLAYER_SPLASH, 1f, 1.2f);
                        lastHit.put(t.getUniqueId(), ticks);
                    }
                }

                ticks++;
            }
        }.runTaskTimer(this, 1L, 1L);
    }
}
