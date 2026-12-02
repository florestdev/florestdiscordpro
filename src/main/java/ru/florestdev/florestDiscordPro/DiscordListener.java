package ru.florestdev.florestDiscordPro;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.emoji.Emoji;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.events.message.MessageUpdateEvent;
import net.dv8tion.jda.api.events.message.react.MessageReactionAddEvent;
import net.dv8tion.jda.api.events.user.UserTypingEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public class DiscordListener extends ListenerAdapter {

    private final FlorestDiscordPro plugin;
    private final Map<String, Long> typingCooldown = new ConcurrentHashMap<>();
    private final long COOLDOWN_MS = 10000;

    public DiscordListener(FlorestDiscordPro plugin) {
        this.plugin = plugin;
    }

    Runtime runtime = Runtime.getRuntime();

    @Override
    public void onMessageReceived(@NotNull MessageReceivedEvent event) {
        if (event.getAuthor().isBot()) return;

        String channelId = plugin.getConfig().getString("discord_channel_id");
        if (!event.getChannel().getId().equals(channelId) && !event.isFromGuild()) {
            // Разрешаем ЛС только для /stats и 2FA-кнопок
            if (!event.isFromGuild()) {
                handlePrivateMessage(event);
            }
            return;
        }

        if (!event.getChannel().getId().equals(channelId)) return;

        String messageText = event.getMessage().getContentRaw();
        String userTag = event.getAuthor().getName();

        if (messageText.startsWith("/")) {
            handleDiscordCommand(event, messageText);
            return;
        }

        String ignorePrefix = plugin.getConfig().getString("restrictions.prefix_ignore_discord", "!");
        if (messageText.startsWith(ignorePrefix)) return;

        String format = plugin.getConfig().getString("minecraft_discord_format", "§9[Discord] §f{discord_name}: {discord_message}");
        String formatted = format
                .replace("{discord_name}", userTag)
                .replace("{discord_message}", messageText);

        Bukkit.getScheduler().runTask(plugin, () ->
                Bukkit.broadcastMessage(ChatColor.translateAlternateColorCodes('&', formatted))
        );

        if (plugin.getDiscordToTG() != null) {
            plugin.getDiscordToTG().sendMessage(userTag, messageText);
        }
    }

    private void handlePrivateMessage(MessageReceivedEvent event) {
        String text = event.getMessage().getContentRaw().trim();
        if (text.toLowerCase().startsWith("/stats")) {
            String[] parts = text.split("\\s+", 2);
            String arg = parts.length > 1 ? parts[1] : null;
            sendStats(event, arg, event.getAuthor(), true);
        }
    }

    @Override
    public void onButtonInteraction(@NotNull ButtonInteractionEvent event) {
        String id = event.getComponentId();
        if (!id.contains("|")) {
            event.reply("Неизвестная кнопка.").setEphemeral(true).queue();
            return;
        }

        String[] parts = id.split("\\|", 2);
        if (parts.length < 2) return;

        String username = parts[0];
        String action = parts[1];

        TwoFactorDatabase.TwoFactorData data = plugin.getTwoFactorDatabase().getByUsername(username);
        if (data == null || data.telegramId == null) {
            event.reply("Данные 2FA не найдены.").setEphemeral(true).queue();
            return;
        }

        // Проверяем, что кнопку нажал именно владелец аккаунта
        if (!data.telegramId.equalsIgnoreCase(event.getUser().getName()) &&
                !data.telegramId.equals(event.getUser().getId())) {
            event.reply("Это не твой аккаунт.").setEphemeral(true).queue();
            return;
        }

        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayerExact(username);
            if (player == null || !player.isOnline()) {
                event.reply("Игрок сейчас не на сервере.").setEphemeral(true).queue();
                return;
            }

            if (action.equals("its_not_me")) {
                player.kickPlayer(plugin.getConfig().getString("2fa_btn_its_not_me", "§cВход отклонён через Discord."));
                event.reply("Игрок кикнут.").setEphemeral(true).queue();
            } else if (action.equals("its_me")) {
                plugin.getTwoFactorHandler().unfreezePlayer(player);
                plugin.getTwoFactorDatabase().updateCode(username, "0", 0);
                event.reply("✅ Вход подтверждён. Игрок разморожен.").setEphemeral(true).queue();
            }
        });
    }

    @Override
    public void onMessageReactionAdd(@NotNull MessageReactionAddEvent event) {
        if (event.getUser() == null || event.getUser().isBot()) return;
        if (!event.getChannel().getId().equals(plugin.getConfig().getString("discord_channel_id"))) return;

        String reactorName = event.getUser().getName();
        String emoji;
        try {
            if (event.getReaction().getEmoji().getType().name().equals("UNICODE")) {
                emoji = event.getReaction().getEmoji().asUnicode().getName();
            } else {
                emoji = ":" + event.getReaction().getEmoji().asCustom().getName() + ":";
            }
        } catch (Exception e) {
            emoji = "?";
        }

        String format = plugin.getConfig().getString("minecraft_discord_reaction_received",
                "§9[Discord] §f{discord_name} поставил {reaction} на сообщение {author}: {message}");

        String finalEmoji = emoji;
        event.retrieveMessage().queue(message -> {
            String formatted = format
                    .replace("{discord_name}", reactorName)
                    .replace("{reaction}", finalEmoji)
                    .replace("{author}", message.getAuthor().getName())
                    .replace("{message}", message.getContentRaw());

            Bukkit.getScheduler().runTask(plugin, () ->
                    Bukkit.broadcastMessage(ChatColor.translateAlternateColorCodes('&', formatted))
            );
        });
    }

    @Override
    public void onUserTyping(UserTypingEvent event) {
        if (event.getUser().isBot()) return;
        String requiredChannel = plugin.getConfig().getString("discord_channel_id");
        if (!event.getChannel().getId().equals(requiredChannel)) return;

        String userId = event.getUser().getId();
        if (typingCooldown.getOrDefault(userId, 0L) + COOLDOWN_MS > System.currentTimeMillis()) return;
        typingCooldown.put(userId, System.currentTimeMillis());

        String discordName = event.getUser().getName();
        Bukkit.getScheduler().runTask(plugin, () -> {
            String format = plugin.getConfig().getString("minecraft_discord_typing_format", "§7{discord_name} печатает...");
            String message = format.replace("{discord_name}", discordName);
            Bukkit.broadcastMessage(ChatColor.translateAlternateColorCodes('&', message));
        });
    }

    @Override
    public void onMessageUpdate(@NotNull MessageUpdateEvent event) {
        if (event.getAuthor().isBot()) return;
        if (!event.getChannel().getId().equals(plugin.getConfig().getString("discord_channel_id"))) return;

        String newText = event.getMessage().getContentRaw();
        String userTag = event.getAuthor().getName();

        String format = plugin.getConfig().getString("minecraft_discord_edited_message",
                "§9[Discord] §7(ред.) §f{discord_name}: {discord_message}");
        String formatted = format
                .replace("{discord_name}", userTag)
                .replace("{discord_message}", newText);

        Bukkit.getScheduler().runTask(plugin, () ->
                Bukkit.broadcastMessage(ChatColor.translateAlternateColorCodes('&', formatted))
        );
    }

    private void handleDiscordCommand(MessageReceivedEvent event, String command) {
        Member member = event.getMember();
        if (member == null && event.isFromGuild()) return;

        // /players
        if (command.equalsIgnoreCase("/players") || command.toLowerCase().startsWith("/players ")) {
            String playersList = Bukkit.getOnlinePlayers().stream()
                    .map(Player::getName)
                    .collect(Collectors.joining(", "));

            String format = plugin.getConfig().getString("players-format", "📊 **Online Players ({online}/{max}):**\n`{list}`");
            String noPlayers = plugin.getConfig().getString("no-players", "Nobody is online");
            String finalList = playersList.isEmpty() ? noPlayers : playersList;

            String message = format
                    .replace("{online}", String.valueOf(Bukkit.getOnlinePlayers().size()))
                    .replace("{max}", String.valueOf(Bukkit.getMaxPlayers()))
                    .replace("{list}", finalList);

            event.getChannel().sendMessage(message).queue();
            return;
        }

        // /tps
        if (command.equalsIgnoreCase("/tps") || command.toLowerCase().startsWith("/tps ")) {
            if (plugin.essentials == null) {
                event.getChannel().sendMessage("EssentialsX не найден!").queue();
                return;
            }
            double currentTps = plugin.essentials.getTimer().getAverageTPS();
            long maxMemory = runtime.maxMemory() / 1024 / 1024;
            long freeMemory = runtime.freeMemory() / 1024 / 1024;
            long usedMemory = maxMemory - freeMemory;

            String msg = plugin.getConfig().getString("tps_message",
                            "TPS: **{tps}** | RAM: **{ram_usage}/{ram_maximum} MB**")
                    .replace("{tps}", String.format("%.2f", currentTps))
                    .replace("{ram_usage}", String.valueOf(usedMemory))
                    .replace("{ram_maximum}", String.valueOf(maxMemory));

            event.getChannel().sendMessage(msg).queue();
            return;
        }

        // /stats
        // /stats
        if (command.toLowerCase().startsWith("/stats")) {
            String[] parts = command.split("\\s+", 2);
            String arg = parts.length > 1 ? parts[1] : null;

            // Для группового канала — ephemeral (видит только автор)
            // Для ЛС — обычное сообщение (ephemeral в ЛС не имеет смысла)
            boolean ephemeral = event.isFromGuild();

            sendStats(event, arg, event.getAuthor(), ephemeral);
            return;
        }

        // Остальные команды
        if (!plugin.getConfig().getBoolean("commands.enabled", true)) return;

        if (plugin.getConfig().getBoolean("commands.require_role", false)) {
            String adminRoleId = plugin.getConfig().getString("commands.admin_role_id");
            boolean hasRole = member != null && member.getRoles().stream()
                    .anyMatch(role -> role.getId().equals(adminRoleId));

            if (!hasRole && !plugin.getConfig().getStringList("commands.plus_admin").contains(member.getId())
                    && !member.hasPermission(Permission.ADMINISTRATOR)) {
                String noPermMsg = plugin.getConfig().getString("commands.no_permission", "{user}, нет прав!")
                        .replace("{user}", event.getAuthor().getAsMention());
                event.getChannel().sendMessage(noPermMsg).queue();
                return;
            }
        }

        String baseCommand = command.split(" ")[0].toLowerCase();
        List<String> blacklist = plugin.getConfig().getStringList("commands.blacklist");
        if (blacklist.contains(baseCommand) || blacklist.contains("all")) {
            event.getChannel().sendMessage("🚫 Эта команда запрещена в конфиге.").queue();
            return;
        }

        String cleanCommand = command.substring(1);
        Bukkit.getScheduler().runTask(plugin, () -> {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cleanCommand);
            event.getChannel().sendMessage("✅ Команда `" + cleanCommand + "` отправлена в консоль.").queue();
        });
    }

    /**
     * /stats — полностью портировано из Telegram-версии
     */
    /**
     * /stats — отправка Embed-сообщения.
     * ephemeral = true → видит только автор команды (только в guild-каналах).
     */
    private void sendStats(MessageReceivedEvent event,
                           String usernameArg,
                           User author,
                           boolean ephemeral) {

        if (!plugin.getConfig().getBoolean("stats_enabled", true)) {
            reply(event, ephemeral, "❌ /stats отключён в конфиге.");
            return;
        }

        if (usernameArg == null || usernameArg.isBlank()) {
            reply(event, ephemeral, "ℹ️ Использование: `/stats <nickname>`");
            return;
        }

        String targetName = usernameArg.trim();

        // --- Проверка базы 2FA ---
        TwoFactorDatabase.TwoFactorData dbData =
                plugin.getTwoFactorDatabase().getByUsername(targetName);

        if (dbData == null) {
            String notFound = plugin.getConfig().getString("stats_player_not_found",
                            "❌ Игрок {player} не найден в базе 2FA!")
                    .replace("{player}", targetName);
            reply(event, ephemeral, notFound);
            return;
        }

        if (!dbData.enabled || dbData.telegramId == null) {
            String notLinked = plugin.getConfig().getString("stats_not_linked",
                            "❌ Игрок {player} не привязал Discord. Статистика недоступна.")
                    .replace("{player}", targetName);
            reply(event, ephemeral, notLinked);
            return;
        }

        // --- Проверка владельца ---
        boolean isOwner = dbData.telegramId.equalsIgnoreCase(author.getName())
                || dbData.telegramId.equals(author.getId());

        if (ephemeral && !isOwner) {
            reply(event, ephemeral, "❌ Это не твой аккаунт.");
            return;
        }

        // --- Сбор данных ---
        Player online = Bukkit.getPlayerExact(targetName);
        boolean isOnline = online != null && online.isOnline();

        String statusEmoji = isOnline ? "🟢" : "🔴";
        String statusText  = isOnline ? "Online" : "Offline";

        String lastIp = "unknown";
        if (plugin.essentials != null) {
            try {
                com.earth2me.essentials.User essUser =
                        plugin.essentials.getUserMap().getUser(targetName);
                if (essUser != null) {
                    String ip = essUser.getLastLoginAddress();
                    if (ip != null && !ip.isEmpty()) lastIp = ip;
                }
            } catch (Exception e) {
                plugin.getLogger().warning("Failed to fetch IP from Essentials: " + e.getMessage());
            }
        }

        // --- Плейсхолдеры ---
        String kills   = parseStatPlaceholder(online, "stats_placeholder_kills",   "%statistic_player_kills%");
        String deaths  = parseStatPlaceholder(online, "stats_placeholder_deaths",  "%statistic_deaths%");
        String money   = parseStatPlaceholder(online, "stats_placeholder_money",   "%vault_eco_balance_formatted%");
        String session = parseStatPlaceholder(online, "stats_placeholder_session", "%playtime_current_formatted%");
        String total   = parseStatPlaceholder(online, "stats_placeholder_total",   "%playtime_total_formatted%");

        // --- Формирование Embed ---
        String title = plugin.getConfig()
                .getString("stats_embed_title", "📊 Stats for {player}")
                .replace("{player}", targetName);

        String description = plugin.getConfig().getString("stats_embed_description",
                        "{status_emoji} **{status}** · Last IP: `{last_ip}`")
                .replace("{status_emoji}", statusEmoji)
                .replace("{status}", statusText)
                .replace("{last_ip}", lastIp)
                .replace("{player}", targetName);

        var embed = new net.dv8tion.jda.api.EmbedBuilder()
                .setTitle(title)
                .setDescription(description)
                .setColor(isOnline
                        ? java.awt.Color.decode(plugin.getConfig().getString("stats_embed_color_online",  "#57F287"))
                        : java.awt.Color.decode(plugin.getConfig().getString("stats_embed_color_offline", "#ED4245")))
                .setThumbnail("https://mc-heads.net/avatar/" + targetName + "/128")
                .addField("⚔️ Kills",   kills,  true)
                .addField("💀 Deaths",  deaths, true)
                .addField("💰 Money",   money,  true)
                .addField("🕐 Session", session, true)
                .addField("⏱️ Total",   total,   true)
                .setFooter("Requested by " + author.getName(),
                        author.getEffectiveAvatarUrl());

        // --- Отправка ---
        sendEmbed(event, ephemeral, embed.build());
    }

    /** Безопасный парсинг PlaceholderAPI */
    private String parseStatPlaceholder(Player onlinePlayer, String configKey, String def) {
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") == null) return "0";
        String placeholder = plugin.getConfig().getString(configKey, def);
        if (placeholder == null || placeholder.isEmpty()) return "0";
        try {
            if (onlinePlayer != null) {
                return me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(onlinePlayer, placeholder);
            } else {
                return me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(
                        (org.bukkit.OfflinePlayer) null, placeholder);
            }
        } catch (Exception e) {
            return "0";
        }
    }

    /** Текстовый ответ (ephemeral или обычный) */
    private void reply(MessageReceivedEvent event, boolean ephemeral, String text) {
        if (ephemeral) {
            event.getChannel().sendMessage(text)
                    .queue();
        } else {
            event.getChannel().sendMessage(text).queue();
        }
    }

    /** Embed-ответ (ephemeral или обычный) */
    private void sendEmbed(MessageReceivedEvent event, boolean ephemeral, net.dv8tion.jda.api.entities.MessageEmbed embed) {
        if (ephemeral) {
            event.getChannel().sendMessageEmbeds(embed)
                    .queue();
        } else {
            event.getChannel().sendMessageEmbeds(embed).queue();
        }
    }

    private String resolveStatsPlaceholders(String text, Player onlinePlayer, String offlineName) {
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") == null) {
            return text
                    .replace("{kills}", "0")
                    .replace("{deaths}", "0")
                    .replace("{money}", "0")
                    .replace("{session_time}", "0m")
                    .replace("{total_time}", "0m");
        }

        String phKills = plugin.getConfig().getString("stats_placeholder_kills", "%statistic_player_kills%");
        String phDeaths = plugin.getConfig().getString("stats_placeholder_deaths", "%statistic_deaths%");
        String phMoney = plugin.getConfig().getString("stats_placeholder_money", "%vault_eco_balance_formatted%");
        String phSession = plugin.getConfig().getString("stats_placeholder_session", "%playtime_current_formatted%");
        String phTotal = plugin.getConfig().getString("stats_placeholder_total", "%playtime_total_formatted%");

        return text
                .replace("{kills}", parsePlaceholderSafe(onlinePlayer, phKills))
                .replace("{deaths}", parsePlaceholderSafe(onlinePlayer, phDeaths))
                .replace("{money}", parsePlaceholderSafe(onlinePlayer, phMoney))
                .replace("{session_time}", parsePlaceholderSafe(onlinePlayer, phSession))
                .replace("{total_time}", parsePlaceholderSafe(onlinePlayer, phTotal));
    }

    private String parsePlaceholderSafe(Player onlinePlayer, String placeholder) {
        if (placeholder == null || placeholder.isEmpty()) return "0";
        try {
            if (onlinePlayer != null) {
                return me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(onlinePlayer, placeholder);
            } else {
                return me.clip.placeholderapi.PlaceholderAPI.setPlaceholders((org.bukkit.OfflinePlayer) null, placeholder);
            }
        } catch (Exception e) {
            return "0";
        }
    }
}