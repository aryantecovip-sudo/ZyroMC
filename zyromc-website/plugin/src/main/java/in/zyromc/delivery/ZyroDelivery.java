package in.zyromc.delivery;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * ZYRODelivery - pulls paid orders from the ZYROMC worker and delivers them in-game.
 *
 * Flow, every few seconds:
 *   GET  {worker}/pending        (Bearer token)   -> orders that are paid and not delivered
 *   run  each command on the server console       (main thread, whitelist-checked)
 *   POST {worker}/ack            (Bearer token)   -> mark delivered, so it never runs twice
 *
 * No open ports, no RCON. The server only ever makes outbound HTTPS, so this works on
 * shared hosts, behind any panel, and survives an IP change.
 */
public final class ZyroDelivery extends JavaPlugin {

    /* Command shapes we will run. Anything else is refused, even if the Worker sends it. */
    private static final Pattern[] ALLOWED = {
        Pattern.compile("^lp user ([A-Za-z0-9_.]{3,20}) parent add (gold|emerald|diamond|zyro|zyroplus)$"),
        Pattern.compile("^eco give ([A-Za-z0-9_.]{3,20}) ([0-9]{1,7})$"),
        Pattern.compile("^crate key give ([A-Za-z0-9_.]{3,20}) party ([1-9]|10)$"),
    };

    private String workerUrl;
    private String token;
    private int pollSeconds;
    private boolean strict;
    private String discordWebhook;
    private boolean verbose;

    private final Set<String> delivered = new LinkedHashSet<String>();
    private File deliveredFile;

    private volatile boolean running;
    private volatile boolean polling;
    private volatile long lastPollMs;
    private volatile String lastError = "";
    private volatile int deliveredTotal;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        deliveredFile = new File(getDataFolder(), "delivered.txt");
        loadDelivered();

        final ZyroDelivery plugin = this;
        int ticks = Math.max(1, pollSeconds) * 20;
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, new Runnable() {
            @Override public void run() { poll(); }
        }, 40L, ticks);                                  // first check 2s after boot
        getLogger().info("ZYRODelivery enabled - polling " + workerUrl + " every " + pollSeconds + "s");
    }

    @Override
    public void onDisable() {
        running = false;
        saveDelivered();
    }

    private void loadSettings() {
        reloadConfig();
        workerUrl = String.valueOf(getConfig().getString("worker-url", "")).trim();
        while (workerUrl.endsWith("/")) workerUrl = workerUrl.substring(0, workerUrl.length() - 1);
        token = String.valueOf(getConfig().getString("queue-token", "")).trim();
        pollSeconds = getConfig().getInt("poll-seconds", 5);
        strict = getConfig().getBoolean("strict-whitelist", true);
        discordWebhook = String.valueOf(getConfig().getString("discord-webhook", "")).trim();
        verbose = getConfig().getBoolean("verbose", false);

        if (workerUrl.isEmpty() || workerUrl.contains("YOUR-SUBDOMAIN")) {
            getLogger().warning("worker-url is not set in config.yml - deliveries are OFF.");
        }
        if (token.isEmpty()) {
            getLogger().warning("queue-token is not set - the Worker will answer 401.");
        }
    }

    /* ------------------------------------------------------------------ poll */

    private void poll() {
        if (polling) return;
        if (workerUrl.isEmpty() || token.isEmpty() || workerUrl.contains("YOUR-SUBDOMAIN")) return;
        polling = true;
        running = true;
        try {
            String body = http("GET", workerUrl + "/pending", null);
            lastPollMs = System.currentTimeMillis();
            if (body == null) return;

            List<Object> orders = Json.arr(Json.obj(Json.parse(body)).get("orders"));
            if (orders.isEmpty()) { lastError = ""; return; }
            if (verbose) getLogger().info("pending orders: " + orders.size());

            for (Object raw : orders) {
                if (!running) return;
                Map<String, Object> o = Json.obj(raw);
                String id = Json.str(o.get("order_id"));
                String cmd = Json.str(o.get("command"));
                String ign = Json.str(o.get("ign"));
                if (id == null || id.isEmpty()) continue;
                if (delivered.contains(id)) { ack(id); continue; }   // ran before a crash

                if (cmd == null || cmd.isEmpty()) {
                    getLogger().warning("order " + id + " has no command (unknown item) - left for a human");
                    continue;
                }
                if (strict && !allowed(cmd)) {
                    getLogger().warning("REFUSED command for order " + id + " (not in whitelist): " + cmd);
                    continue;                                        // do not ack: a human can look
                }

                runOnMain(cmd);
                delivered.add(id);
                deliveredTotal++;
                trimDelivered();
                saveDelivered();
                ack(id);
                getLogger().info("delivered " + id + " -> " + cmd);
                notifyDiscord(cmd, id, ign);
            }
            lastError = "";
        } catch (Exception e) {
            lastError = e.getMessage() == null ? e.toString() : e.getMessage();
            getLogger().warning("poll failed: " + lastError);
        } finally {
            polling = false;
        }
    }

    private void runOnMain(final String cmd) {
        final ZyroDelivery plugin = this;
        if (Bukkit.isPrimaryThread()) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
            return;
        }
        Bukkit.getScheduler().runTask(plugin, new Runnable() {
            @Override public void run() { Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd); }
        });
    }

    private void ack(String orderId) {
        try {
            String payload = "{\"order_id\":\"" + orderId.replace("\"", "") + "\"}";
            http("POST", workerUrl + "/ack", payload);
        } catch (Exception e) {
            getLogger().warning("ack failed for " + orderId + ": " + e.getMessage());
        }
    }

    private void notifyDiscord(String cmd, String id, String ign) {
        if (discordWebhook.isEmpty()) return;
        try {
            String msg = "Delivered `" + cmd + "` (order " + id + (ign == null ? "" : ", " + ign) + ")";
            String body = "{\"content\":\"" + msg.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
            http("POST", discordWebhook, body);
        } catch (Exception ignored) { }
    }

    private boolean allowed(String cmd) {
        for (Pattern p : ALLOWED) if (p.matcher(cmd).matches()) return true;
        return false;
    }

    /* ------------------------------------------------------------------ http */

    private String http(String method, String urlStr, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(5000);
        c.setReadTimeout(10000);
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("User-Agent", "ZYRODelivery/1.0 (+zyromc)");
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            OutputStream os = c.getOutputStream();
            os.write(body.getBytes(StandardCharsets.UTF_8));
            os.close();
        }
        int code = c.getResponseCode();
        BufferedReader r = new BufferedReader(new InputStreamReader(
                code >= 400 ? c.getErrorStream() : c.getInputStream(), StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) sb.append(line);
        r.close();
        c.disconnect();
        if (code >= 400) throw new IOException("HTTP " + code + " from " + urlStr + ": " + sb);
        return sb.toString();
    }

    /* ------------------------------------------------------- local bookkeeping */

    private void loadDelivered() {
        if (!deliveredFile.exists()) return;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(deliveredFile), StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty()) delivered.add(line);
            }
        } catch (IOException e) {
            getLogger().warning("could not read delivered.txt: " + e.getMessage());
        } finally {
            close(r);
        }
    }

    private synchronized void saveDelivered() {
        PrintWriter w = null;
        try {
            if (!getDataFolder().exists()) getDataFolder().mkdirs();
            w = new PrintWriter(new OutputStreamWriter(new FileOutputStream(deliveredFile), StandardCharsets.UTF_8));
            for (String id : delivered) w.println(id);
        } catch (IOException e) {
            getLogger().warning("could not write delivered.txt: " + e.getMessage());
        } finally {
            if (w != null) w.close();
        }
    }

    private void trimDelivered() {
        while (delivered.size() > 5000) {
            String first = delivered.iterator().next();
            delivered.remove(first);
        }
    }

    private void close(BufferedReader r) {
        if (r != null) try { r.close(); } catch (IOException ignored) { }
    }

    /* ---------------------------------------------------------------- command */

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase() : "status";

        if (sub.equals("reload")) {
            loadSettings();
            sender.sendMessage("\u00a7a[ZYRO] settings reloaded - polling every " + pollSeconds + "s");
            return true;
        }
        if (sub.equals("check")) {
            final ZyroDelivery plugin = this;
            Bukkit.getScheduler().runTaskAsynchronously(plugin, new Runnable() {
                @Override public void run() { poll(); }
            });
            sender.sendMessage("\u00a7a[ZYRO] checking for paid orders now…");
            return true;
        }
        if (sub.equals("undo")) {                    // emergency: forget one order id
            if (args.length < 2) { sender.sendMessage("\u00a7cusage: /zyrodelivery undo <order_id>"); return true; }
            delivered.remove(args[1]);
            saveDelivered();
            sender.sendMessage("\u00a7e[ZYRO] removed " + args[1] + " from the delivered list");
            return true;
        }

        long ago = lastPollMs == 0 ? -1 : (System.currentTimeMillis() - lastPollMs) / 1000L;
        sender.sendMessage("\u00a7b\u00a7lZYRODelivery");
        sender.sendMessage("\u00a77 worker: \u00a7f" + (workerUrl.isEmpty() ? "(not set)" : workerUrl));
        sender.sendMessage("\u00a77 interval: \u00a7f" + pollSeconds + "s   \u00a77last check: \u00a7f"
                + (ago < 0 ? "never" : ago + "s ago"));
        sender.sendMessage("\u00a77 delivered this session: \u00a7f" + deliveredTotal
                + "   \u00a77on record: \u00a7f" + delivered.size());
        if (!lastError.isEmpty()) sender.sendMessage("\u00a7c last error: \u00a7f" + lastError);
        else sender.sendMessage("\u00a7a no errors since boot");
        sender.sendMessage("\u00a77/zyrodelivery check | reload | undo <order_id>");
        return true;
    }

    /** Exposed for the build's smoke test - proves the whitelist rejects junk. */
    public static boolean isAllowedForTest(String cmd) {
        for (Pattern p : ALLOWED) if (p.matcher(cmd).matches()) return true;
        return false;
    }

    public static List<String> describeWhitelist() {
        List<String> out = new ArrayList<String>();
        for (Pattern p : ALLOWED) out.add(p.pattern());
        return Collections.unmodifiableList(out);
    }
}
