# ZYRODelivery — plugin for the Minecraft server

Turns a paid order into an in-game command, automatically, a few seconds after the money
lands. No RCON, no open ports, no Discord bot in the path.

```
FamGateway ──► Cloudflare Worker ──► (queue in KV)
                                          ▲   │
                       GET /pending  ─────┘   │  POST /ack
                                          │   ▼
                              ZYRODelivery (this plugin) ──► console: lp user … parent add …
```

The server only makes **outbound HTTPS**, so it works on any panel, behind any firewall,
and keeps working when your IP changes. If the server is offline when someone pays, the order
waits in the queue and is delivered on next boot.

---

## Install (5 minutes)

1. **Upload the jar.** `ZYRODelivery-1.0.0.jar` → the server's `plugins/` folder, restart.
2. **Set the token in the Worker** (once):
   ```bash
   npx wrangler secret put QUEUE_TOKEN      # e.g. a 40-char random string
   npx wrangler deploy
   ```
3. **Edit `plugins/ZYRODelivery/config.yml`**:
   ```yaml
   worker-url: "https://zyromc-pay.YOUR-SUBDOMAIN.workers.dev"
   queue-token: "the same string you just set"
   poll-seconds: 5
   discord-webhook: ""     # optional, see below
   ```
4. `/zyrodelivery reload` in-game, then `/zyrodelivery` to see the status line.

It starts polling 2 seconds after boot and every `poll-seconds` after that.

---

## What it will and will not run

The plugin **does not trust the Worker blindly**. A command has to match one of these shapes
or it is logged and skipped:

```
lp user <player> parent add (gold|emerald|diamond|zyro|zyroplus)
eco give <player> <1–7 digits>
crate key give <player> party (1–10)
```

So a compromised queue, a typo in the Worker, or a broken order can never run `op`,
`stop`, `deop`, or anything else. Set `strict-whitelist: false` in the config only if you
know exactly why you're doing it.

Player names are constrained to `[A-Za-z0-9_.]{3,20}` — same rule the store uses.

---

## Discord notifications (optional)

Put a channel webhook in `discord-webhook` and every delivery posts one line there:

> Delivered `lp user Aryanteco parent add diamond` (order fg_A1B2C3D4, Aryanteco)

That's a plain webhook — no bot token, no DiscordSRV. If you'd rather use your existing bot's
channel, paste that channel's webhook URL; if your bot reads the channel itself you can leave
this empty, since the Worker can also message it directly.

---

## Commands

| Command | What it does |
|---|---|
| `/zyrodelivery` | Status: worker URL, interval, last check, deliveries, last error |
| `/zyrodelivery check` | Poll right now instead of waiting |
| `/zyrodelivery reload` | Re-read `config.yml` |
| `/zyrodelivery undo <order_id>` | Forgets an id so it can be delivered again (use with care) |

Alias: `/zd`. Permission: `zyrodelivery.admin` (default: op).

---

## Testing without paying

Two ways, both safe:

1. **`/zyrodelivery check`** — forces a poll. With nothing pending it logs nothing.
2. **From the Worker side** — put a fake order through the real path:
   ```bash
   curl -X POST $WORKER/test-deliver -H "Authorization: Bearer $QUEUE_TOKEN" \
        -H 'Content-Type: application/json' -d '{"item":"gold","ign":"YOUR_IGN"}'
   ```
   That posts to the bot hook, not the queue — to exercise *this plugin*, watch the console
   after a real ₹50 purchase instead. Check the log for:
   ```
   [ZYRODelivery] delivered fg_XXXXXXXX -> lp user Aryanteco parent add gold
   ```

---

## Why it can't deliver twice

`delivered.txt` (in `plugins/ZYRODelivery/`) keeps every order id it has run, and the Worker
also keeps the order until `/ack` succeeds. So:

- crash after running the command, before the ack → on reboot the id is already in
  `delivered.txt`, so it acks without running it again;
- the same file also survives a plugin restart, so a retried webhook is a no-op.

Cap is 5,000 ids (`/zyrodelivery undo <id>` if you ever need to force a re-run).

---

## Building it yourself

The jar in this folder is already built. To rebuild:

```bash
mvn clean package          # or: ./build.sh /path/to/spigot-api-1.16.5-R0.1-SNAPSHOT.jar
```

Compiled against the Spigot **1.16.5** API with Java 8 bytecode, which loads on 1.16 → 1.21+
(Paper, Purpur, Spigot). Uses only the stable API: config, scheduler, `dispatchCommand`.
No shaded libraries — the JSON reader is 150 lines in `Json.java`.

## If something looks wrong

| Symptom | Cause |
|---|---|
| `401` in the log | `queue-token` doesn't match the Worker's `QUEUE_TOKEN` |
| `poll failed: HTTP 404` | `worker-url` is wrong, or the Worker isn't deployed yet |
| Orders never appear | The Worker has none: is the FamGateway webhook pointed at `/webhook`? |
| `REFUSED command … (not in whitelist)` | The command doesn't match the catalogue — check `CATALOG` in the Worker |
| Delivered twice | Only possible if `delivered.txt` was deleted mid-flight; `/zyrodelivery undo` is the manual lever |
