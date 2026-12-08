package ru.florestdev.florestDiscordPro;

import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.events.message.MessageUpdateEvent;
import net.dv8tion.jda.api.events.message.react.MessageReactionAddEvent;
import net.dv8tion.jda.api.events.user.UserTypingEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public class DiscordListener extends ListenerAdapter {

    private static final String PLACEHOLDER_ID = "000000000000000000";
    private static final long TYPING_COOLDOWN_MS = 10_000L;

    private final FlorestDiscordPro plugin;
    private final Map<String, Long> typingCooldown = new ConcurrentHashMap<>();

    public DiscordListener(FlorestDiscordPro plugin) {
        this.plugin = plugin;
    }

    @Override
    public void onMessageReceived(@NotNull MessageReceivedEvent event) {
        if (event.getAuthor().isBot()) return;

        if (!event.isFromGuild()) {
            handlePrivateMessage(event);
            return;
        }

        String channelId = plugin.getConfig().getString("discord_channel_id");
        if (channelId == null || !event.getChannel().getId().equals(channelId)) return;

        String messageText = event.getMessage().getContentRaw();
        String userTag = event.getAuthor().getName();

        if (messageText.startsWith("/")) {
            handleDiscordCommand(event, messageText);
            return;
        }

        String ignorePrefix = plugin.getConfig().getString("restrictions.prefix_ignore_discord", "!");
        if (ignorePrefix != null && !ignorePrefix.isEmpty() && messageText.startsWith(ignorePrefix)) return;

        String format = plugin.getConfig().getString("minecraft_discord_format", "§9[Discord] §f{discord_name}: {discord_message}");
        String formatted = format
                .replace("{discord_name}", userTag)
                .replace("{discord_message}", messageText);

        Sched.runGlobal(plugin, () ->
                Bukkit.broadcastMessage(ChatColor.translateAlternateColorCodes('&', formatted)));

        if (plugin.getDiscordToTG() != null) {
            plugin.getDiscordToTG().sendMessage(userTag, messageText);
        }
    }

    private void handlePrivateMessage(MessageReceivedEvent event) {
        String text = event.getMessage().getContentRaw().trim();
        if (text.toLowerCase(Locale.ROOT).startsWith("/stats")) {
            String[] parts = text.split("\\s+", 2);
            String arg = parts.length > 1 ? parts[1] : null;
            sendStats(event, arg, event.getAuthor());
        }
    }

    @Override
    public void onButtonInteraction(@NotNull ButtonInteractionEvent event) {
        String id = event.getComponentId();
        String[] parts = id.split("\\|", 3);
        if (parts.length < 3) {
            event.reply("Недействительная или устаревшая кнопка.").setEphemeral(true).queue();
            return;
        }

        UUID uuid;
        try {
            uuid = UUID.fromString(parts[0]);
        } catch (IllegalArgumentException ex) {
            event.reply("Некорректный идентификатор сессии.").setEphemeral(true).queue();
            return;
        }
        String action = parts[1];
        String token = parts[2];

        TwoFactorDatabase.TwoFactorData data = plugin.getTwoFactorDatabase().getByPlayer(uuid, null);
        if (data == null || !data.enabled || data.telegramId == null) {
            event.reply("Данные 2FA не найдены.").setEphemeral(true).queue();
            return;
        }

        if (!data.telegramId.equals(event.getUser().getId())) {
            event.reply("Это не твой аккаунт.").setEphemeral(true).queue();
            return;
        }

        Player player = Bukkit.getPlayer(uuid);
        if (player == null || !player.isOnline()) {
            event.reply("Игрок сейчас не на сервере.").setEphemeral(true).queue();
            return;
        }

        if (!plugin.getTwoFactorHandler().consumeLoginSession(uuid, token)) {
            event.reply("Сессия входа устарела или уже использована.").setEphemeral(true).queue();
            return;
        }

        Sched.runAtEntity(plugin, player, () -> {
            if (!player.isOnline()) {
                event.reply("Игрок вышел с сервера.").setEphemeral(true).queue();
                return;
            }
            if ("its_not_me".equals(action)) {
                player.kickPlayer(plugin.getConfig().getString("2fa_btn_its_not_me", "§cВход отклонён через Discord."));
                event.reply("Игрок кикнут.").setEphemeral(true).queue();
            } else if ("its_me".equals(action)) {
                plugin.getTwoFactorHandler().unfreezePlayer(player);
                Sched.runAsync(plugin, () -> {
                    plugin.getTwoFactorDatabase().resetAttempts(uuid, player.getName());
                    plugin.getTwoFactorDatabase().updateCode(uuid, player.getName(), "0", 0L);
                });
                event.reply("Вход подтверждён. Игрок разморожен.").setEphemeral(true).queue();
            } else {
                event.reply("Неизвестное действие.").setEphemeral(true).queue();
            }
        });
    }

    @Override
    public void onMessageReactionAdd(@NotNull MessageReactionAddEvent event) {
        if (event.getUser() == null || event.getUser().isBot()) return;
        String channelId = plugin.getConfig().getString("discord_channel_id");
        if (channelId == null || !event.getChannel().getId().equals(channelId)) return;

        String reactorName = event.getUser().getName();
        String emoji;
        try {
            if ("UNICODE".equals(event.getReaction().getEmoji().getType().name())) {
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

            Sched.runGlobal(plugin, () ->
                    Bukkit.broadcastMessage(ChatColor.translateAlternateColorCodes('&', formatted)));
        });
    }

    @Override
    public void onUserTyping(UserTypingEvent event) {
        if (event.getUser().isBot()) return;
        String requiredChannel = plugin.getConfig().getString("discord_channel_id");
        if (requiredChannel == null || !event.getChannel().getId().equals(requiredChannel)) return;

        String userId = event.getUser().getId();
        long now = System.currentTimeMillis();
        if (typingCooldown.getOrDefault(userId, 0L) + TYPING_COOLDOWN_MS > now) return;
        typingCooldown.put(userId, now);

        String discordName = event.getUser().getName();
        Sched.runGlobal(plugin, () -> {
            String format = plugin.getConfig().getString("minecraft_discord_typing_format", "§7{discord_name} печатает...");
            String message = format.replace("{discord_name}", discordName);
            Bukkit.broadcastMessage(ChatColor.translateAlternateColorCodes('&', message));
        });
    }

    @Override
    public void onMessageUpdate(@NotNull MessageUpdateEvent event) {
        if (event.getAuthor().isBot()) return;
        String channelId = plugin.getConfig().getString("discord_channel_id");
        if (channelId == null || !event.getChannel().getId().equals(channelId)) return;

        String newText = event.getMessage().getContentRaw();
        String userTag = event.getAuthor().getName();

        String format = plugin.getConfig().getString("minecraft_discord_edited_message",
                "§9[Discord] §7(ред.) §f{discord_name}: {discord_message}");
        String formatted = format
                .replace("{discord_name}", userTag)
                .replace("{discord_message}", newText);

        Sched.runGlobal(plugin, () ->
                Bukkit.broadcastMessage(ChatColor.translateAlternateColorCodes('&', formatted)));
    }

    private void handleDiscordCommand(MessageReceivedEvent event, String command) {
        Member member = event.getMember();
        if (!event.isFromGuild() || member == null) return;

        String lower = command.toLowerCase(Locale.ROOT);
        if (lower.equals("/players") || lower.startsWith("/players ")) {
            Sched.runGlobal(plugin, () -> {
                String playersList = Bukkit.getOnlinePlayers().stream()
                        .map(Player::getName)
                        .collect(Collectors.joining(", "));
                String format = plugin.getConfig().getString("players-format", "**Online Players ({online}/{max}):**\n`{list}`");
                String noPlayers = plugin.getConfig().getString("no-players", "Nobody is online");
                String finalList = playersList.isEmpty() ? noPlayers : playersList;
                String message = format
                        .replace("{online}", String.valueOf(Bukkit.getOnlinePlayers().size()))
                        .replace("{max}", String.valueOf(Bukkit.getMaxPlayers()))
                        .replace("{list}", finalList);
                event.getChannel().sendMessage(message).setAllowedMentions(Collections.emptyList()).queue();
            });
            return;
        }

        if (lower.equals("/tps") || lower.startsWith("/tps ")) {
            if (FlorestDiscordPro.essentials == null) {
                event.getChannel().sendMessage("EssentialsX не найден!").queue();
                return;
            }
            Sched.runGlobal(plugin, () -> {
                double currentTps = FlorestDiscordPro.essentials.getTimer().getAverageTPS();
                Runtime rt = Runtime.getRuntime();
                long maxMemory = rt.maxMemory() / 1024 / 1024;
                long usedMemory = (rt.totalMemory() - rt.freeMemory()) / 1024 / 1024;
                String msg = plugin.getConfig().getString("tps_message",
                                "TPS: **{tps}** | RAM: **{ram_usage}/{ram_maximum} MB**")
                        .replace("{tps}", String.format(Locale.ROOT, "%.2f", currentTps))
                        .replace("{ram_usage}", String.valueOf(usedMemory))
                        .replace("{ram_maximum}", String.valueOf(maxMemory));
                event.getChannel().sendMessage(msg).setAllowedMentions(Collections.emptyList()).queue();
            });
            return;
        }

        if (lower.equals("/stats") || lower.startsWith("/stats ")) {
            String[] parts = command.split("\\s+", 2);
            String arg = parts.length > 1 ? parts[1] : null;
            sendStats(event, arg, event.getAuthor());
            return;
        }

        if (!plugin.getConfig().getBoolean("commands.enabled", false)) return;

        if (!isAuthorizedAdmin(member)) {
            String noPermMsg = plugin.getConfig().getString("commands.no_permission", "{user}, нет прав!")
                    .replace("{user}", event.getAuthor().getAsMention());
            event.getChannel().sendMessage(noPermMsg).queue();
            return;
        }

        List<String> invoked = extractNormalizedCommands(command);
        if (invoked.isEmpty()) return;

        Set<String> whitelist = normalizeCommandSet(plugin.getConfig().getStringList("commands.whitelist"));
        if (whitelist.isEmpty()) {
            String bannedMsg = plugin.getConfig().getString("commands.command_banned", "Эта команда не разрешена.")
                    .replace("{user}", event.getAuthor().getAsMention());
            event.getChannel().sendMessage(bannedMsg).queue();
            return;
        }
        if (!whitelist.contains("all") && !whitelist.contains("*")) {
            for (String cmd : invoked) {
                if (!whitelist.contains(cmd)) {
                    String bannedMsg = plugin.getConfig().getString("commands.command_banned", "Эта команда не разрешена.")
                            .replace("{user}", event.getAuthor().getAsMention());
                    event.getChannel().sendMessage(bannedMsg).queue();
                    return;
                }
            }
        }

        Set<String> blacklist = normalizeCommandSet(plugin.getConfig().getStringList("commands.blacklist"));
        if (blacklist.contains("all")) {
            event.getChannel().sendMessage("Выполнение команд запрещено в конфиге.").queue();
            return;
        }
        for (String cmd : invoked) {
            if (blacklist.contains(cmd)) {
                String bannedMsg = plugin.getConfig().getString("commands.command_banned", "Эта команда запрещена в конфиге.")
                        .replace("{user}", event.getAuthor().getAsMention());
                event.getChannel().sendMessage(bannedMsg).queue();
                return;
            }
        }

        String cleanCommand = command.substring(1).trim();
        if (cleanCommand.isEmpty()) return;
        Sched.runGlobal(plugin, () -> {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cleanCommand);
            event.getChannel().sendMessage("Команда `" + cleanCommand + "` отправлена в консоль.")
                    .setAllowedMentions(Collections.emptyList()).queue();
        });
    }

    private boolean isAuthorizedAdmin(Member member) {
        String adminRoleId = plugin.getConfig().getString("commands.admin_role_id", "");
        boolean hasRole = adminRoleId != null
                && !adminRoleId.isBlank()
                && !PLACEHOLDER_ID.equals(adminRoleId.trim())
                && member.getRoles().stream().anyMatch(role -> role.getId().equals(adminRoleId.trim()));

        List<String> plusAdmins = plugin.getConfig().getStringList("commands.plus_admin");
        boolean isPlusAdmin = false;
        for (String id : plusAdmins) {
            if (id != null && !id.isBlank() && !PLACEHOLDER_ID.equals(id.trim()) && id.trim().equals(member.getId())) {
                isPlusAdmin = true;
                break;
            }
        }

        return hasRole || isPlusAdmin;
    }

    private static Set<String> normalizeCommandSet(List<String> rawList) {
        Set<String> set = new HashSet<>();
        for (String entry : rawList) {
            if (entry == null) continue;
            String norm = normalizeSingleCommand(entry);
            if (!norm.isEmpty()) {
                set.add(norm);
            }
        }
        return set;
    }

    private static List<String> extractNormalizedCommands(String rawCommand) {
        String trimmed = rawCommand.trim();
        if (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1).trim();
        }
        if (trimmed.isEmpty()) return List.of();

        String[] tokens = trimmed.split("\\s+");
        List<String> commands = new ArrayList<>();
        String root = normalizeSingleCommand(tokens[0]);
        if (!root.isEmpty()) {
            commands.add(root);
        }

        if ("execute".equals(root)) {
            for (int i = 1; i < tokens.length - 1; i++) {
                if ("run".equalsIgnoreCase(tokens[i])) {
                    String nested = normalizeSingleCommand(tokens[i + 1]);
                    if (!nested.isEmpty()) {
                        commands.add(nested);
                    }
                    break;
                }
            }
        }
        return commands;
    }

    private static String normalizeSingleCommand(String token) {
        String s = token.trim().toLowerCase(Locale.ROOT);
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

    private void sendStats(MessageReceivedEvent event, String usernameArg, User author) {
        if (!plugin.getConfig().getBoolean("stats_enabled", true)) {
            event.getChannel().sendMessage("/stats отключён в конфиге.").queue();
            return;
        }

        if (usernameArg == null || usernameArg.isBlank()) {
            event.getChannel().sendMessage("Использование: `/stats <nickname>`").queue();
            return;
        }

        String targetName = usernameArg.trim();
        TwoFactorDatabase.TwoFactorData dbData = plugin.getTwoFactorDatabase().getByUsername(targetName);

        if (dbData == null) {
            String notFound = plugin.getConfig().getString("stats_player_not_found",
                            "Игрок {player} не найден в базе 2FA!")
                    .replace("{player}", targetName);
            event.getChannel().sendMessage(notFound).setAllowedMentions(Collections.emptyList()).queue();
            return;
        }

        if (!dbData.enabled || dbData.telegramId == null) {
            String notLinked = plugin.getConfig().getString("stats_not_linked",
                            "Игрок {player} не привязал Discord. Статистика недоступна.")
                    .replace("{player}", targetName);
            event.getChannel().sendMessage(notLinked).setAllowedMentions(Collections.emptyList()).queue();
            return;
        }

        if (!dbData.telegramId.equals(author.getId())) {
            event.getChannel().sendMessage("Это не твой аккаунт.").queue();
            return;
        }

        Sched.runGlobal(plugin, () -> {
            Player online = Bukkit.getPlayerExact(dbData.username);
            boolean isOnline = online != null && online.isOnline();
            if (isOnline) {
                Sched.runAtEntity(plugin, online, () -> buildAndSendStatsEmbed(event, author, dbData.username, online, true));
            } else {
                buildAndSendStatsEmbed(event, author, dbData.username, null, false);
            }
        });
    }

    private void buildAndSendStatsEmbed(MessageReceivedEvent event, User author,
                                        String targetName, Player online, boolean isOnline) {
        String statusEmoji = isOnline ? "[ON]" : "[OFF]";
        String statusText = isOnline ? "Online" : "Offline";

        String kills = parseStatPlaceholder(online, "stats_placeholder_kills", "%statistic_player_kills%");
        String deaths = parseStatPlaceholder(online, "stats_placeholder_deaths", "%statistic_deaths%");
        String money = parseStatPlaceholder(online, "stats_placeholder_money", "%vault_eco_balance_formatted%");
        String session = parseStatPlaceholder(online, "stats_placeholder_session", "%playtime_current_formatted%");
        String total = parseStatPlaceholder(online, "stats_placeholder_total", "%playtime_total_formatted%");

        String title = plugin.getConfig()
                .getString("stats_embed_title", "Stats for {player}")
                .replace("{player}", targetName);

        String description = plugin.getConfig().getString("stats_embed_description",
                        "{status_emoji} **{status}**")
                .replace("{status_emoji}", statusEmoji)
                .replace("{status}", statusText)
                .replace("{last_ip}", "hidden")
                .replace("{player}", targetName);

        var embed = new EmbedBuilder()
                .setTitle(title)
                .setDescription(description)
                .setColor(isOnline
                        ? Color.decode(plugin.getConfig().getString("stats_embed_color_online", "#57F287"))
                        : Color.decode(plugin.getConfig().getString("stats_embed_color_offline", "#ED4245")))
                .setThumbnail("https://mc-heads.net/avatar/" + targetName + "/128")
                .addField("Kills", kills, true)
                .addField("Deaths", deaths, true)
                .addField("Money", money, true)
                .addField("Session", session, true)
                .addField("Total", total, true)
                .setFooter("Requested by " + author.getName(), author.getEffectiveAvatarUrl());

        event.getChannel().sendMessageEmbeds(embed.build()).queue();
    }

    private String parseStatPlaceholder(Player onlinePlayer, String configKey, String def) {
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") == null) return "0";
        String placeholder = plugin.getConfig().getString(configKey, def);
        if (placeholder == null || placeholder.isEmpty()) return "0";
        try {
            if (onlinePlayer != null) {
                return me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(onlinePlayer, placeholder);
            }
            return me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(
                    (org.bukkit.OfflinePlayer) null, placeholder);
        } catch (Exception e) {
            return "0";
        }
    }
}
