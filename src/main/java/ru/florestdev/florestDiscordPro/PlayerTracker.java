package ru.florestdev.florestDiscordPro;

import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.model.user.User;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.security.SecureRandom;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public class PlayerTracker implements Listener {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final Pattern HEX_GRADIENT_PATTERN = Pattern.compile("(?i)&#[0-9A-F]{6}");
    private static final Pattern MC_FORMAT_PATTERN = Pattern.compile("(?i)[§&][0-9A-FK-OR]");

    private final FlorestDiscordPro plugin;
    private final Methods methods;
    private final Map<UUID, TwoFactorDatabase.TwoFactorData> preLoginCache = new ConcurrentHashMap<>();

    public PlayerTracker(FlorestDiscordPro plugin, Methods methods) {
        this.plugin = plugin;
        this.methods = methods;
    }

    public void register() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getLogger().info("PlayerTracker (Discord) зарегистрирован");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        TwoFactorDatabase.TwoFactorData data = plugin.getTwoFactorDatabase()
                .getByPlayer(event.getUniqueId(), event.getName());
        if (data != null) {
            preLoginCache.put(event.getUniqueId(), data);
        } else {
            preLoginCache.remove(event.getUniqueId());
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        String channelId = plugin.getConfig().getString("discord_channel_id");

        TwoFactorDatabase.TwoFactorData cached = preLoginCache.remove(uuid);
        if (cached != null) {
            handleTwoFactorJoin(player, cached);
        } else {
            Sched.runAsync(plugin, () -> {
                TwoFactorDatabase.TwoFactorData loaded = plugin.getTwoFactorDatabase()
                        .getByPlayer(uuid, player.getName());
                if (loaded != null && loaded.enabled) {
                    Sched.runAtEntity(plugin, player, () -> {
                        if (player.isOnline()) {
                            handleTwoFactorJoin(player, loaded);
                        }
                    });
                }
            });
        }

        if (plugin.getConfig().getBoolean("join_leave.enabled", true)) {
            String message = plugin.getConfig().getString("join_leave.human_joined", "**{user}** зашёл на сервер.")
                    .replace("{user}", player.getName());

            if (plugin.getConfig().getBoolean("support_prefix")) {
                message = message.replace("{prefix}", getPlayerPrefix(player));
            } else {
                message = message.replace("{prefix}", "");
            }

            methods.sendDiscordMessage(channelId, message);
        }

        try {
            if (plugin.getDiscordManager() != null && plugin.getDiscordManager().getJda() != null) {
                plugin.getDiscordManager().getJda().getPresence().setActivity(
                        Activity.playing(plugin.getConfig().getString("bot_status.activity_text", "FlorestWorld")
                                .replace("{online}", String.valueOf(plugin.getServer().getOnlinePlayers().size())))
                );
            }
        } catch (Exception ignored) {
        }

        updateChannelDescription();
    }

    private void handleTwoFactorJoin(Player player, TwoFactorDatabase.TwoFactorData data) {
        if (!data.enabled) return;

        if (data.isBlocked(3, 600_000L)) {
            player.kickPlayer("§cСлишком много попыток. Подождите 10 минут.");
            return;
        }

        plugin.getTwoFactorHandler().freezePlayer(player);

        UUID uuid = player.getUniqueId();
        String code = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
        String token = Long.toHexString(SECURE_RANDOM.nextLong());
        long expires = System.currentTimeMillis() + 120_000L;

        plugin.getTwoFactorHandler().registerLoginSession(uuid, token, expires);

        String ip = (player.getAddress() != null && player.getAddress().getAddress() != null)
                ? player.getAddress().getAddress().getHostAddress()
                : "unknown";

        String msg = plugin.getConfig().getString("2fa_message",
                        "**2FA Login**\nИгрок: `{username}`\nIP: `{ip}`\nКод: `{code}`")
                .replace("{username}", player.getName())
                .replace("{ip}", ip)
                .replace("{code}", code);

        Button accept = Button.success(uuid + "|its_me|" + token,
                plugin.getConfig().getString("button_accept_login", "Это я"));
        Button deny = Button.danger(uuid + "|its_not_me|" + token,
                plugin.getConfig().getString("button_its_not_me", "Это не я"));

        Sched.runAsync(plugin, () -> {
            plugin.getTwoFactorDatabase().updateCode(uuid, player.getName(), code, expires);
            methods.sendDiscordMessageWithButtons(data.telegramId, msg, accept, deny);
        });
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        preLoginCache.remove(uuid);
        plugin.getTwoFactorHandler().clearPlayerState(uuid);

        if (!plugin.getConfig().getBoolean("join_leave.enabled", true)) return;

        String channelId = plugin.getConfig().getString("discord_channel_id");
        String message = plugin.getConfig().getString("join_leave.human_quited", "**{user}** покинул сервер.")
                .replace("{user}", player.getName());

        if (plugin.getConfig().getBoolean("support_prefix")) {
            message = message.replace("{prefix}", getPlayerPrefix(player));
        } else {
            message = message.replace("{prefix}", "");
        }

        methods.sendDiscordMessage(channelId, message);

        try {
            if (plugin.getDiscordManager() != null && plugin.getDiscordManager().getJda() != null) {
                plugin.getDiscordManager().getJda().getPresence().setActivity(
                        Activity.playing(plugin.getConfig().getString("bot_status.activity_text", "FlorestWorld")
                                .replace("{online}", String.valueOf(Math.max(0, plugin.getServer().getOnlinePlayers().size() - 1))))
                );
            }
        } catch (Exception ignored) {
        }

        Sched.runAsyncLater(plugin, this::updateChannelDescription, 40L);
    }

    private void updateChannelDescription() {
        if (!plugin.getConfig().getBoolean("desc_editing_bool")) return;
    }

    private String getPlayerPrefix(Player player) {
        try {
            RegisteredServiceProvider<LuckPerms> provider = Bukkit.getServicesManager().getRegistration(LuckPerms.class);
            if (provider == null) return "";
            User user = provider.getProvider().getUserManager().getUser(player.getUniqueId());
            if (user == null) return "";
            String prefix = user.getCachedData().getMetaData().getPrefix();
            return prefix != null ? removeMinecraftFormatting(prefix) : "";
        } catch (Exception e) {
            return "";
        }
    }

    public static String removeMinecraftFormatting(String text) {
        if (text == null) return "";
        text = HEX_GRADIENT_PATTERN.matcher(text).replaceAll("");
        text = MC_FORMAT_PATTERN.matcher(text).replaceAll("");
        return text;
    }
}
