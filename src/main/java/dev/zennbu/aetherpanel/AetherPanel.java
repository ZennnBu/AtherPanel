package dev.zennbu.aetherpanel;

import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.BanEntry;
import org.bukkit.plugin.Plugin;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class AetherPanel extends JavaPlugin implements Listener {
    private File auditFile;
    private YamlConfiguration audit;
    private File reportsFile;
    private YamlConfiguration reports;
    private long startedAt;
    private boolean maintenance;
    private BukkitTask maintenanceTask;
    private AetherProfiler profiler;

    private enum Menu { DASHBOARD, PLAYERS, PROFILE, CONFIRM, MODERATION, SERVER, PERFORMANCE, REPORTS, BANS, WORLDS, WORLD_DETAIL, PLUGINS, ANALYTICS, SETTINGS, SEARCH, BAN_HISTORY, REPORT_HISTORY }

    private final Set<UUID> vanishedPlayers = new HashSet<>();
    private final Map<UUID, float[]> frozenSpeeds = new HashMap<>();
    private final Set<UUID> inventoryInspectors = new HashSet<>();
    private final Map<UUID, Long> reportCooldowns = new HashMap<>();

    private static final class PanelHolder implements InventoryHolder {
        private final Menu menu;
        private final UUID target;
        private String action;
        private String data;
        private int page;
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
        loadReports();
        maintenance = getConfig().getBoolean("maintenance.enabled", false);
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().registerEvents(new AetherTools(this), this);
        profiler = new AetherProfiler(this);
        profiler.start();
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player online : Bukkit.getOnlinePlayers()) {
                if ((online.getOpenInventory().getTopInventory().getHolder() instanceof PanelHolder
                        || inventoryInspectors.contains(online.getUniqueId()))
                        && !isAuthorized(online)
                        && getConfig().getBoolean("settings.close-menu-if-not-op", true)) {
                    online.closeInventory();
                    inventoryInspectors.remove(online.getUniqueId());
                    message(online, "no-permission");
                }
            }
        }, 10L, 10L);
        getLogger().info("AetherPanel enabled. OP-only administration is active.");
        if (maintenance) startMaintenanceGuard();
    }

    @Override
    public void onDisable() {
        if (maintenanceTask != null) maintenanceTask.cancel();
        if (profiler != null) profiler.stop();
        for (Player player : Bukkit.getOnlinePlayers()) {
            float[] old = frozenSpeeds.get(player.getUniqueId());
            if (old != null) { player.setWalkSpeed(old[0]); player.setFlySpeed(old[1]); }
            for (Player viewer : Bukkit.getOnlinePlayers()) if (!viewer.equals(player)) viewer.showPlayer(this, player);
        }
        saveAudit();
    }

    private void loadAudit() {
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        auditFile = new File(getDataFolder(), "audit.yml");
        audit = YamlConfiguration.loadConfiguration(auditFile);
        if (!audit.isList("entries")) audit.set("entries", new ArrayList<String>());
    }

    private void loadReports() {
        reportsFile = new File(getDataFolder(), "reports.yml");
        reports = YamlConfiguration.loadConfiguration(reportsFile);
        if (!reports.isList("open")) reports.set("open", new ArrayList<String>());
        if (!reports.isList("resolved")) reports.set("resolved", new ArrayList<String>());
    }

    private void saveReports() {
        if (reports == null || reportsFile == null) return;
        try { reports.save(reportsFile); }
        catch (IOException ex) { getLogger().severe("Could not save reports: " + ex.getMessage()); }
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
        if (args.length > 0 && args[0].equalsIgnoreCase("report")) {
            if (args.length < 3) {
                player.sendMessage(color("&cUsage: /aetherpanel report <player> <reason>"));
                return true;
            }
            long now = System.currentTimeMillis();
            long last = reportCooldowns.getOrDefault(player.getUniqueId(), 0L);
            if (now - last < 30_000L) {
                player.sendMessage(color("&cPlease wait before submitting another report."));
                return true;
            }
            String target = args[1];
            String reason = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
            if (reason.length() > 180) reason = reason.substring(0, 180);
            List<String> open = reports.getStringList("open");
            if (open.size() >= 200) {
                player.sendMessage(color("&cThe report queue is full. Please contact staff directly."));
                return true;
            }
            open.add(0, Instant.now() + " | " + player.getName() + " -> " + target + " | " + reason);
            reportCooldowns.put(player.getUniqueId(), now);
            reports.set("open", open);
            saveReports();
            player.sendMessage(color("&aYour report has been sent to the staff team."));
            return true;
        }
        if (!isAuthorized(player)) {
            message(player, "no-permission");
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("find")) {
            if (args.length < 2) { player.sendMessage(color("&cUsage: /aetherpanel find <name>")); return true; }
            openSearch(player, String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)));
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
        inventoryInspectors.remove(player.getUniqueId());
        PanelHolder holder = new PanelHolder(menu, target);
        Inventory inventory = Bukkit.createInventory(holder, 54, color(title));
        holder.bind(inventory);
        fill(inventory);
        return inventory;
    }

    private void fill(Inventory inventory) {
        ItemStack filler = item(Material.BLACK_STAINED_GLASS_PANE, "&8 ", List.of());
        ItemStack cyan = item(Material.CYAN_STAINED_GLASS_PANE, "&b ", List.of());
        ItemStack purple = item(Material.PURPLE_STAINED_GLASS_PANE, "&5 ", List.of());
        ItemStack accent = item(Material.AMETHYST_SHARD, "&d ", List.of());
        int size = inventory.getSize();
        for (int slot = 0; slot < size; slot++) {
            int row = slot / 9;
            int column = slot % 9;
            boolean edge = row == 0 || row == 5 || column == 0 || column == 8;
            if (!edge) {
                inventory.setItem(slot, filler);
            } else if ((row == 0 || row == 5) && (column == 0 || column == 8)) {
                inventory.setItem(slot, accent);
            } else if ((row + column) % 2 == 0) {
                inventory.setItem(slot, cyan);
            } else {
                inventory.setItem(slot, purple);
            }
        }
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
        put(inv, 12, Material.COMPARATOR, "&d&lServer Control", "&7Weather, time and maintenance", "&eClick to open");
        put(inv, 14, Material.WRITABLE_BOOK, "&6&lModeration Center", "&7Staff actions and history", "&eClick to open");
        put(inv, 16, Material.BEACON, "&a&lPerformance Monitor", "&7TPS: &f" + formatTps(tps[0]), "&7Memory: &f" + usedMb + " / " + maxMb + " MB", "&eClick to inspect");
        put(inv, 28, Material.BOOK, "&e&lPlayer Reports", "&7Open reports: &f" + reports.getStringList("open").size(), "&eReview and resolve reports");
        put(inv, 30, Material.BARRIER, "&c&lBan Manager", "&7Review and remove active bans");
        put(inv, 32, Material.GRASS_BLOCK, "&a&lWorld Manager", "&7Manage loaded worlds");
        put(inv, 34, Material.COMMAND_BLOCK, "&d&lPlugin Overview", "&7Installed plugin status");
        put(inv, 38, Material.GOLD_INGOT, "&6&lStaff Analytics", "&7Staff action overview");
        put(inv, 40, Material.REPEATER, "&b&lPanel Settings", "&7Maintenance and panel options");
        put(inv, 42, Material.COMPARATOR, "&d&lPlugin Diagnostics", "&7Dependencies and metadata");
        put(inv, 44, Material.WRITABLE_BOOK, "&e&lConfig Studio", "&7Edit plugin YAML settings");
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
        PanelHolder holder = (PanelHolder) inv.getHolder();
        holder.page = Math.max(0, page);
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
        int pages = Math.max(1, (int) Math.ceil(online.size() / (double) pageSize));
        put(inv, 45, Material.ARROW, "&ePrevious page", page > 0 ? "&7Go to page " + page : "&8First page");
        put(inv, 49, Material.BARRIER, "&cDashboard", "&7Return to main menu");
        put(inv, 53, Material.ARROW, "&eNext page", page + 1 < pages ? "&7Go to page " + (page + 2) : "&8Last page");
        put(inv, 47, Material.MAP, "&bPage " + (page + 1) + "/" + pages, "&7Online players: &f" + online.size());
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
        put(inv, 14, Material.LIME_DYE, vanishedPlayers.contains(target.getUniqueId()) ? "&cDisable Vanish" : "&aEnable Vanish", "&7Toggle visibility for other players");
        put(inv, 15, Material.PACKED_ICE, "&bToggle Freeze", "&7Current: " + (frozenSpeeds.containsKey(target.getUniqueId()) ? "&cFrozen" : "&aNormal"));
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
        put(inv, 45, Material.CLOCK, "&eBan History", "&7Review past ban and unban actions");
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
        int chunks = 0;
        int entities = 0;
        for (World world : Bukkit.getWorlds()) {
            chunks += world.getLoadedChunks().length;
            entities += world.getEntities().size();
        }
        double heapPercent = max <= 0 ? 0.0 : (used * 100.0 / max);
        put(inv, 20, Material.MAP, "&bLoaded Chunks", "&f" + chunks);
        put(inv, 22, Material.IRON_BLOCK, "&dLoaded Entities", "&f" + entities);
        put(inv, 24, Material.COMPARATOR, "&e&lPlugin Profiler", "&7Runtime footprint and tick analysis", "&eClick to inspect");
        put(inv, 31, Material.ARMOR_STAND, "&eServer Snapshot",
                "&7Loaded worlds: &f" + Bukkit.getWorlds().size(),
                "&7Online players: &f" + Bukkit.getOnlinePlayers().size(),
                "&7Heap usage: &f" + String.format(Locale.US, "%.1f%%", heapPercent),
                "&7Uptime: &f" + formatDuration(Math.max(0, (System.currentTimeMillis() - startedAt) / 1000)));
        put(inv, 49, Material.ARROW, "&eBack to Dashboard");
        player.openInventory(inv);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!(event.getView().getTopInventory().getHolder() instanceof PanelHolder holder)) {
            if (inventoryInspectors.contains(player.getUniqueId()) && !isAuthorized(player)) {
                event.setCancelled(true);
                player.closeInventory();
                inventoryInspectors.remove(player.getUniqueId());
                message(player, "no-permission");
            }
            return;
        }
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
            case PLAYERS -> playersClick(player, holder.page, slot);
            case PROFILE -> profileClick(player, holder.target, slot);
            case CONFIRM -> confirmClick(player, holder.target, holder.action, slot);
            case MODERATION -> { if (slot == 45) openBanHistory(player, 0); else if (slot == 49) openDashboard(player); }
            case SERVER -> serverClick(player, slot);
            case PERFORMANCE -> { if (slot == 24) profiler.open(player); else if (slot == 49) openDashboard(player); }
            case REPORTS -> reportsClick(player, slot);
            case BANS -> bansClick(player, holder.page, slot);
            case WORLDS -> worldsClick(player, slot);
            case WORLD_DETAIL -> worldDetailClick(player, holder.data, slot);
            case PLUGINS -> { if (slot == 49) openDashboard(player); }
            case ANALYTICS -> { if (slot == 49) openDashboard(player); }
            case SETTINGS -> settingsClick(player, slot);
            case SEARCH -> { if (slot == 49) openDashboard(player); else searchClick(player, holder.data, slot); }
            case BAN_HISTORY -> banHistoryClick(player, holder.page, slot);
            case REPORT_HISTORY -> reportHistoryClick(player, holder.page, slot);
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
            case 24 -> profiler.open(player);
            case 28 -> openReports(player);
            case 30 -> openBans(player, 0);
            case 32 -> openWorlds(player);
            case 34 -> openPlugins(player);
            case 38 -> openAnalytics(player);
            case 40 -> openSettings(player);
            case 42 -> AetherTools.openDiagnostics(player);
            case 44 -> AetherTools.openConfigStudio(player);
            case 49 -> player.closeInventory();
        }
    }

    private void playersClick(Player player, int page, int slot) {
        if (slot == 49) { openDashboard(player); return; }
        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        online.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        int pageSize = Math.max(1, Math.min(45, getConfig().getInt("settings.player-list-size", 45)));
        int pages = Math.max(1, (int) Math.ceil(online.size() / (double) pageSize));
        if (slot == 45) { if (page > 0) openPlayers(player, page - 1); return; }
        if (slot == 53) { if (page + 1 < pages) openPlayers(player, page + 1); return; }
        if (slot < 0 || slot >= pageSize) return;
        int index = page * pageSize + slot;
        if (index < online.size()) openProfile(player, online.get(index));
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
            case 10 -> { inventoryInspectors.add(admin.getUniqueId()); admin.openInventory(target.getInventory()); logAction(admin.getName(), "VIEW_INVENTORY", target.getName()); }
            case 11 -> { inventoryInspectors.add(admin.getUniqueId()); admin.openInventory(target.getEnderChest()); logAction(admin.getName(), "VIEW_ENDER_CHEST", target.getName()); }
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
                UUID id = target.getUniqueId();
                boolean nowVanished;
                if (vanishedPlayers.remove(id)) {
                    for (Player online : Bukkit.getOnlinePlayers()) if (!online.equals(target)) online.showPlayer(this, target);
                    nowVanished = false;
                } else {
                    vanishedPlayers.add(id);
                    for (Player online : Bukkit.getOnlinePlayers()) if (!online.equals(target)) online.hidePlayer(this, target);
                    nowVanished = true;
                }
                target.sendMessage(color(nowVanished ? "&7You are now hidden from other players." : "&7You are visible again."));
                logAction(admin.getName(), "TOGGLE_VANISH", target.getName() + " -> " + nowVanished);
                openProfile(admin, target);
            }
            case 15 -> {
                UUID id = target.getUniqueId();
                boolean nowFrozen;
                if (frozenSpeeds.containsKey(id)) {
                    float[] old = frozenSpeeds.remove(id);
                    target.setWalkSpeed(old[0]);
                    target.setFlySpeed(old[1]);
                    nowFrozen = false;
                } else {
                    frozenSpeeds.put(id, new float[]{target.getWalkSpeed(), target.getFlySpeed()});
                    target.setWalkSpeed(0f);
                    target.setFlySpeed(0f);
                    nowFrozen = true;
                }
                logAction(admin.getName(), nowFrozen ? "FREEZE" : "UNFREEZE", target.getName());
                openProfile(admin, target);
            }
            case 16 -> {
                admin.teleport(target);
                logAction(admin.getName(), "TELEPORT_TO", target.getName());
                openProfile(admin, target);
            }
            case 19 -> openConfirmation(admin, target, "kick");
            case 20 -> openConfirmation(admin, target, "tempban");
            case 21 -> openConfirmation(admin, target, "ban");
            case 49 -> openPlayers(admin, 0);
        }
    }

    private void openConfirmation(Player admin, Player target, String action) {
        if (!isAuthorized(admin)) return;
        Inventory inv = createMenu(admin, Menu.CONFIRM, target.getUniqueId(), "&8AetherPanel &7» Confirm Action");
        ((PanelHolder) inv.getHolder()).action = action;
        put(inv, 22, Material.PLAYER_HEAD, "&e" + target.getName(), "&7Requested action: &f" + action.toUpperCase(Locale.ROOT), "&cThis action cannot be undone from this menu.");
        put(inv, 29, Material.RED_CONCRETE, "&c&lConfirm " + action.toUpperCase(Locale.ROOT), "&7Execute this action");
        put(inv, 33, Material.LIME_CONCRETE, "&aCancel", "&7Return to player profile");
        admin.openInventory(inv);
    }

    private void confirmClick(Player admin, UUID targetId, String action, int slot) {
        if (slot == 33) {
            Player target = targetId == null ? null : Bukkit.getPlayer(targetId);
            if (target == null) openPlayers(admin, 0); else openProfile(admin, target);
            return;
        }
        if (slot != 29 || action == null || targetId == null) return;
        Player target = Bukkit.getPlayer(targetId);
        if (target == null) { admin.sendMessage(color("&cThat player is no longer online.")); openPlayers(admin, 0); return; }
        executePunishment(admin, target, action);
    }

    private void executePunishment(Player admin, Player target, String type) {
        if (!isAuthorized(admin)) return;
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


    private void openReports(Player player) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.REPORTS, null, "&8AetherPanel &7» Reports");
        List<String> open = reports.getStringList("open");
        for (int i = 0; i < Math.min(45, open.size()); i++)
            put(inv, i, Material.PAPER, "&eReport #" + (i + 1), "&7" + open.get(i), "&aClick to mark resolved");
        put(inv, 45, Material.MAP, "&bOpen: " + open.size());
        put(inv, 47, Material.BOOK, "&eResolved Report History", "&7View previously resolved reports");
        put(inv, 49, Material.ARROW, "&eBack to Dashboard");
        player.openInventory(inv);
    }

    private void reportsClick(Player player, int slot) {
        if (slot == 49) { openDashboard(player); return; }
        if (slot == 47) { openReportHistory(player, 0); return; }
        List<String> open = reports.getStringList("open");
        if (slot < 0 || slot >= open.size() || slot >= 45) return;
        String resolved = open.remove(slot);
        List<String> done = reports.getStringList("resolved");
        done.add(0, Instant.now() + " | RESOLVED BY " + player.getName() + " | " + resolved);
        reports.set("open", open);
        reports.set("resolved", done);
        saveReports();
        logAction(player.getName(), "RESOLVE_REPORT", resolved);
        openReports(player);
    }


    private void openBanHistory(Player player, int page) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.BAN_HISTORY, null, "&8AetherPanel &7» Ban History");
        PanelHolder holder = (PanelHolder) inv.getHolder();
        holder.page = page;
        List<String> history = audit.getStringList("entries").stream()
                .filter(line -> line.toUpperCase(Locale.ROOT).contains("BAN") || line.toUpperCase(Locale.ROOT).contains("UNBAN"))
                .toList();
        for (int i = 0; i < 45 && page * 45 + i < history.size(); i++)
            put(inv, i, Material.PAPER, "&cRecord #" + (page * 45 + i + 1), "&7" + history.get(page * 45 + i));
        int pages = Math.max(1, (int) Math.ceil(history.size() / 45.0));
        put(inv, 45, Material.ARROW, "&ePrevious");
        put(inv, 47, Material.MAP, "&bPage " + (page + 1) + "/" + pages, "&7Records: " + history.size());
        put(inv, 49, Material.ARROW, "&eBack to Moderation");
        put(inv, 53, Material.ARROW, "&eNext");
        player.openInventory(inv);
    }

    private void banHistoryClick(Player player, int page, int slot) {
        if (slot == 49) { openModeration(player); return; }
        List<String> history = audit.getStringList("entries").stream()
                .filter(line -> line.toUpperCase(Locale.ROOT).contains("BAN") || line.toUpperCase(Locale.ROOT).contains("UNBAN"))
                .toList();
        int pages = Math.max(1, (int) Math.ceil(history.size() / 45.0));
        if (slot == 45) { if (page > 0) openBanHistory(player, page - 1); return; }
        if (slot == 53) { if (page + 1 < pages) openBanHistory(player, page + 1); }
    }

    private void openReportHistory(Player player, int page) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.REPORT_HISTORY, null, "&8AetherPanel &7» Resolved Reports");
        PanelHolder holder = (PanelHolder) inv.getHolder();
        holder.page = page;
        List<String> done = reports.getStringList("resolved");
        for (int i = 0; i < 45 && page * 45 + i < done.size(); i++)
            put(inv, i, Material.WRITABLE_BOOK, "&aResolved #" + (page * 45 + i + 1), "&7" + done.get(page * 45 + i));
        int pages = Math.max(1, (int) Math.ceil(done.size() / 45.0));
        put(inv, 45, Material.ARROW, "&ePrevious");
        put(inv, 47, Material.MAP, "&bPage " + (page + 1) + "/" + pages, "&7Resolved: " + done.size());
        put(inv, 49, Material.ARROW, "&eBack to Reports");
        put(inv, 53, Material.ARROW, "&eNext");
        player.openInventory(inv);
    }

    private void reportHistoryClick(Player player, int page, int slot) {
        if (slot == 49) { openReports(player); return; }
        int pages = Math.max(1, (int) Math.ceil(reports.getStringList("resolved").size() / 45.0));
        if (slot == 45) { if (page > 0) openReportHistory(player, page - 1); return; }
        if (slot == 53 && page + 1 < pages) openReportHistory(player, page + 1);
    }

    private void openBans(Player player, int page) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.BANS, null, "&8AetherPanel &7» Ban Manager");
        PanelHolder holder = (PanelHolder) inv.getHolder();
        holder.page = Math.max(0, page);
        List<BanEntry> entries = new ArrayList<>(Bukkit.getBanList(BanList.Type.NAME).getBanEntries());
        entries.sort((a, b) -> String.valueOf(a.getTarget()).compareToIgnoreCase(String.valueOf(b.getTarget())));
        for (int i = 0; i < 45 && page * 45 + i < entries.size(); i++) {
            BanEntry entry = entries.get(page * 45 + i);
            put(inv, i, Material.RED_DYE, "&c" + entry.getTarget(),
                    "&7Reason: &f" + (entry.getReason() == null ? "Not specified" : entry.getReason()),
                    "&7Expires: &f" + (entry.getExpiration() == null ? "Never" : entry.getExpiration()),
                    "&eClick to unban");
        }
        int pages = Math.max(1, (int) Math.ceil(entries.size() / 45.0));
        put(inv, 45, Material.ARROW, "&ePrevious");
        put(inv, 47, Material.MAP, "&bPage " + (page + 1) + "/" + pages, "&7Active bans: " + entries.size());
        put(inv, 49, Material.BARRIER, "&cDashboard");
        put(inv, 53, Material.ARROW, "&eNext");
        player.openInventory(inv);
    }

    private void bansClick(Player player, int page, int slot) {
        if (slot == 49) { openDashboard(player); return; }
        List<BanEntry> entries = new ArrayList<>(Bukkit.getBanList(BanList.Type.NAME).getBanEntries());
        entries.sort((a, b) -> String.valueOf(a.getTarget()).compareToIgnoreCase(String.valueOf(b.getTarget())));
        int pages = Math.max(1, (int) Math.ceil(entries.size() / 45.0));
        if (slot == 45) { if (page > 0) openBans(player, page - 1); return; }
        if (slot == 53) { if (page + 1 < pages) openBans(player, page + 1); return; }
        int index = page * 45 + slot;
        if (slot < 0 || slot >= 45 || index >= entries.size()) return;
        String name = String.valueOf(entries.get(index).getTarget());
        Bukkit.getBanList(BanList.Type.NAME).pardon(name);
        logAction(player.getName(), "UNBAN", name);
        player.sendMessage(color("&aUnbanned &f" + name));
        openBans(player, page);
    }


    private void openWorlds(Player player) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.WORLDS, null, "&8AetherPanel &7» World Manager");
        List<World> worlds = Bukkit.getWorlds();
        for (int i = 0; i < Math.min(45, worlds.size()); i++) {
            World world = worlds.get(i);
            put(inv, i, Material.GRASS_BLOCK, "&a" + world.getName(),
                    "&7Players: &f" + world.getPlayers().size(),
                    "&7Entities: &f" + world.getEntities().size(),
                    "&7Difficulty: &f" + world.getDifficulty(), "&eClick to manage");
        }
        put(inv, 49, Material.ARROW, "&eBack to Dashboard");
        player.openInventory(inv);
    }

    private void worldsClick(Player player, int slot) {
        if (slot == 49) { openDashboard(player); return; }
        List<World> worlds = Bukkit.getWorlds();
        if (slot >= 0 && slot < worlds.size() && slot < 45) openWorldDetail(player, worlds.get(slot));
    }

    private void openWorldDetail(Player player, World world) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.WORLD_DETAIL, null, "&8World » " + world.getName());
        ((PanelHolder) inv.getHolder()).data = world.getName();
        put(inv, 10, Material.CLOCK, "&bSet Day", "&7Set time to morning");
        put(inv, 11, Material.ENDER_EYE, "&dSet Night", "&7Set time to night");
        put(inv, 12, Material.WATER_BUCKET, "&9Toggle Rain", "&7Current: " + world.hasStorm());
        put(inv, 14, Material.DIAMOND_SWORD, "&cCycle Difficulty", "&7Current: " + world.getDifficulty());
        put(inv, 16, Material.DAYLIGHT_DETECTOR, "&eDaylight Cycle", "&7Currently: " + world.getGameRuleValue(GameRule.DO_DAYLIGHT_CYCLE));
        put(inv, 31, Material.BOOK, "&fWorld Snapshot", "&7Players: " + world.getPlayers().size(),
                "&7Entities: " + world.getEntities().size(), "&7Time: " + world.getTime());
        put(inv, 49, Material.ARROW, "&eBack to Worlds");
        player.openInventory(inv);
    }

    private void worldDetailClick(Player player, String worldName, int slot) {
        World world = worldName == null ? null : Bukkit.getWorld(worldName);
        if (slot == 49) { openWorlds(player); return; }
        if (world == null) { player.sendMessage(color("&cWorld is no longer loaded.")); openWorlds(player); return; }
        switch (slot) {
            case 10 -> { world.setTime(1000); logAction(player.getName(), "WORLD_SET_DAY", worldName); }
            case 11 -> { world.setTime(13000); logAction(player.getName(), "WORLD_SET_NIGHT", worldName); }
            case 12 -> { world.setStorm(!world.hasStorm()); logAction(player.getName(), "WORLD_WEATHER", worldName); }
            case 14 -> {
                Difficulty[] values = Difficulty.values();
                world.setDifficulty(values[(world.getDifficulty().ordinal() + 1) % values.length]);
                logAction(player.getName(), "WORLD_DIFFICULTY", worldName + " -> " + world.getDifficulty());
            }
            case 16 -> {
                Boolean current = world.getGameRuleValue(GameRule.DO_DAYLIGHT_CYCLE);
                world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, !Boolean.TRUE.equals(current));
                logAction(player.getName(), "WORLD_DAYLIGHT_CYCLE", worldName);
            }
        }
        openWorldDetail(player, world);
    }


    private void openPlugins(Player player) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.PLUGINS, null, "&8AetherPanel &7» Plugin Overview");
        Plugin[] plugins = Bukkit.getPluginManager().getPlugins();
        java.util.Arrays.sort(plugins, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (int i = 0; i < Math.min(45, plugins.length); i++) {
            Plugin plugin = plugins[i];
            put(inv, i, plugin.isEnabled() ? Material.LIME_DYE : Material.GRAY_DYE,
                    (plugin.isEnabled() ? "&a" : "&c") + plugin.getName(),
                    "&7Version: &f" + plugin.getDescription().getVersion(),
                    "&7Status: " + (plugin.isEnabled() ? "&aEnabled" : "&cDisabled"),
                    "&8Read-only safety view");
        }
        put(inv, 47, Material.MAP, "&bPlugins: " + plugins.length, "&7This view does not unload plugins.");
        put(inv, 49, Material.ARROW, "&eBack to Dashboard");
        player.openInventory(inv);
    }

    private void openAnalytics(Player player) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.ANALYTICS, null, "&8AetherPanel &7» Staff Analytics");
        Map<String, Integer> counts = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String line : audit.getStringList("entries")) {
            String[] parts = line.split(" \\| ", 4);
            if (parts.length >= 3) counts.merge(parts[1], 1, Integer::sum);
        }
        int slot = 10;
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (slot >= 45) break;
            put(inv, slot++, Material.PLAYER_HEAD, "&b" + entry.getKey(), "&7Recorded actions: &f" + entry.getValue());
        }
        put(inv, 47, Material.PAPER, "&eTotal logged actions: " + audit.getStringList("entries").size());
        put(inv, 49, Material.ARROW, "&eBack to Dashboard");
        player.openInventory(inv);
    }

    private void openSettings(Player player) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.SETTINGS, null, "&8AetherPanel &7» Settings");
        put(inv, 11, Material.REDSTONE_BLOCK, maintenance ? "&cMaintenance: ON" : "&aMaintenance: OFF",
                "&7Toggle maintenance mode");
        put(inv, 13, Material.BOOK, "&bAudit Log Limit", "&7Current: " + getConfig().getInt("settings.audit-log-limit", 250),
                "&7Click to cycle 250 / 500 / 1000");
        put(inv, 15, Material.IRON_DOOR, getConfig().getBoolean("settings.close-menu-if-not-op", true)
                ? "&aClose GUI on OP loss: ON" : "&cClose GUI on OP loss: OFF",
                "&7Security response if OP is removed");
        put(inv, 17, Material.CLOCK, "&bDefault Tempban Duration", "&7Current: " + getConfig().getInt("settings.default-tempban-minutes", 60) + " minutes",
                "&7Click to cycle 30 / 60 / 180 / 1440");
        put(inv, 22, Material.CHEST, "&dPlayer List Page Size", "&7Current: " + getConfig().getInt("settings.player-list-size", 45),
                "&7Click to cycle 27 / 36 / 45");
        put(inv, 49, Material.ARROW, "&eBack to Dashboard");
        player.openInventory(inv);
    }

    private void settingsClick(Player player, int slot) {
        switch (slot) {
            case 11 -> {
                maintenance = !maintenance;
                getConfig().set("maintenance.enabled", maintenance);
                saveConfig();
                if (maintenance) startMaintenanceGuard();
                else if (maintenanceTask != null) maintenanceTask.cancel();
                logAction(player.getName(), maintenance ? "ENABLE_MAINTENANCE" : "DISABLE_MAINTENANCE", null);
                openSettings(player);
            }
            case 13 -> {
                int current = getConfig().getInt("settings.audit-log-limit", 250);
                int next = current < 500 ? 500 : current < 1000 ? 1000 : 250;
                getConfig().set("settings.audit-log-limit", next);
                saveConfig();
                logAction(player.getName(), "CHANGE_AUDIT_LIMIT", String.valueOf(next));
                openSettings(player);
            }
            case 15 -> {
                boolean next = !getConfig().getBoolean("settings.close-menu-if-not-op", true);
                getConfig().set("settings.close-menu-if-not-op", next);
                saveConfig();
                logAction(player.getName(), "CHANGE_OP_LOSS_GUI_POLICY", String.valueOf(next));
                openSettings(player);
            }
            case 17 -> {
                int current = getConfig().getInt("settings.default-tempban-minutes", 60);
                int next = current < 60 ? 60 : current < 180 ? 180 : current < 1440 ? 1440 : 30;
                getConfig().set("settings.default-tempban-minutes", next);
                saveConfig();
                logAction(player.getName(), "CHANGE_TEMPBAN_DURATION", String.valueOf(next));
                openSettings(player);
            }
            case 22 -> {
                int current = getConfig().getInt("settings.player-list-size", 45);
                int next = current < 36 ? 36 : current < 45 ? 45 : 27;
                getConfig().set("settings.player-list-size", next);
                saveConfig();
                logAction(player.getName(), "CHANGE_PLAYER_PAGE_SIZE", String.valueOf(next));
                openSettings(player);
            }
            case 49 -> openDashboard(player);
        }
    }

    private void openSearch(Player player, String query) {
        if (!isAuthorized(player)) return;
        Inventory inv = createMenu(player, Menu.SEARCH, null, "&8AetherPanel &7» Search");
        PanelHolder holder = (PanelHolder) inv.getHolder();
        holder.data = query.toLowerCase(Locale.ROOT);
        List<Player> matches = Bukkit.getOnlinePlayers().stream()
                .map(Player.class::cast)
                .filter(target -> target.getName().toLowerCase(Locale.ROOT).contains(holder.data))
                .sorted((a, b) -> a.getName().compareToIgnoreCase(b.getName())).toList();
        for (int i = 0; i < Math.min(45, matches.size()); i++) {
            Player target = matches.get(i);
            put(inv, i, Material.PLAYER_HEAD, "&b" + target.getName(),
                    "&7Ping: " + target.getPing() + "ms", "&eClick to open profile");
        }
        put(inv, 47, Material.MAP, "&bMatches: " + matches.size(), "&7Query: " + query);
        put(inv, 49, Material.ARROW, "&eBack to Dashboard");
        player.openInventory(inv);
    }

    private void searchClick(Player player, String query, int slot) {
        if (query == null || slot < 0 || slot >= 45) return;
        List<Player> matches = Bukkit.getOnlinePlayers().stream()
                .map(Player.class::cast)
                .filter(target -> target.getName().toLowerCase(Locale.ROOT).contains(query))
                .sorted((a, b) -> a.getName().compareToIgnoreCase(b.getName())).toList();
        if (slot < matches.size()) openProfile(player, matches.get(slot));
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
        Player joining = event.getPlayer();
        if (vanishedPlayers.contains(joining.getUniqueId())) {
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                if (!viewer.equals(joining)) viewer.hidePlayer(this, joining);
            }
        }
        for (UUID hiddenId : vanishedPlayers) {
            Player hidden = Bukkit.getPlayer(hiddenId);
            if (hidden != null && !hidden.equals(joining)) joining.hidePlayer(this, hidden);
        }
        if (maintenance && !joining.isOp()) {
            Bukkit.getScheduler().runTask(this, () -> event.getPlayer().kickPlayer(
                    color(getConfig().getString("maintenance.kick-message", "&cMaintenance."))));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        // Reserved for future session-state cleanup.
    }
}
