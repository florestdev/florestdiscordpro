package ru.florestdev.florestDiscordPro;

import com.earth2me.essentials.Essentials;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Collections;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

public final class FlorestDiscordPro extends JavaPlugin {

    private Methods methods;
    private DiscordManager discordManager;
    private TPSListener tpsListener;

    public static Essentials essentials;

    private TwoFactorDatabase twoFactorDatabase;
    private TwoFactorHandler twoFactorHandler;

    public static DiscordToTG discordToTG;

    public TwoFactorDatabase getTwoFactorDatabase() {
        return twoFactorDatabase;
    }

    public TwoFactorHandler getTwoFactorHandler() {
        return twoFactorHandler;
    }

    public DiscordToTG getDiscordToTG() {
        return discordToTG;
    }

    public void updateDiscordToTg(DiscordToTG discordToTG) {
        FlorestDiscordPro.discordToTG = discordToTG;
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();

        this.methods = new Methods(this);
        String token = getConfig().getString("discord_bot_token");

        if (token == null || token.isEmpty() || "your-token-here".equals(token)) {
            getLogger().severe("Токен Discord не указан в конфиге! Плагин выключается.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        this.twoFactorDatabase = new TwoFactorDatabase(this);
        if (!isEnabled()) return;

        this.twoFactorHandler = new TwoFactorHandler(this);
        this.discordManager = new DiscordManager(this, token);

        PluginCommand twoFaCmd = getCommand("2fa");
        if (twoFaCmd != null) {
            twoFaCmd.setExecutor(new TwoFactorCommand(this));
        }

        getServer().getPluginManager().registerEvents(new ChatListener(this, methods), this);

        PlayerTracker tracker = new PlayerTracker(this, methods);
        tracker.register();

        if (getConfig().getBoolean("command_tracking.enabled")) {
            new CommandTracker(this, methods).register();
        }

        PluginCommand mainCommand = getCommand("florestdiscord");
        if (mainCommand != null) {
            mainCommand.setExecutor(new CommandHandler(this, methods));
        }

        if (getConfig().getBoolean("enable_advancements")) {
            getServer().getPluginManager().registerEvents(new AchievementManager(this, methods), this);
        }

        if (getConfig().getBoolean("enable_tps_tracking")) {
            this.tpsListener = new TPSListener(this);
            this.tpsListener.startTask();
        }

        if (getConfig().getBoolean("support_prefix")
                && getServer().getPluginManager().getPlugin("LuckPerms") == null) {
            getLogger().warning("LuckPerms не найден, префиксы не будут отображаться.");
        }

        getServer().getPluginManager().registerEvents(new ServerStarted(this), this);
        essentials = (Essentials) Bukkit.getPluginManager().getPlugin("Essentials");

        String channelId = getConfig().getString("discord_channel_id");
        String startMsg = getConfig().getString("hello_message");
        Sched.runAsync(this, () -> {
            discordManager.start();
            methods.sendDiscordMessage(channelId, startMsg);
        });

        getLogger().info("FlorestDiscordPRO запущен");
    }

    @Override
    public void onDisable() {
        if (tpsListener != null) {
            tpsListener.stopTask();
        }

        if (discordManager != null && discordManager.getJda() != null) {
            String channelId = getConfig().getString("discord_channel_id");
            String byeMsg = getConfig().getString("goodbye_message", "Сервер выключен.")
                    .replace("{was_players}", String.valueOf(getServer().getOnlinePlayers().size()));

            try {
                var channel = channelId != null ? discordManager.getJda().getTextChannelById(channelId) : null;
                if (channel != null && byeMsg != null && !byeMsg.isEmpty()) {
                    channel.sendMessage(byeMsg)
                            .setAllowedMentions(Collections.emptyList())
                            .submit()
                            .get(3, TimeUnit.SECONDS);
                }
            } catch (Exception e) {
                getLogger().warning("Не удалось отправить сообщение при выключении: " + e.getMessage());
            }

            discordManager.stop();
        }

        if (twoFactorDatabase != null) {
            twoFactorDatabase.close();
        }
        if (methods != null) {
            methods.close();
        }

        getLogger().info("FlorestDiscordPRO выключен");
    }

    public DiscordManager getDiscordManager() {
        return discordManager;
    }

    public Methods getMethods() {
        return methods;
    }
}
