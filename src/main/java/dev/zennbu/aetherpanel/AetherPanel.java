package dev.zennbu.aetherpanel;

import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class AetherPanel extends JavaPlugin implements Listener {
    private File auditFile;
    private YamlConfiguration audit;
    private long startedAt;
    private boolean maintenance;
    private BukkitTask maintenanceTask;

    private enum Menu { DASHBOARD, PLAYERS, PROFILE, MODERATION, SERVER, PERFORMANCE }

    private static final class PanelHolder implements InventoryHolder {
        private final Menu menu;
        private final UUID target;
        private Inventory inventory;

        private PanelHolder(Menu menu, UUID target) {
            this.menu = menu;
            this.target = target;
        }

        @Override public Inventory getInventory() { return inventory; }
        private void bind(Inventory inventory) { this.inventory = inventory; }
    }

    @Override
    public void onEnable() {
        startedAt = System.currentTimeMillis();
        saveDefaultConfig();
        loadAudit();
        maintenance = getConfig().getBoolean("maintenance.enabled", false);
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("AetherPanel enabled. OP-only administration is active.");
        if (maintenance) startMaintenanceGuard();
    }

    @Override
    public void onDisable() {
        if (maintenanceTask != null) maintenanceTask.cancel();
        saveAudit();
    }

    private void loadAudit() {
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        auditFile = new File(getDataFolder(), "audit.yml");
        audit = YamlConfiguration.loadConfiguration(auditFile);
        if (!audit.isList("entries")) audit.set("entries", new ArrayList<String>());
    }

    private void saveAudit() {
        if (audit == null || auditFile == null) return;
        try { audit.save(auditFile); }
        catch (IOException ex) { getLogger().severe("Could not save audit log: " + ex.getMessage()); }
    }

    private void logAction(String actor, String action, String target) {
        List<String> entries = audit.getStringList("entries");
        entries.add(0, Instant.now() + " | " + actor + " | " + action + (target == null ? "" : " | " + target));
        int limit = Math.max(25, getConfig().getInt("settings.audit-log-limit", 250));
        if (entries.size() > limit) entries = new ArrayList<>(entries.subList(0, limit));
        audit.set("entries", entries);
        saveAudit();
    }

    private boolean isAuthorized(Player player) {
        return player.isOp() && getConfig().getBoolean("settings.require-op", true);
    }

    private String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text);
    }

    private void message(Player player, String key) {
        player.sendMessage(color(getConfig().getString("messages.prefix", "&8[&bAetherPanel&8] "))
                + color(getConfig().getString("messages." + key, "&cAccess denied.")));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("AetherPanel is an in-game OP dashboard.");
            return true;
        }
        if (!isAuthorized(player)) {
            message(player, "no-permission");
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            maintenance = getConfig().getBoolean("maintenance.enabled", false);
            if (maintenance) startMaintenanceGuard();
            else if (maintenanceTask != null) maintenanceTask.cancel();
            player.sendMessage(color(getConfig().getString("messages.prefix", "&8[&bAetherPanel&8] "))
                    + color(getConfig().getString("messages.reloaded", "&aReloaded.")));
            logAction(player.getName(), "RELOAD_CONFIG", null);
            return true;
        }
        openDashboard(player);
        return true;
    }

    private Inventory createMenu(Player player, Menu menu, UUID target, String title) {
        PanelHolder holder = new PanelHolder(menu, target);
        Inventory inventory = Bukkit.createInventory(holder, 54, color(title));
        holder.bind(inventory);
        fill(inventory);
        return inventory;
    }

    private void fill(Inventory inventory) {
        ItemStack pane = item(Material.BLACK_STAINED_GLASS_PANE, "&8 ", List.of());
        for (int i = 0; i < inventory.getSize(); i++) inventory.setItem(i, pane);
    }

    private ItemStack item(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(color(name));
            meta.setLore(lore.stream().map(this::color).toList());
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private void put(Inventory inventory, int slot, Material material, String name, String... lore) {
        inventory.setItem(slot, item(material, name, List.of(lore)));
    }

    private String title(String path, String fallback) {
        return getConfig().getString("gui." + path, fallback);
    }

    private void openDashboard(Player player) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.DASHBOARD, null, title("dashboard-title", "&8AetherPanel &7» Dashboard"));
        double[] tps = Bukkit.getTPS();
        long usedMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1_048_576;
        long maxMb = Runtime.getRuntime().maxMemory() / 1_048_576;
        long uptime = Math.max(0, (System.currentTimeMillis() - startedAt) / 1000);
        put(inv, 10, Material.PLAYER_HEAD, "&b&lPlayer Management", "&7Online: &f" + Bukkit.getOnlinePlayers().size(), "&eClick to manage players");
        put(inv, 12, Material.COMPARATOR, "&d&lServer Control", "&7World, weather, time and maintenance", "&eClick to open");
        put(inv, 14, Material.WRITABLE_BOOK, "&6&lModeration Center", "&7Review recent staff actions", "&eClick to open");
        put(inv, 16, Material.BEACON, "&a&lPerformance Monitor", "&7TPS: &f" + formatTps(tps[0]), "&7Memory: &f" + usedMb + " / " + maxMb + " MB", "&eClick to inspect");
        put(inv, 31, Material.NETHER_STAR, "&b&lAETHERPANEL", "&7Premium server administration", "&7Uptime: &f" + formatDuration(uptime), "&7Online: &f" + Bukkit.getOnlinePlayers().size());
        put(inv, 49, Material.BARRIER, "&cClose", "&7Close this panel");
        player.openInventory(inv);
    }

    private String formatTps(double tps) {
        return String.format(Locale.US, "%.2f", Math.min(20.0, tps));
    }

    private String formatDuration(long seconds) {
        long h = seconds / 3600, m = (seconds % 3600) / 60, s = seconds % 60;
        return h + "h " + m + "m " + s + "s";
    }

    private void openPlayers(Player player, int page) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.PLAYERS, null, title("players-title", "&8AetherPanel &7» Players"));
        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        online.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        int pageSize = Math.max(1, Math.min(45, getConfig().getInt("settings.player-list-size", 45)));
        int start = page * pageSize;
        for (int i = 0; i < pageSize && start + i < online.size(); i++) {
            Player target = online.get(start + i);
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            if (meta != null) {
                meta.setOwningPlayer(target);
                meta.setDisplayName(color("&b" + target.getName()));
                meta.setLore(List.of(color("&7Ping: &f" + target.getPing() + "ms"),
                        color("&7Health: &f" + (int) Math.ceil(target.getHealth()) + "❤"),
                        color("&eClick to manage")));
                head.setItemMeta(meta);
            }
            inv.setItem(i, head);
        }
        put(inv, 45, Material.ARROW, "&ePrevious page");
        put(inv, 49, Material.BARRIER, "&cDashboard");
        put(inv, 53, Material.ARROW, "&eNext page");
        player.openInventory(inv);
    }

    private void openProfile(Player viewer, Player target) {
        if (!isAuthorized(viewer)) return;
        Inventory inv = createMenu(viewer, Menu.PROFILE, target.getUniqueId(),
                title("profile-title", "&8AetherPanel &7» Player Profile"));
        put(inv, 4, Material.PLAYER_HEAD, "&b&l" + target.getName(),
                "&7Health: &f" + (int) target.getHealth() + "/" + (int) target.getMaxHealth(),
                "&7Food: &f" + target.getFoodLevel(), "&7Ping: &f" + target.getPing() + "ms",
                "&7Gamemode: &f" + target.getGameMode().name());
        put(inv, 10, Material.CHEST, "&eView Inventory", "&7Inspect the player's inventory");
        put(inv, 11, Material.ENDER_CHEST, "&dView Ender Chest", "&7Inspect the player's Ender Chest");
        put(inv, 12, Material.CLOCK, "&bCycle Gamemode", "&7Current: &f" + target.getGameMode());
        put(inv, 13, Material.FEATHER, target.getAllowFlight() ? "&cDisable Flight" : "&aEnable Flight");
        put(inv, 14, Material.LIME_DYE, "&aToggle Vanish", "&7Toggle visibility for other players");
        put(inv, 15, Material.PACKED_ICE, "&bToggle Freeze", "&7Current: " + (target.getWalkSpeed() == 0 ? "&cFrozen" : "&aNormal"));
        put(inv, 16, Material.ENDER_PEARL, "&dTeleport To Player");
        put(inv, 19, Material.BARRIER, "&cKick Player", "&7Confirm in chat");
        put(inv, 20, Material.TNT, "&cTemporary Ban", "&7Uses configured duration");
        put(inv, 21, Material.BEDROCK, "&4Permanent Ban", "&7Confirm in chat");
        put(inv, 49, Material.ARROW, "&eBack to Players");
        viewer.openInventory(inv);
    }

    private void openModeration(Player player) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.MODERATION, null, title("moderation-title", "&8AetherPanel &7» Moderation"));
        List<String> entries = audit.getStringList("entries");
        for (int i = 0; i < Math.min(28, entries.size()); i++) {
            put(inv, i, Material.PAPER, "&fAction #" + (i + 1), "&7" + entries.get(i));
        }
        put(inv, 49, Material.ARROW, "&eBack to Dashboard");
        player.openInventory(inv);
    }

    private void openServer(Player player) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.SERVER, null, title("server-title", "&8AetherPanel &7» Server Control"));
        World world = player.getWorld();
        put(inv, 10, Material.CLOCK, "&bSet Day", "&7Set world time to morning");
        put(inv, 11, Material.CAMPFIRE, "&6Toggle Weather", "&7Current storm: &f" + world.hasStorm());
        put(inv, 12, Material.DIAMOND_SWORD, "&cCycle Difficulty", "&7Current: &f" + world.getDifficulty());
        put(inv, 14, Material.REDSTONE_BLOCK, maintenance ? "&cDisable Maintenance" : "&aEnable Maintenance",
                "&7Current: " + maintenance);
        put(inv, 16, Material.BELL, "&eBroadcast Announcement", "&7Sends a configured test announcement");
        put(inv, 49, Material.ARROW, "&eBack to Dashboard");
        player.openInventory(inv);
    }

    private void openPerformance(Player player) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.PERFORMANCE, null, title("performance-title", "&8AetherPanel &7» Performance"));
        double[] tps = Bukkit.getTPS();
        Runtime runtime = Runtime.getRuntime();
        long used = (runtime.totalMemory() - runtime.freeMemory()) / 1_048_576;
        long max = runtime.maxMemory() / 1_048_576;
        put(inv, 10, Material.CLOCK, "&bTPS (1m)", "&f" + formatTps(tps[0]));
        put(inv, 12, Material.REPEATER, "&dTPS (5m)", "&f" + formatTps(tps[1]));
        put(inv, 14, Material.COMPARATOR, "&dTPS (15m)", "&f" + formatTps(tps[2]));
        put(inv, 16, Material.LAPIS_BLOCK, "&aMemory", "&f" + used + " / " + max + " MB");
        put(inv, 31, Material.ARMOR_STAND, "&eEntity Snapshot",
                "&7Loaded worlds: &f" + Bukkit.getWorlds().size(),
                "&7Online players: &f" + Bukkit.getOnlinePlayers().size());
        put(inv, 49, Material.ARROW, "&eBack to Dashboard");
        player.openInventory(inv);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!(event.getView().getTopInventory().getHolder() instanceof PanelHolder holder)) return;
        event.setCancelled(true);
        if (!isAuthorized(player)) {
            if (getConfig().getBoolean("settings.close-menu-if-not-op", true)) player.closeInventory();
            message(player, "no-permission");
            return;
        }
        if (event.getClickedInventory() == null || event.getClickedInventory() != event.getView().getTopInventory()) return;
        int slot = event.getRawSlot();
        switch (holder.menu) {
            case DASHBOARD -> dashboardClick(player, slot);
            case PLAYERS -> playersClick(player, slot);
            case PROFILE -> profileClick(player, holder.target, slot);
            case MODERATION -> { if (slot == 49) openDashboard(player); }
            case SERVER -> serverClick(player, slot);
            case PERFORMANCE -> { if (slot == 49) openDashboard(player); }
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof PanelHolder) event.setCancelled(true);
    }

    private void dashboardClick(Player player, int slot) {
        switch (slot) {
            case 10 -> openPlayers(player, 0);
            case 12 -> openServer(player);
            case 14 -> openModeration(player);
            case 16 -> openPerformance(player);
            case 49 -> player.closeInventory();
        }
    }

    private void playersClick(Player player, int slot) {
        if (slot == 49) { openDashboard(player); return; }
        if (slot == 45 || slot == 53) return;
        if (slot < 0 || slot >= 45) return;
        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        online.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        if (slot < online.size()) openProfile(player, online.get(slot));
    }

    private void profileClick(Player admin, UUID targetId, int slot) {
        if (targetId == null) return;
        Player target = Bukkit.getPlayer(targetId);
        if (target == null) {
            admin.sendMessage(color("&cThat player is no longer online."));
            openPlayers(admin, 0);
            return;
        }
        switch (slot) {
            case 10 -> { admin.openInventory(target.getInventory()); logAction(admin.getName(), "VIEW_INVENTORY", target.getName()); }
            case 11 -> { admin.openInventory(target.getEnderChest()); logAction(admin.getName(), "VIEW_ENDER_CHEST", target.getName()); }
            case 12 -> {
                GameMode[] modes = GameMode.values();
                target.setGameMode(modes[(target.getGameMode().ordinal() + 1) % modes.length]);
                logAction(admin.getName(), "CHANGE_GAMEMODE", target.getName() + " -> " + target.getGameMode());
                openProfile(admin, target);
            }
            case 13 -> {
                target.setAllowFlight(!target.getAllowFlight());
                if (!target.getAllowFlight() && target.isFlying()) target.setFlying(false);
                logAction(admin.getName(), "TOGGLE_FLIGHT", target.getName());
                openProfile(admin, target);
            }
            case 14 -> {
                for (Player online : Bukkit.getOnlinePlayers()) {
                    if (online.equals(target)) continue;
                    if (target.isInvisible()) online.showPlayer(this, target);
                    else online.hidePlayer(this, target);
                }
                target.sendMessage(color("&7Your visibility state was changed by staff."));
                logAction(admin.getName(), "TOGGLE_VANISH", target.getName());
                openProfile(admin, target);
            }
            case 15 -> {
                boolean frozen = target.getWalkSpeed() == 0f;
                target.setWalkSpeed(frozen ? 0.2f : 0f);
                target.setFlySpeed(frozen ? 0.1f : 0f);
                logAction(admin.getName(), frozen ? "UNFREEZE" : "FREEZE", target.getName());
                openProfile(admin, target);
            }
            case 16 -> {
                admin.teleport(target);
                logAction(admin.getName(), "TELEPORT_TO", target.getName());
                openProfile(admin, target);
            }
            case 19 -> confirmPunishment(admin, target, "kick");
            case 20 -> confirmPunishment(admin, target, "tempban");
            case 21 -> confirmPunishment(admin, target, "ban");
            case 49 -> openPlayers(admin, 0);
        }
    }

    private void confirmPunishment(Player admin, Player target, String type) {
        String action = type.equals("kick") ? "KICK" : type.equals("tempban") ? "TEMPBAN" : "PERMANENT_BAN";
        if (type.equals("kick")) {
            target.kickPlayer(color("&cKicked by staff."));
        } else {
            Date expiry = type.equals("tempban")
                    ? Date.from(Instant.now().plusSeconds(Math.max(1, getConfig().getLong("settings.default-tempban-minutes", 60)) * 60))
                    : null;
            Bukkit.getBanList(BanList.Type.NAME).addBan(target.getName(), "Banned by staff.", expiry, admin.getName());
            target.kickPlayer(color("&cYou are banned from this server."));
        }
        logAction(admin.getName(), action, target.getName());
        admin.sendMessage(color("&a" + target.getName() + " processed: " + action));
        openPlayers(admin, 0);
    }

    private void serverClick(Player player, int slot) {
        World world = player.getWorld();
        switch (slot) {
            case 10 -> { world.setTime(1000); logAction(player.getName(), "SET_DAY", world.getName()); openServer(player); }
            case 11 -> { world.setStorm(!world.hasStorm()); logAction(player.getName(), "TOGGLE_WEATHER", world.getName()); openServer(player); }
            case 12 -> {
                Difficulty[] values = Difficulty.values();
                world.setDifficulty(values[(world.getDifficulty().ordinal() + 1) % values.length]);
                logAction(player.getName(), "CHANGE_DIFFICULTY", world.getName() + " -> " + world.getDifficulty());
                openServer(player);
            }
            case 14 -> {
                maintenance = !maintenance;
                getConfig().set("maintenance.enabled", maintenance);
                saveConfig();
                if (maintenance) startMaintenanceGuard();
                else if (maintenanceTask != null) maintenanceTask.cancel();
                logAction(player.getName(), maintenance ? "ENABLE_MAINTENANCE" : "DISABLE_MAINTENANCE", null);
                openServer(player);
            }
            case 16 -> {
                Bukkit.broadcastMessage(color("&8[&bAetherPanel&8] &fA server announcement test."));
                logAction(player.getName(), "BROADCAST_ANNOUNCEMENT", null);
            }
            case 49 -> openDashboard(player);
        }
    }

    private void startMaintenanceGuard() {
        if (maintenanceTask != null) maintenanceTask.cancel();
        maintenanceTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (!maintenance) return;
            String kickMessage = color(getConfig().getString("maintenance.kick-message", "&cMaintenance."));
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (!online.isOp()) online.kickPlayer(kickMessage);
            }
        }, 1L, 40L);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (maintenance && !event.getPlayer().isOp()) {
            Bukkit.getScheduler().runTask(this, () -> event.getPlayer().kickPlayer(
                    color(getConfig().getString("maintenance.kick-message", "&cMaintenance."))));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        // Reserved for future session-state cleanup.
    }
}
