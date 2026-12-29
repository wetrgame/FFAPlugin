package com.example.ffa;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;

import java.io.File;
import java.io.IOException;
import java.util.*;

public class FFAPlugin extends JavaPlugin {
    private static FFAPlugin instance;

    private final Map<UUID, Location> returnLocations = new HashMap<>();
    private final Map<UUID, Long> combatStartTime = new HashMap<>();
    private final Map<UUID, Set<UUID>> ignoreList = new HashMap<>();
    private final Map<UUID, Set<UUID>> ignorePvP = new HashMap<>();
    private final Set<UUID> pendingAcceptance = new HashSet<>();

    // Сохранение инвентаря/эффектов перед входом в FFA
    private final Map<UUID, ItemStack[]> savedInventory = new HashMap<>();
    private final Map<UUID, ItemStack[]> savedArmor = new HashMap<>();
    private final Map<UUID, Collection<PotionEffect>> savedEffects = new HashMap<>();

    private File returnFile;

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        reloadConfig();

        returnFile = new File(getDataFolder(), "return-locations.yml");
        loadReturnLocations();

        getCommand("ffa").setExecutor(new FFACommand(this));
        getCommand("grief").setExecutor(new GriefCommand(this));
        getCommand("ignore").setExecutor(new IgnoreCommand(this));
        getCommand("ignorepvp").setExecutor(new IgnorePvPCommand(this));
        getCommand("ffaplugin").setExecutor(new AdminCommand(this));

        getServer().getPluginManager().registerEvents(new CombatListener(this), this);
        getServer().getPluginManager().registerEvents(new PlayerListener(this), this);
        getServer().getPluginManager().registerEvents(new ChatListener(this), this);

        getLogger().info("FFAPlugin включён.");
    }

    @Override
    public void onDisable() {
        saveReturnLocations();
        getLogger().info("FFAPlugin выключен.");
    }

    public static FFAPlugin getInstance() {
        return instance;
    }

    // ========== Сохранение/загрузка точек возврата ==========
    private void loadReturnLocations() {
        if (!returnFile.exists()) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(returnFile);
        for (String key : yaml.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(key);
                String worldName = yaml.getString(key + ".world");
                World world = Bukkit.getWorld(worldName);
                if (world == null) continue;
                double x = yaml.getDouble(key + ".x");
                double y = yaml.getDouble(key + ".y");
                double z = yaml.getDouble(key + ".z");
                float yaw = (float) yaml.getDouble(key + ".yaw");
                float pitch = (float) yaml.getDouble(key + ".pitch");
                returnLocations.put(uuid, new Location(world, x, y, z, yaw, pitch));
            } catch (IllegalArgumentException ignored) {}
        }
    }

    private void saveReturnLocations() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, Location> entry : returnLocations.entrySet()) {
            Location loc = entry.getValue();
            if (loc.getWorld() == null) continue;
            String key = entry.getKey().toString();
            yaml.set(key + ".world", loc.getWorld().getName());
            yaml.set(key + ".x", loc.getX());
            yaml.set(key + ".y", loc.getY());
            yaml.set(key + ".z", loc.getZ());
            yaml.set(key + ".yaw", loc.getYaw());
            yaml.set(key + ".pitch", loc.getPitch());
        }
        try {
            if (!getDataFolder().exists()) getDataFolder().mkdirs();
            yaml.save(returnFile);
        } catch (IOException e) {
            getLogger().warning("Не удалось сохранить точки возврата: " + e.getMessage());
        }
    }

    public void setReturnLocation(Player player, Location loc) {
        returnLocations.put(player.getUniqueId(), loc.clone());
        saveReturnLocations();
    }

    public Location getReturnLocation(Player player) {
        return returnLocations.get(player.getUniqueId());
    }

    public void clearReturnLocation(Player player) {
        returnLocations.remove(player.getUniqueId());
        saveReturnLocations();
    }

    // ========== Сохранение инвентаря ==========
    public void savePlayerInventory(Player player) {
        PlayerInventory inv = player.getInventory();
        savedInventory.put(player.getUniqueId(), inv.getContents().clone());
        savedArmor.put(player.getUniqueId(), inv.getArmorContents().clone());
        savedEffects.put(player.getUniqueId(), new ArrayList<>(player.getActivePotionEffects()));
        // Сбрасываем эффекты при входе в FFA
        for (PotionEffect effect : player.getActivePotionEffects()) {
            player.removePotionEffect(effect.getType());
        }
    }

    public void restorePlayerInventory(Player player) {
        UUID uuid = player.getUniqueId();
        PlayerInventory inv = player.getInventory();
        if (savedInventory.containsKey(uuid)) {
            inv.setContents(savedInventory.remove(uuid));
        }
        if (savedArmor.containsKey(uuid)) {
            inv.setArmorContents(savedArmor.remove(uuid));
        }
        if (savedEffects.containsKey(uuid)) {
            Collection<PotionEffect> effects = savedEffects.remove(uuid);
            for (PotionEffect effect : player.getActivePotionEffects()) {
                player.removePotionEffect(effect.getType());
            }
            for (PotionEffect effect : effects) {
                player.addPotionEffect(effect);
            }
        }
    }

    public boolean hasSavedInventory(Player player) {
        return savedInventory.containsKey(player.getUniqueId());
    }

    // ========== Режим боя ==========
    public boolean isInCombat(Player player) {
        UUID uuid = player.getUniqueId();
        if (!combatStartTime.containsKey(uuid)) return false;
        long start = combatStartTime.getOrDefault(uuid, 0L);
        long duration = getConfig().getLong("combat-duration", 20) * 1000L;
        if (System.currentTimeMillis() - start > duration) {
            combatStartTime.remove(uuid);
            return false;
        }
        return true;
    }

    public void startCombat(Player player) {
        combatStartTime.put(player.getUniqueId(), System.currentTimeMillis());
    }

    public void stopCombat(Player player) {
        combatStartTime.remove(player.getUniqueId());
    }

    // ========== Игнор-лист ==========
    public Set<UUID> getIgnoredPlayers(Player player) {
        return ignoreList.computeIfAbsent(player.getUniqueId(), k -> new HashSet<>());
    }

    public void addIgnore(Player player, Player target) {
        getIgnoredPlayers(player).add(target.getUniqueId());
    }

    public void removeIgnore(Player player, Player target) {
        getIgnoredPlayers(player).remove(target.getUniqueId());
    }

    public boolean isIgnored(Player viewer, Player sender) {
        return getIgnoredPlayers(viewer).contains(sender.getUniqueId());
    }

    // ========== Игнор PvP ==========
    public Set<UUID> getIgnoredPvP(Player player) {
        return ignorePvP.computeIfAbsent(player.getUniqueId(), k -> new HashSet<>());
    }

    public void addIgnorePvP(Player player, Player target) {
        getIgnoredPvP(player).add(target.getUniqueId());
        getIgnoredPvP(target).add(player.getUniqueId());
    }

    public void removeIgnorePvP(Player player, Player target) {
        getIgnoredPvP(player).remove(target.getUniqueId());
        getIgnoredPvP(target).remove(player.getUniqueId());
    }

    public boolean isPvPDisabled(Player a, Player b) {
        return getIgnoredPvP(a).contains(b.getUniqueId());
    }

    // ========== Ожидание согласия ==========
    public boolean isPendingAcceptance(Player player) {
        return pendingAcceptance.contains(player.getUniqueId());
    }

    public void setPendingAcceptance(Player player, boolean pending) {
        if (pending) pendingAcceptance.add(player.getUniqueId());
        else pendingAcceptance.remove(player.getUniqueId());
    }

    // ========== Выдача комплекта ==========
    public void giveKit(Player player) {
        PlayerInventory inv = player.getInventory();
        inv.clear();
        inv.setArmorContents(null);

        inv.setHelmet(createEnchantedItem(Material.DIAMOND_HELMET, Enchantment.PROTECTION, 3));
        inv.setChestplate(createEnchantedItem(Material.DIAMOND_CHESTPLATE, Enchantment.PROTECTION, 3));
        inv.setLeggings(createEnchantedItem(Material.DIAMOND_LEGGINGS, Enchantment.PROTECTION, 3));
        inv.setBoots(createEnchantedItem(Material.DIAMOND_BOOTS, Enchantment.PROTECTION, 3));
        inv.addItem(createEnchantedItem(Material.DIAMOND_SWORD, null, 0));
        inv.addItem(createEnchantedItem(Material.WOODEN_SWORD, Enchantment.SHARPNESS, 2));
    }

    private ItemStack createEnchantedItem(Material material, Enchantment ench, int level) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            if (ench != null && level > 0) meta.addEnchant(ench, level, true);
            item.setItemMeta(meta);
        }
        return item;
    }

    // ========== Мир и спавн FFA ==========
    public World getFFAWorld() {
        return Bukkit.getWorld(getConfig().getString("ffa-world", "ffa"));
    }

    public Location getFFASpawn() {
        World world = getFFAWorld();
        if (world == null) return null;
        double x = getConfig().getDouble("ffa-spawn.x", world.getSpawnLocation().getX());
        double y = getConfig().getDouble("ffa-spawn.y", world.getSpawnLocation().getY());
        double z = getConfig().getDouble("ffa-spawn.z", world.getSpawnLocation().getZ());
        float yaw = (float) getConfig().getDouble("ffa-spawn.yaw", 0);
        float pitch = (float) getConfig().getDouble("ffa-spawn.pitch", 0);
        return new Location(world, x, y, z, yaw, pitch);
    }
}
