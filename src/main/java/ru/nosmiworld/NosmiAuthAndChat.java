package ru.nosmiworld;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NosmiAuthAndChat extends JavaPlugin implements Listener {

    private File usersFile;
    private FileConfiguration usersConfig;
    private final Set<UUID> loggedIn = ConcurrentHashMap.newKeySet();
    private static final Pattern HEX_PATTERN = Pattern.compile("&#([A-Fa-f0-9]{6})");

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadUsers();
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("NosmiAuthAndChat v1.0 успешно запущен!");
    }

    private void loadUsers() {
        usersFile = new File(getDataFolder(), "users.yml");
        if (!usersFile.exists()) {
            try {
                usersFile.getParentFile().mkdirs();
                usersFile.createNewFile();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        usersConfig = YamlConfiguration.loadConfiguration(usersFile);
    }

    private void saveUsers() {
        try {
            usersConfig.save(usersFile);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private String hash(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return input;
        }
    }

    public boolean isAuthenticated(Player p) {
        return loggedIn.contains(p.getUniqueId());
    }
    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        loggedIn.remove(p.getUniqueId());

        if (getConfig().getBoolean("auth.teleport-to-spawn-on-join", true)) {
            p.teleport(p.getWorld().getSpawnLocation());
        }

        String key = p.getName().toLowerCase();
        boolean isReg = usersConfig.contains("users." + key);
        String prompt = getConfig().getString(isReg ? "messages.prompt-login" : "messages.prompt-register", "");

        p.sendMessage(color(prompt));
        p.showTitle(Title.title(
                color("&#FFAA00&lNOSMIWORLD"),
                color(isReg ? "&fВведите &a/login <пароль>" : "&fВведите &a/reg <пароль> <повтор>"),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(10), Duration.ofMillis(500))
        ));

        int timeout = getConfig().getInt("auth.timeout-seconds", 60);
        new BukkitRunnable() {
            int passed = 0;

            @Override
            public void run() {
                if (!p.isOnline() || isAuthenticated(p)) {
                    cancel();
                    return;
                }
                passed += 5;
                if (passed >= timeout) {
                    p.kick(color(getConfig().getString("messages.kick-timeout", "&cВремя вышло!")));
                    cancel();
                    return;
                }
                p.sendMessage(color(prompt));
            }
        }.runTaskTimer(this, 100L, 100L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        loggedIn.remove(event.getPlayer().getUniqueId());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = command.getName().toLowerCase();

        if (cmd.equals("nosmiauth")) {
            if (!sender.hasPermission("nosmiauth.admin")) return true;
            if (args.length >= 2 && args[0].equalsIgnoreCase("unregister")) {
                String targetKey = args[1].toLowerCase();
                if (!usersConfig.contains("users." + targetKey)) {
                    sender.sendMessage(color("&#FF0055[Auth] &cИгрок не зарегистрирован!"));
                    return true;
                }
                usersConfig.set("users." + targetKey, null);
                saveUsers();
                sender.sendMessage(color("&#00FF80[Auth] &fРегистрация игрока &#FFAA00" + args[1] + " &fудалена."));
                return true;
            }
            if (args.length >= 1 && args[0].equalsIgnoreCase("reload")) {
                reloadConfig();
                loadUsers();
                sender.sendMessage(color("&#00FF80[Auth] &fКонфигурация перезагружена!"));
                return true;
            }
            sender.sendMessage(color("&#FFAA00[Auth] &fКоманды: &e/nosmiauth unregister <ник> &7| &e/nosmiauth reload"));
            return true;
        }

        if (!(sender instanceof Player p)) return true;
        String key = p.getName().toLowerCase();
        int minLen = getConfig().getInt("auth.min-password-length", 4);
        int maxLen = getConfig().getInt("auth.max-password-length", 24);

        if (cmd.equals("register")) {
            if (isAuthenticated(p)) {
                p.sendMessage(color(getConfig().getString("messages.already-logged", "")));
                return true;
            }
            if (usersConfig.contains("users." + key)) {
                p.sendMessage(color(getConfig().getString("messages.already-registered", "")));
                return true;
            }
            if (args.length < 2) {
                p.sendMessage(color(getConfig().getString("messages.prompt-register", "")));
                return true;
            }
            if (args[0].length() < minLen || args[0].length() > maxLen) {
                p.sendMessage(color(getConfig().getString("messages.short-password", "")
                        .replace("%min%", String.valueOf(minLen)).replace("%max%", String.valueOf(maxLen))));
                return true;
            }
            if (!args[0].equals(args[1])) {
                p.sendMessage(color(getConfig().getString("messages.passwords-mismatch", "")));
                return true;
            }

            usersConfig.set("users." + key + ".password", hash(args[0]));
            usersConfig.set("users." + key + ".ip", p.getAddress() != null ? p.getAddress().getAddress().getHostAddress() : "unknown");
            saveUsers();

            loggedIn.add(p.getUniqueId());
            p.clearTitle();
            p.sendMessage(color(getConfig().getString("messages.success-register", "")));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
            return true;
        }

        if (cmd.equals("login")) {
            if (isAuthenticated(p)) {
                p.sendMessage(color(getConfig().getString("messages.already-logged", "")));
                return true;
            }
            if (!usersConfig.contains("users." + key)) {
                p.sendMessage(color(getConfig().getString("messages.not-registered", "")));
                return true;
            }
            if (args.length < 1) {
                p.sendMessage(color(getConfig().getString("messages.prompt-login", "")));
                return true;
            }
            String savedHash = usersConfig.getString("users." + key + ".password", "");
            if (!savedHash.equals(hash(args[0]))) {
                p.sendMessage(color(getConfig().getString("messages.wrong-password", "")));
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                return true;
            }

            loggedIn.add(p.getUniqueId());
            p.clearTitle();
            p.sendMessage(color(getConfig().getString("messages.success-login", "")));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
            return true;
        }

        if (cmd.equals("changepass")) {
            if (!isAuthenticated(p)) return true;
            if (args.length < 2) {
                p.sendMessage(color("&#FFAA00[Авторизация] &fИспользование: &a/changepass <старый_пароль> <новый_пароль>"));
                return true;
            }
            String savedHash = usersConfig.getString("users." + key + ".password", "");
            if (!savedHash.equals(hash(args[0]))) {
                p.sendMessage(color(getConfig().getString("messages.wrong-password", "")));
                return true;
            }
            if (args[1].length() < minLen || args[1].length() > maxLen) {
                p.sendMessage(color(getConfig().getString("messages.short-password", "")
                        .replace("%min%", String.valueOf(minLen)).replace("%max%", String.valueOf(maxLen))));
                return true;
            }
            usersConfig.set("users." + key + ".password", hash(args[1]));
            saveUsers();
            p.sendMessage(color(getConfig().getString("messages.pass-changed", "")));
            return true;
        }
        return true;
    }
    // Защита аккаунта до входа
    @EventHandler(priority = EventPriority.LOWEST)
    public void onMove(PlayerMoveEvent e) {
        if (!isAuthenticated(e.getPlayer())) {
            Location from = e.getFrom();
            Location to = e.getTo();
            if (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ()) {
                e.setTo(from);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreCommand(PlayerCommandPreprocessEvent e) {
        if (isAuthenticated(e.getPlayer())) return;
        String msg = e.getMessage().toLowerCase().trim();
        if (!msg.startsWith("/login ") && !msg.startsWith("/l ")
                && !msg.startsWith("/register ") && !msg.startsWith("/reg ")
                && !msg.equals("/login") && !msg.equals("/l")
                && !msg.equals("/register") && !msg.equals("/reg")) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(color("&#FF0055[Авторизация] &cСначала войдите в аккаунт!"));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent e) { if (!isAuthenticated(e.getPlayer())) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlace(BlockPlaceEvent e) { if (!isAuthenticated(e.getPlayer())) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent e) { if (!isAuthenticated(e.getPlayer())) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInvClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && !isAuthenticated(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && !isAuthenticated(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p && !isAuthenticated(p)) e.setCancelled(true);
    }

    // Чат как на FunTime: локальный (желтая L + зеленый текст) и глобальный с '!' (оранжевая G + курсив)
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent event) {
        Player sender = event.getPlayer();
        if (!isAuthenticated(sender)) {
            event.setCancelled(true);
            sender.sendMessage(color("&#FF0055[Авторизация] &cСначала войдите в аккаунт!"));
            return;
        }

        event.setCancelled(true);
        String rawMsg = event.getMessage();
        boolean isGlobal = rawMsg.startsWith("!");

        if (isGlobal) {
            rawMsg = rawMsg.substring(1).trim();
            if (rawMsg.isEmpty()) return;
        }

        String prefix = "";
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            try {
                Class<?> papi = Class.forName("me.clip.placeholderapi.PlaceholderAPI");
                prefix = (String) papi.getMethod("setPlaceholders", Player.class, String.class)
                        .invoke(null, sender, "%luckperms_prefix%");
                if (prefix == null || prefix.equals("%luckperms_prefix%")) prefix = "";
            } catch (Exception ignored) {}
        }

        String formatKey = isGlobal ? "chat.global-format" : "chat.local-format";
        String template = getConfig().getString(formatKey,
                isGlobal ? "&#FF8C00Ⓖ &r%prefix%&f%player% &8» &f&o%message%" : "&#FFD700Ⓛ &r%prefix%&f%player% &8» &a%message%");

        String safeMessage = sender.hasPermission("nosmichat.color") ? rawMsg : rawMsg.replace("&", "");
        String formatted = template
                .replace("%prefix%", prefix)
                .replace("%player%", sender.getName())
                .replace("%message%", safeMessage);

        Component finalComp = color(formatted);
        Bukkit.getConsoleSender().sendMessage(finalComp);

        if (isGlobal) {
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (isAuthenticated(online)) online.sendMessage(finalComp);
            }
        } else {
            double radius = getConfig().getDouble("chat.local-radius", 100.0);
            double radSq = radius * radius;
            int heardCount = 0;

            for (Player online : Bukkit.getOnlinePlayers()) {
                if (!isAuthenticated(online)) continue;
                if (online.getWorld().equals(sender.getWorld()) && online.getLocation().distanceSquared(sender.getLocation()) <= radSq) {
                    online.sendMessage(finalComp);
                    if (!online.equals(sender)) heardCount++;
                }
            }

            if (heardCount == 0) {
                String nobody = getConfig().getString("chat.nobody-heard", "");
                if (!nobody.isEmpty()) sender.sendMessage(color(nobody));
            }
        }
    }

    private Component color(String text) {
        if (text == null || text.isEmpty()) return Component.empty();
        Matcher matcher = HEX_PATTERN.matcher(text);
        StringBuilder buffer = new StringBuilder();
        while (matcher.find()) {
            String hex = matcher.group(1);
            StringBuilder replacement = new StringBuilder("§x");
            for (char c : hex.toCharArray()) {
                replacement.append('§').append(c);
            }
            matcher.appendReplacement(buffer, replacement.toString());
        }
        matcher.appendTail(buffer);
        return LegacyComponentSerializer.legacySection().deserialize(buffer.toString().replace('&', '§'));
    }
}
