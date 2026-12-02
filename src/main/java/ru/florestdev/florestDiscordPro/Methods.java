package ru.florestdev.florestDiscordPro;

import com.google.gson.JsonObject;
import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.concrete.PrivateChannel;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import net.skinsrestorer.api.SkinsRestorerProvider;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.Unmodifiable;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class Methods {

    private final FlorestDiscordPro plugin;

    public Methods(FlorestDiscordPro plugin) {
        this.plugin = plugin;
    }

    public void sendDiscordMessageUser(String usernameOrId, String message) {
        if (message == null || message.isEmpty()) return;
        if (plugin.getDiscordManager() == null || plugin.getDiscordManager().getJda() == null) return;

        // Сначала пробуем как ID
        try {
            User user = plugin.getDiscordManager().getJda().retrieveUserById(usernameOrId).complete();
            if (user != null) {
                user.openPrivateChannel()
                        .flatMap(channel -> channel.sendMessage(message))
                        .queue(success -> {}, error -> plugin.getLogger().warning("DM error: " + error.getMessage()));
                return;
            }
        } catch (Exception ignored) {}

        // Fallback по имени
        @Unmodifiable List<User> users = plugin.getDiscordManager().getJda().getUsersByName(usernameOrId, false);
        if (!users.isEmpty()) {
            User user = users.get(0);
            user.openPrivateChannel()
                    .flatMap(channel -> channel.sendMessage(message))
                    .queue(success -> {}, error -> plugin.getLogger().warning("DM error: " + error.getMessage()));
        }
    }

    /**
     * Отправка ЛС с кнопками (для 2FA)
     */
    public void sendDiscordMessageWithButtons(String usernameOrId, String message, Button... buttons) {
        if (message == null || message.isEmpty()) return;
        if (plugin.getDiscordManager() == null || plugin.getDiscordManager().getJda() == null) return;

        try {
            User user = null;
            try {
                user = plugin.getDiscordManager().getJda().retrieveUserById(usernameOrId).complete();
            } catch (Exception ignored) {}

            if (user == null) {
                List<User> users = plugin.getDiscordManager().getJda().getUsersByName(usernameOrId, false);
                if (!users.isEmpty()) user = users.get(0);
            }

            if (user == null) {
                plugin.getLogger().warning("Не удалось найти пользователя Discord: " + usernameOrId);
                return;
            }

            User finalUser = user;
            user.openPrivateChannel().queue(channel -> {
                channel.sendMessage(message)
                        .setActionRow(buttons)
                        .queue(
                                success -> plugin.getLogger().info("2FA сообщение с кнопками отправлено " + finalUser.getName()),
                                error -> plugin.getLogger().warning("Ошибка отправки 2FA кнопок: " + error.getMessage())
                        );
            });
        } catch (Exception e) {
            plugin.getLogger().severe("Ошибка sendDiscordMessageWithButtons: " + e.getMessage());
        }
    }

    public void sendDiscordMessage(String channelId, String message) {
        if (message == null || message.isEmpty()) return;
        if (plugin.getDiscordManager() == null || plugin.getDiscordManager().getJda() == null) return;

        try {
            TextChannel channel = plugin.getDiscordManager().getJda().getTextChannelById(channelId);
            if (channel != null) {
                channel.sendMessage(message).queue(
                        success -> {},
                        error -> plugin.getLogger().warning("Не удалось отправить сообщение в Discord: " + error.getMessage())
                );
            } else {
                plugin.getLogger().warning("Канал с ID " + channelId + " не найден!");
            }
        } catch (Exception e) {
            plugin.getLogger().severe("Ошибка при отправке сообщения: " + e.getMessage());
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
        if (plugin.getDiscordManager() == null || plugin.getDiscordManager().getJda() == null) return;

        String channelId = plugin.getConfig().getString("discord_channel_id");
        TextChannel channel = plugin.getDiscordManager().getJda().getTextChannelById(channelId);

        if (channel != null) {
            channel.getGuild().ban(net.dv8tion.jda.api.entities.User.fromId(userId), 0, TimeUnit.DAYS)
                    .reason(reason)
                    .queue(
                            success -> plugin.getLogger().info("Пользователь " + userId + " забанен в Discord."),
                            error -> plugin.getLogger().warning("Не удалось забанить")
                    );
        }
    }

    public void sendWebhookMessage(String playerName, String message) {
        String channelId = plugin.getConfig().getString("discord_channel_id");
        var jda = plugin.getDiscordManager().getJda();
        var channel = jda.getTextChannelById(channelId);
        if (channel == null) return;

        String webhookUrl = plugin.getConfig().getString("webhook_url");
        String skinName = playerName;

        try {
            if (Bukkit.getPluginManager().isPluginEnabled("SkinsRestorer")) {
                var skinsRestorer = SkinsRestorerProvider.get();
                var skinStorage = skinsRestorer.getSkinStorage();
                var skin = skinStorage.findSkinData(playerName);
                if (skin.isPresent()) {
                    skinName = skin.get().getIdentifier().toString();
                }
            }
        } catch (Exception ignored) {}

        JsonObject json = new JsonObject();
        json.addProperty("content", message);
        json.addProperty("username", playerName);
        json.addProperty("avatar_url", "https://minotar.net/helm/" + skinName + "/100.png");

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(webhookUrl))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.toString()))
                .build();

        client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    }

    public void unbanDiscordUser(String userId) {
        if (plugin.getDiscordManager() == null || plugin.getDiscordManager().getJda() == null) return;

        String channelId = plugin.getConfig().getString("discord_channel_id");
        TextChannel channel = plugin.getDiscordManager().getJda().getTextChannelById(channelId);

        if (channel != null) {
            channel.getGuild().unban(net.dv8tion.jda.api.entities.User.fromId(userId)).queue(
                    success -> plugin.getLogger().info("Пользователь " + userId + " разбанен."),
                    error -> plugin.getLogger().warning("Не удалось разбанить: " + error.getMessage())
            );
        }
    }

    public void muteDiscordUser(String userId, int minutes) {
        if (plugin.getDiscordManager() == null || plugin.getDiscordManager().getJda() == null) return;

        String channelId = plugin.getConfig().getString("discord_channel_id");
        TextChannel channel = plugin.getDiscordManager().getJda().getTextChannelById(channelId);

        if (channel != null) {
            channel.getGuild().timeoutFor(net.dv8tion.jda.api.entities.User.fromId(userId), java.time.Duration.ofMinutes(minutes)).queue();
        }
    }
}