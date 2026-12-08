package ru.florestdev.florestDiscordPro;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class CommandTracker implements Listener {

    private final FlorestDiscordPro plugin;
    private final Methods methods;

    public CommandTracker(FlorestDiscordPro plugin, Methods methods) {
        this.plugin = plugin;
        this.methods = methods;
    }

    public void register() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getLogger().info("CommandTracker (Discord) зарегистрирован");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerCommandPreprocess(PlayerCommandPreprocessEvent event) {
        if (!plugin.getConfig().getBoolean("command_tracking.enabled", false)) {
            return;
        }

        String fullMessage = event.getMessage();
        String baseCommand = normalizeCommand(fullMessage);
        if (baseCommand.isEmpty()) return;

        Set<String> whitelist = normalizeList(plugin.getConfig().getStringList("command_tracking.whitelist"));
        Set<String> blacklist = normalizeList(plugin.getConfig().getStringList("command_tracking.blacklist"));

        if (blacklist.contains(baseCommand)) {
            return;
        }

        boolean shouldLog = whitelist.contains("all") || whitelist.contains(baseCommand);
        if (!shouldLog) return;

        String channelId = plugin.getConfig().getString("discord_channel_id");
        String format = plugin.getConfig().getString("command_tracking.format", "`{user}` использовал команду: `{command}`");

        String message = format
                .replace("{user}", event.getPlayer().getName())
                .replace("{command}", fullMessage);

        methods.sendDiscordMessage(channelId, message);
    }

    private static Set<String> normalizeList(List<String> entries) {
        Set<String> result = new HashSet<>();
        for (String entry : entries) {
            if (entry == null) continue;
            String norm = normalizeCommand(entry);
            if (!norm.isEmpty()) {
                result.add(norm);
            }
        }
        return result;
    }

    private static String normalizeCommand(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT);
        while (s.startsWith("/")) {
            s = s.substring(1);
        }
        int space = s.indexOf(' ');
        if (space >= 0) {
            s = s.substring(0, space);
        }
        int colon = s.indexOf(':');
        if (colon >= 0) {
            s = s.substring(colon + 1);
        }
        return s;
    }
}
