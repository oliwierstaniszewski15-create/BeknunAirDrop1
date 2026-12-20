package pl.beknun.airdrop;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.time.*;
import java.util.*;

public final class BeknunAirDrop extends JavaPlugin implements Listener, CommandExecutor {
    private final Random random = new Random();
    private final Set<UUID> guardianIds = new HashSet<>();
    private final NamespacedKey guardianKey = new NamespacedKey(this, "loot_guardian");
    private Location center;
    private Location chestLocation;
    private boolean active;
    private boolean unlocked;
    private int nextWave;
    private long lastScheduleSlot = Long.MIN_VALUE;
    private BukkitTask scheduleTask;
    private BukkitTask guardianTask;
    private UUID fallingCrateId;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadCenter();
        getServer().getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("airdrop")).setExecutor(this);
        long period = Math.max(5L, getConfig().getLong("schedule.check-every-seconds", 15L)) * 20L;
        scheduleTask = getServer().getScheduler().runTaskTimer(this, this::checkSchedule, 20L, period);
        getLogger().info("BeknunAirDrop enabled for Paper 1.21.11.");
    }

    @Override
    public void onDisable() {
        if (scheduleTask != null) scheduleTask.cancel();
        if (guardianTask != null) guardianTask.cancel();
        removeGuardians();
        removeFallingCrate();
    }

    private void loadCenter() {
        String worldName = getConfig().getString("spawn.world", "");
        World world = Bukkit.getWorld(worldName);
        center = world == null ? null : new Location(world,
                getConfig().getDouble("spawn.x"),
                getConfig().getDouble("spawn.y"),
                getConfig().getDouble("spawn.z"));
    }

    // One check every 15 seconds; the slot key prevents duplicate drops in the same half-hour.
    private void checkSchedule() {
        if (active || center == null || Bukkit.getOnlinePlayers().isEmpty()) return;
        LocalDateTime now = LocalDateTime.now();
        if (!getConfig().getStringList("schedule.enabled-days").contains(now.getDayOfWeek().name())) return;

        LocalTime start = LocalTime.parse(getConfig().getString("schedule.start", "06:00"));
        LocalTime end = LocalTime.parse(getConfig().getString("schedule.end", "19:00"));
        LocalTime current = now.toLocalTime();
        if (current.isBefore(start) || !current.isBefore(end)) return;

        long epoch = now.atZone(ZoneId.systemDefault()).toEpochSecond();
        long intervalSeconds = Math.max(1L, getConfig().getLong("schedule.interval-minutes", 30L)) * 60L;
        long slot = epoch / intervalSeconds;
        if (slot == lastScheduleSlot) return;
        lastScheduleSlot = slot;
        startDrop();
    }

    private void startDrop() {
        if (active || center == null || Bukkit.getOnlinePlayers().isEmpty()) return;
        Location target = findDropLocation();
        if (target == null) {
            getLogger().warning("Could not find a safe AirDrop landing location.");
            return;
        }
        active = true;
        unlocked = false;
        nextWave = 0;
        chestLocation = target;
        spawnFallingCrate(target);
    }

    private Location findDropLocation() {
        World world = center.getWorld();
        int min = Math.max(1, getConfig().getInt("spawn.min-radius", 30));
        int max = Math.max(min, getConfig().getInt("spawn.max-radius", 70));
        for (int attempt = 0; attempt < 20; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double radius = min + random.nextDouble() * (max - min);
            int x = center.getBlockX() + (int) Math.round(Math.cos(angle) * radius);
            int z = center.getBlockZ() + (int) Math.round(Math.sin(angle) * radius);
            int y = world.getHighestBlockYAt(x, z) + 1;
            Block ground = world.getBlockAt(x, y - 1, z);
            Block landing = world.getBlockAt(x, y, z);
            if (!ground.getType().isSolid() || ground.isLiquid() || !landing.isEmpty()) continue;
            if (landing.getRelative(0, 1, 0).isLiquid()) continue;
            return new Location(world, x, y, z);
        }
        return null;
    }

    // A falling chest block is visual only. It is replaced by a real inventory chest on landing.
    private void spawnFallingCrate(Location target) {
        World world = target.getWorld();
        Location start = target.clone().add(0, Math.max(12, getConfig().getInt("drop.fall-height", 24)), 0);
        FallingBlock falling = world.spawnFallingBlock(start, Material.CHEST.createBlockData());
        falling.setDropItem(false);
        falling.setHurtEntities(false);
        falling.setPersistent(true);
        fallingCrateId = falling.getUniqueId();
    }

    @EventHandler
    public void onCrateLand(EntityChangeBlockEvent event) {
        if (!(event.getEntity() instanceof FallingBlock falling)) return;
        if (fallingCrateId == null || !falling.getUniqueId().equals(fallingCrateId)) return;
        event.setCancelled(true);
        Location land = event.getBlock().getLocation();
        falling.remove();
        fallingCrateId = null;
        land.getBlock().setType(Material.CHEST, false);
        chestLocation = land;
        Block block = land.getBlock();
        if (block.getState() instanceof Chest chest) fillChest(chest.getBlockInventory());
        announceSpawn();
        spawnWave();
        long checkPeriod = Math.max(20L, getConfig().getLong("performance.guard-check-every-ticks", 40L));
        guardianTask = Bukkit.getScheduler().runTaskTimer(this, this::checkGuardians, checkPeriod, checkPeriod);
    }

    private void announceSpawn() {
        broadcast("spawned", Map.of(
                "%x%", String.valueOf(chestLocation.getBlockX()),
                "%y%", String.valueOf(chestLocation.getBlockY()),
                "%z%", String.valueOf(chestLocation.getBlockZ())));
    }
  private void spawnWave() {
    List<Map<?, ?>> waves = getConfig().getMapList("drop.waves");

    if (waves.isEmpty() || nextWave >= waves.size()) {
        getLogger().warning("No more guardian waves available. Chest remains locked.");
        return;
    }

    int total = waves.size();

    if (nextWave == 0) {
        broadcast("incoming", Map.of());
    } else {
        broadcast("wave", Map.of(
            "%wave%", String.valueOf(nextWave + 1),
            "%total%", String.valueOf(total)
        ));
    }

    Map<?, ?> wave = waves.get(nextWave);
    nextWave++;

    int min = Math.max(1, getConfig().getInt("drop.guard-radius-min", 5));
    int max = Math.max(min, getConfig().getInt("drop.guard-radius-max", 10));

    int spawned = 0;

    for (Map.Entry<?, ?> entry : wave.entrySet()) {
        String typeName = String.valueOf(entry.getKey());

        EntityType type;
        try {
            type = EntityType.valueOf(typeName.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            getLogger().warning("Unknown guardian: " + typeName);
            continue;
        }

        if (type == EntityType.CREEPER || !type.isAlive()) {
            continue;
        }

        int amount = entry.getValue() instanceof Number number
            ? Math.max(0, number.intValue())
            : 0;

        for (int i = 0; i < amount; i++) {
            spawnGuardian(type, min, max);
            spawned++;
        }
    }

    getLogger().info("LootGuardian wave " + nextWave
        + "/" + total + " spawned: " + spawned);

    if (spawned == 0 || guardianIds.isEmpty()) {
        getLogger().severe("No LootGuardians spawned! Chest remains locked.");
    }
}
  
        }
        int total = waves.size();
        if (nextWave == 0) broadcast("incoming", Map.of());
        else broadcast("wave", Map.of("%wave%", String.valueOf(nextWave + 1), "%total%", String.valueOf(total)));

        ConfigurationSection wave = getConfig().getConfigurationSection("drop.waves." + nextWave);
        nextWave++;
        if (wave == null) {
            spawnWave();
            return;
        }

        int min = Math.max(1, getConfig().getInt("drop.guard-radius-min", 5));
        int max = Math.max(min, getConfig().getInt("drop.guard-radius-max", 10));
        for (String typeName : wave.getKeys(false)) {
            EntityType type;
            try {
                type = EntityType.valueOf(typeName.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                getLogger().warning("Unknown LootGuardian entity type: " + typeName);
                continue;
            }
            if (type == EntityType.CREEPER || !type.isAlive()) continue;
            int amount = Math.max(0, wave.getInt(typeName));
            for (int i = 0; i < amount; i++) spawnGuardian(type, min, max);
        }
    }

    private void spawnGuardian(EntityType type, int min, int max) {
        World world = chestLocation.getWorld();
        double angle = random.nextDouble() * Math.PI * 2.0;
        double radius = min + random.nextDouble() * (max - min);
        int x = chestLocation.getBlockX() + (int) Math.round(Math.cos(angle) * radius);
        int z = chestLocation.getBlockZ() + (int) Math.round(Math.sin(angle) * radius);
        int y = world.getHighestBlockYAt(x, z) + 1;
        Location spawnAt = new Location(world, x + 0.5, y, z + 0.5);
        Entity entity = world.spawnEntity(spawnAt, type);
        if (!(entity instanceof LivingEntity living)) {
            entity.remove();
            return;
        }
        living.setCustomName(ChatColor.RED.toString() + ChatColor.BOLD + "LootGuardians");
        living.setCustomNameVisible(true);
        living.setRemoveWhenFarAway(false);
        living.getPersistentDataContainer().set(guardianKey, PersistentDataType.BYTE, (byte) 1);
        guardianIds.add(living.getUniqueId());
        if (living instanceof Mob mob) {
            Player target = nearestPlayer(spawnAt);
            if (target != null) mob.setTarget(target);
        }
    }

    private Player nearestPlayer(Location location) {
        Player nearest = null;
        double best = Double.MAX_VALUE;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!player.getWorld().equals(location.getWorld())) continue;
            double distance = player.getLocation().distanceSquared(location);
            if (distance < best) {
                best = distance;
                nearest = player;
            }
        }
        return nearest;
    }

    private void checkGuardians() {
        if (!active) return;
        if (getConfig().getBoolean("performance.cancel-event-if-server-empty", true)
                && Bukkit.getOnlinePlayers().isEmpty()) {
            cancelActiveDrop(true);
            return;
        }
        guardianIds.removeIf(id -> {
            Entity entity = Bukkit.getEntity(id);
            return entity == null || !entity.isValid() || entity.isDead();
        });
        if (!guardianIds.isEmpty()) return;
        List<?> waves = getConfig().getList("drop.waves");
        if (waves != null && nextWave < waves.size()) spawnWave();
        else unlockChest();
    }

    private void unlockChest() {
        if (!active || unlocked) return;
        unlocked = true;
        if (guardianTask != null) {
            guardianTask.cancel();
            guardianTask = null;
        }
        broadcast("defeated", Map.of());
        World world = chestLocation.getWorld();
        world.playSound(chestLocation, Sound.BLOCK_CHEST_OPEN, 1.0f, 1.0f);
        world.spawnParticle(Particle.TOTEM_OF_UNDYING,
                chestLocation.clone().add(0.5, 0.8, 0.5),
                Math.max(1, getConfig().getInt("performance.particles-per-burst", 28)),
                0.5, 0.5, 0.5, 0.05);
        broadcast("unlocked", Map.of());
        active = false;
    }

    private void fillChest(Inventory inventory) {
        inventory.clear();
        int rolls = Math.max(1, getConfig().getInt("loot.rolls-per-chest", 5));
        for (int i = 0; i < rolls; i++) {
            ItemStack reward = rollReward();
            if (reward == null) continue;
            List<Integer> free = new ArrayList<>();
            for (int slot = 0; slot < inventory.getSize(); slot++) {
                if (inventory.getItem(slot) == null) free.add(slot);
            }
            if (free.isEmpty()) break;
            inventory.setItem(free.get(random.nextInt(free.size())), reward);
        }
    }

    private ItemStack rollReward() {
        List<Map<?, ?>> entries = getConfig().getMapList("loot.entries");
        int totalWeight = 0;
        for (Map<?, ?> entry : entries) totalWeight += number(entry.get("chance"), 0);
        if (totalWeight <= 0) {
            getLogger().warning("Loot table has no positive chance weights.");
            return null;
        }
        int roll = random.nextInt(totalWeight);
        Map<?, ?> selected = null;
        for (Map<?, ?> entry : entries) {
            roll -= number(entry.get("chance"), 0);
            if (roll < 0) {
                selected = entry;
                break;
            }
        }
        if (selected == null) return null;

        Material material = Material.matchMaterial(String.valueOf(selected.get("material")));
        if (material == null) {
            getLogger().warning("Invalid loot material: " + selected.get("material"));
            return null;
        }
        ItemStack item = new ItemStack(material, Math.max(1, number(selected.get("amount"), 1)));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            Object name = selected.get("name");
            if (name != null) meta.setDisplayName(color(String.valueOf(name)));
            Object lore = selected.get("lore");
            if (lore instanceof List<?> lines) {
                List<String> formatted = new ArrayList<>();
                for (Object line : lines) formatted.add(color(String.valueOf(line)));
                meta.setLore(formatted);
            }
            Object enchants = selected.get("enchantments");
            if (enchants instanceof List<?> list) {
                for (Object value : list) {
                    String[] pair = String.valueOf(value).split(":");
                    if (pair.length != 2) continue;
                    Enchantment enchantment = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(pair[0].toLowerCase(Locale.ROOT)));
                    if (enchantment == null) continue;
                    try {
                        meta.addEnchant(enchantment, Integer.parseInt(pair[1]), true);
                    } catch (NumberFormatException ignored) {
                        getLogger().warning("Invalid enchantment level: " + value);
                    }
                }
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private int number(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private void broadcast(String key, Map<String, String> replacements) {
        String message = getConfig().getString("messages." + key, "");
        for (Map.Entry<String, String> replacement : replacements.entrySet()) {
            message = message.replace(replacement.getKey(), replacement.getValue());
        }
        Bukkit.broadcastMessage(color(message));
    }

    private String color(String message) {
        return ChatColor.translateAlternateColorCodes('&', message);
    }

    private void removeGuardians() {
        for (UUID id : new HashSet<>(guardianIds)) {
            Entity entity = Bukkit.getEntity(id);
            if (entity != null && entity.isValid()) entity.remove();
        }
        guardianIds.clear();
    }

    private void removeFallingCrate() {
        if (fallingCrateId == null) return;
        Entity entity = Bukkit.getEntity(fallingCrateId);
        if (entity != null) entity.remove();
        fallingCrateId = null;
    }

    private void cancelActiveDrop(boolean removeChest) {
        if (guardianTask != null) {
            guardianTask.cancel();
            guardianTask = null;
        }
        removeGuardians();
        removeFallingCrate();
        if (removeChest && chestLocation != null && chestLocation.getBlock().getType() == Material.CHEST) {
            chestLocation.getBlock().setType(Material.AIR, false);
        }
        active = false;
        unlocked = false;
    }

    @EventHandler
    public void onChestBreak(BlockBreakEvent event) {
        if (!getConfig().getBoolean("drop.chest-protected", true) || chestLocation == null || unlocked) return;
        if (event.getBlock().getLocation().equals(chestLocation.getBlock().getLocation())) event.setCancelled(true);
    }

    @EventHandler
    public void onChestOpen(InventoryOpenEvent event) {
        if (unlocked || chestLocation == null) return;
        if (event.getInventory().getHolder() instanceof Chest chest
                && chest.getBlock().getLocation().equals(chestLocation.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onLastPlayerQuit(PlayerQuitEvent event) {
        // Bukkit removes the quitting player after this event; schedule a next-tick empty check.
        Bukkit.getScheduler().runTask(this, () -> {
            if (getConfig().getBoolean("performance.cancel-event-if-server-empty", true)
                    && Bukkit.getOnlinePlayers().isEmpty() && active) {
                cancelActiveDrop(true);
            }
        });
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("beknunairdrop.admin")) {
            sender.sendMessage(color("&cYou do not have permission."));
            return true;
        }
        if (args.length == 0) {
            sender.sendMessage(color("&e/airdrop <setspawn|start|stop|reload|status>"));
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "setspawn" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("This command can only be used in-game.");
                    return true;
                }
                center = player.getLocation().getBlock().getLocation();
                getConfig().set("spawn.world", center.getWorld().getName());
                getConfig().set("spawn.x", center.getX());
                getConfig().set("spawn.y", center.getY());
                getConfig().set("spawn.z", center.getZ());
                saveConfig();
                sender.sendMessage(color(getConfig().getString("messages.setspawn")));
            }
            case "start" -> {
                if (active) sender.sendMessage(color(getConfig().getString("messages.already-running")));
                else if (center == null) sender.sendMessage(color(getConfig().getString("messages.no-spawn")));
                else if (Bukkit.getOnlinePlayers().isEmpty()) sender.sendMessage(color(getConfig().getString("messages.no-player")));
                else {
                    startDrop();
                    sender.sendMessage(color(getConfig().getString("messages.started")));
                }
            }
            case "stop" -> {
                if (!active) sender.sendMessage(color(getConfig().getString("messages.not-running")));
                else {
                    cancelActiveDrop(true);
                    sender.sendMessage(color(getConfig().getString("messages.stopped")));
                }
            }
            case "reload" -> {
                reloadConfig();
                loadCenter();
                sender.sendMessage(color(getConfig().getString("messages.reloaded")));
            }
            case "status" -> sender.sendMessage(color(getConfig().getString("messages.status")
                    .replace("%status%", active ? "ACTIVE" : "IDLE")));
            default -> sender.sendMessage(color("&e/airdrop <setspawn|start|stop|reload|status>"));
        }
        return true;
    }
}
