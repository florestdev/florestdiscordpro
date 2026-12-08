package ru.florestdev.florestDiscordPro;

import java.util.Deque;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.logging.Level;

public class TPSListener {
    private final FlorestDiscordPro plugin;
    private final Methods methods;
    private final Deque<Long> tickTimes = new ConcurrentLinkedDeque<>();
    private Runnable cancelTask;
    private long lastMeasurementTime = System.currentTimeMillis();
    private volatile double currentTPS = 20.0;
    private long lastNotificationSent = 0L;

    public TPSListener(FlorestDiscordPro plugin) {
        this.plugin = plugin;
        this.methods = plugin.getMethods();
    }

    public void startTask() {
        if (cancelTask != null) {
            return;
        }

        cancelTask = Sched.runGlobalTimer(plugin, () -> {
            long currentTime = System.currentTimeMillis();
            tickTimes.addLast(currentTime);
            long cutoff = currentTime - 1000L;
            while (true) {
                Long head = tickTimes.peekFirst();
                if (head == null || head >= cutoff) break;
                tickTimes.pollFirst();
            }

            long interval = currentTime - lastMeasurementTime;
            if (interval >= 1000L) {
                currentTPS = Math.min(20.0, tickTimes.size());
                int minimum = plugin.getConfig().getInt("tps_min", 15);
                if (currentTPS < minimum && (currentTime - lastNotificationSent > 300_000L)) {
                    sendLaggWarning();
                    lastNotificationSent = currentTime;
                }
                lastMeasurementTime = currentTime;
            }
        }, 1L, 1L);

        plugin.getLogger().log(Level.INFO, "Система отслеживания TPS (Discord) запущена");
    }

    private void sendLaggWarning() {
        String channelId = plugin.getConfig().getString("discord_channel_id");
        String message = plugin.getConfig().getString("message_tps_lagg", "На сервере упал TPS: {tps}")
                .replace("{tps}", String.format(Locale.ROOT, "%.2f", currentTPS));
        methods.sendDiscordMessage(channelId, message);
    }

    public double getCurrentTPS() {
        return currentTPS;
    }

    public void stopTask() {
        if (cancelTask != null) {
            cancelTask.run();
            cancelTask = null;
        }
        tickTimes.clear();
    }
}
