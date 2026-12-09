package ru.florestdev.florestDiscordPro;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import net.skinsrestorer.api.SkinsRestorerProvider;
import org.bukkit.Bukkit;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.regex.Pattern;

public class Methods {

    private static final Pattern DISCORD_ID_PATTERN = Pattern.compile("^\\d{17,20}$");

    private final FlorestDiscordPro plugin;
    private final HttpClient httpClient = HttpClient.newHttpClient();

    public Methods(FlorestDiscordPro plugin) {
        this.plugin = plugin;
    }

    public static boolean isValidDiscordId(String value) {
        return value != null && DISCORD_ID_PATTERN.matcher(value.trim()).matches();
    }

    public void close() {
        httpClient.close();
    }

    public void sendDiscordMessageUser(String discordUserId, String message) {
        if (message == null || message.isEmpty() || !isValidDiscordId(discordUserId)) return;
        if (plugin.getDiscordManager() == null || plugin.getDiscordManager().getJda() == null) return;

        plugin.getDiscordManager().getJda().retrieveUserById(discordUserId.trim()).queue(
                user -> user.openPrivateChannel()
                        .flatMap(channel -> channel.sendMessage(message).setAllowedMentions(Collections.emptyList()))
                        .queue(success -> {}, error -> plugin.getLogger().warning("Ошибка отправки ЛС: " + error.getMessage())),
                error -> plugin.getLogger().warning("Пользователь Discord не найден: " + discordUserId)
        );
    }

    public void sendDiscordMessageWithButtons(String discordUserId, String message, Button... buttons) {
        if (message == null || message.isEmpty() || !isValidDiscordId(discordUserId)) return;
        if (plugin.getDiscordManager() == null || plugin.getDiscordManager().getJda() == null) return;

        plugin.getDiscordManager().getJda().retrieveUserById(discordUserId.trim()).queue(
                user -> user.openPrivateChannel().queue(
                        channel -> channel.sendMessage(message)
                                .setAllowedMentions(Collections.emptyList())
                                .setActionRow(buttons)
                                .queue(
                                        success -> plugin.getLogger().info("2FA сообщение с кнопками отправлено " + user.getId()),
                                        error -> plugin.getLogger().warning("Ошибка отправки 2FA кнопок: " + error.getMessage())
                                ),
                        error -> plugin.getLogger().warning("Не удалось открыть ЛС: " + error.getMessage())
                ),
                error -> plugin.getLogger().warning("Не удалось найти пользователя Discord: " + discordUserId)
        );
    }

    public void sendDiscordMessage(String channelId, String message) {
        if (message == null || message.isEmpty() || channelId == null || channelId.isEmpty()) return;
        if (plugin.getDiscordManager() == null || plugin.getDiscordManager().getJda() == null) return;

        try {
            TextChannel channel = plugin.getDiscordManager().getJda().getTextChannelById(channelId);
            if (channel != null) {
                channel.sendMessage(message)
                        .setAllowedMentions(Collections.emptyList())
                        .queue(
                                success -> {},
                                error -> plugin.getLogger().warning("Не удалось отправить сообщение в Discord: " + error.getMessage())
                        );
            } else {
                plugin.getLogger().warning("Канал с ID " + channelId + " не найден!");
            }
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Ошибка при отправке сообщения", e);
        }
    }

    public void updateBotStatus(int online, int max) {
        if (plugin.getDiscordManager() == null || plugin.getDiscordManager().getJda() == null) return;

        String activityText = plugin.getConfig().getString("bot_status.activity_text", "Online: {online}/{max}")
                .replace("{online}", String.valueOf(online))
                .replace("{max}", String.valueOf(max));

        plugin.getDiscordManager().getJda().getPresence().setActivity(Activity.playing(activityText));
    }

    public void banDiscordUser(String userId, String reason) {
        if (!isValidDiscordId(userId)) return;
        if (plugin.getDiscordManager() == null || plugin.getDiscordManager().getJda() == null) return;

        String channelId = plugin.getConfig().getString("discord_channel_id");
        TextChannel channel = channelId != null ? plugin.getDiscordManager().getJda().getTextChannelById(channelId) : null;

        if (channel != null) {
            channel.getGuild().ban(User.fromId(userId.trim()), 0, TimeUnit.DAYS)
                    .reason(reason)
                    .queue(
                            success -> plugin.getLogger().info("Пользователь " + userId + " забанен в Discord."),
                            error -> plugin.getLogger().warning("Не удалось забанить: " + error.getMessage())
                    );
        }
    }

    public void sendWebhookMessage(String playerName, String message) {
        if (message == null || message.isEmpty()) return;
        String webhookUrl = plugin.getConfig().getString("webhook_url");
        if (webhookUrl == null || !webhookUrl.startsWith("https://")) return;

        String skinName = playerName;
        try {
            if (Bukkit.getPluginManager().isPluginEnabled("SkinsRestorer")) {
                var skinsRestorer = SkinsRestorerProvider.get();
                var skin = skinsRestorer.getSkinStorage().findSkinData(playerName);
                if (skin.isPresent()) {
                    skinName = skin.get().getIdentifier().toString();
                }
            }
        } catch (Exception ignored) {
        }

        JsonObject allowedMentions = new JsonObject();
        allowedMentions.add("parse", new JsonArray());

        JsonObject json = new JsonObject();
        json.addProperty("content", message);
        json.addProperty("username", playerName);
        json.addProperty("avatar_url", "https://minotar.net/helm/" + skinName + "/100.png");
        json.add("allowed_mentions", allowedMentions);

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(webhookUrl))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.toString()))
                    .build();

            httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .exceptionally(ex -> {
                        plugin.getLogger().warning("Ошибка отправки webhook: " + ex.getMessage());
                        return null;
                    });
        } catch (IllegalArgumentException ex) {
            plugin.getLogger().warning("Некорректный webhook_url: " + ex.getMessage());
        }
    }

    public void unbanDiscordUser(String userId) {
        if (!isValidDiscordId(userId)) return;
        if (plugin.getDiscordManager() == null || plugin.getDiscordManager().getJda() == null) return;

        String channelId = plugin.getConfig().getString("discord_channel_id");
        TextChannel channel = channelId != null ? plugin.getDiscordManager().getJda().getTextChannelById(channelId) : null;

        if (channel != null) {
            channel.getGuild().unban(User.fromId(userId.trim())).queue(
                    success -> plugin.getLogger().info("Пользователь " + userId + " разбанен."),
                    error -> plugin.getLogger().warning("Не удалось разбанить: " + error.getMessage())
            );
        }
    }

    public void muteDiscordUser(String userId, int minutes) {
        if (!isValidDiscordId(userId)) return;
        if (plugin.getDiscordManager() == null || plugin.getDiscordManager().getJda() == null) return;

        String channelId = plugin.getConfig().getString("discord_channel_id");
        TextChannel channel = channelId != null ? plugin.getDiscordManager().getJda().getTextChannelById(channelId) : null;

        if (channel != null) {
            channel.getGuild().timeoutFor(User.fromId(userId.trim()), java.time.Duration.ofMinutes(minutes)).queue();
        }
    }
}
