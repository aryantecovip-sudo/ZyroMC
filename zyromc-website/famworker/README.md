# ZYROMC · FamGateway backend (Cloudflare Worker)

This is the piece that lets the store take **FamGateway UPI payments for real**:
the store page asks this Worker for a payment order, the Worker asks FamGateway
using your secret API key, and the browser gets back only a QR + deep link +
order id. The key never reaches the browser.

```
store.html ──► POST /create ──► worker ──► famgateway.in/api/create-order
                                    │
                                    └──► KV: order_id → { item, qty, ign }

browser polls ──► GET /status?order_id=… ──► famgateway.in/api/checkout-status.php
FamGateway    ──► POST /webhook (HMAC) ──► worker ──► your bot (push or pull) ──► console
```

## 1. Create the KV namespace (order memory)

```bash
cd famworker
npx wrangler login
npx wrangler kv namespace create ORDERS
```

Copy the printed `id` into `wrangler.toml` and uncomment the `[[kv_namespaces]]` block.

## 2. Add your secrets — never put them in a file

```bash
npx wrangler secret put FAM_API_KEY        # fam_…  (FamGateway dashboard → API Keys)
npx wrangler secret put DISCORD_WEBHOOK    # optional but recommended to start
# later, once the relay exists (see ranks/DELIVERY.md):
npx wrangler secret put RELAY_URL
npx wrangler secret put RELAY_SECRET
```

## 3. Deploy

```bash
npx wrangler deploy
# → https://zyromc-pay.<your-subdomain>.workers.dev
```

Check it: `curl https://…workers.dev/health` → `{"ok":true,"catalog":[…]}`

## 4. Point FamGateway's webhook at it

FamGateway dashboard → Webhooks → `https://…workers.dev/webhook`
The Worker verifies every call with `X-FamGateway-Signature`
(HMAC-SHA256 of the raw body, keyed with your API key) and rejects anything else.

## 4b. Wire delivery to a consumer

**If you're using the ZYRODelivery plugin (`../plugin/`), skip this section entirely** — it
uses pull mode already, you only set `QUEUE_TOKEN` and the plugin's `config.yml`.

Otherwise, three shapes are supported, pick one:

## Wire delivery to your Discord bot

Your bot already runs console commands, so the Worker never needs server access — it just has
to hand it a command in a shape your side accepts. Pick **one**:

### A. Push — your bot has an HTTP endpoint  ✅ *your setup*

Four commands, then a test:

```bash
npx wrangler secret put DELIVERY_URL            # https://your-bot/hook
npx wrangler secret put DELIVERY_HEADER_NAME    # X-Api-Key      (skip if your bot needs none)
npx wrangler secret put DELIVERY_HEADER_VALUE   # your bot's token
npx wrangler secret put QUEUE_TOKEN             # long random string, only used by /test-deliver
npx wrangler deploy
```

Then verify **before** anyone pays:

```bash
curl -X POST https://zyromc-pay.<you>.workers.dev/test-deliver \
  -H "Authorization: Bearer <QUEUE_TOKEN>" \
  -H 'Content-Type: application/json' \
  -d '{"item":"gold","ign":"Aryanteco"}'
```

You get back exactly what was sent and what your bot answered:

```json
{ "delivered": true, "http_status": 200,
  "sent_body": "{\"command\":\"lp user Aryanteco parent add gold\",\"ign\":\"Aryanteco\",…}",
  "command": "lp user Aryanteco parent add gold" }
```

`delivered:false` means your bot didn't answer 2xx — `http_status` and `their_response` tell you
why. Nothing was charged; no order was created.

**Default payload**
```json
{ "command": "lp user Aryanteco parent add diamond",
  "ign": "Aryanteco", "item": "diamond", "qty": 1,
  "order_id": "fg_A1B2C3D4", "utr": "420987654321" }
```

Your bot builds the command itself? Ignore `command` and use `item` + `qty` + `ign` — they're
the raw purchase, never the client's word for it. Different field names? `DELIVERY_BODY`:

```json
{"cmd":"{{command}}","player":"{{ign}}","rank":"{{key}}","id":"{{order_id}}","secret":"abc"}
```

Placeholders: `{{command}} {{ign}} {{item}} {{name}} {{qty}} {{key}} {{order_id}} {{utr}} {{amount}}`
(`{{key}}` is the catalogue key — `diamond`, `coins800`, `party`.)

Add `DELIVERY_SIGN=1` **and** `RELAY_SECRET` and every request carries an `X-Relay-Signature`
header — HMAC-SHA256 of the exact body string — so your bot can prove it came from us.

Requests time out after 8 seconds, so a stuck bot can never hang the payment webhook.

### B. Pull — your bot asks for work (nothing to configure but the token)
```bash
npx wrangler secret put QUEUE_TOKEN   # any long random string
```
Your bot, every 15 seconds:
```
GET  /pending      Authorization: Bearer <QUEUE_TOKEN>
→ {"orders":[{"order_id":"fg_A1B2C3D4","ign":"Aryanteco","command":"lp user Aryanteco parent add diamond","key":"diamond","qty":1,"utr":"420987654321","amount":1500}]}

run the command, then:
POST /ack          Authorization: Bearer <QUEUE_TOKEN>
{"order_id":"fg_A1B2C3D4"}
```
Paid orders sit in KV until acked, so a payment that lands while the server and bot are both
offline is delivered on next boot. `/ack` is what stops double delivery.

### C. Discord — your bot watches a channel
```bash
npx wrangler secret put DELIVERY_URL    # that channel's webhook URL
npx wrangler secret put DELIVERY_BODY   # {"content":"{{command}}"}
```
The Worker posts the raw command as a channel message; your bot picks it up as usual.
Keep `DISCORD_WEBHOOK` set separately if you want a *second*, notifications-only channel.

**Whatever you choose:** keep a fallback human channel. If delivery does not confirm, the Worker
posts the command with `PAID — needs a human` and the order stays in `/pending`.

## 5. Point the site at it

In `store.html`, find `var CONFIG` and set:

```js
famApi: 'https://zyromc-pay.<your-subdomain>.workers.dev',
```

That's it. The FamGateway tab switches from "no link set" to a **Get my UPI QR**
button: it shows the live QR, the exact amount, an "Open UPI app" button, and
polls every 3 seconds until the bank credit lands, then prints the UTR.

## What happens when someone pays

1. FamGateway sees the bank credit and calls `/webhook`.
2. The Worker verifies the signature, looks up `order_id` in KV, and builds the command:
   - rank  → `lp user <IGN> parent add <key>`
   - coins → `eco give <IGN> <amount>`
   - keys  → `crate key give <IGN> party <qty>`
3. If `RELAY_URL` is set the command is POSTed there (HMAC-signed with `RELAY_SECRET`)
   and the Minecraft server runs it automatically.
4. If no relay yet, the Worker posts the paid order to `DISCORD_WEBHOOK` so a human
   can paste the command in the console.

Delivery tiers and the relay design are in `ranks/DELIVERY.md`.

## Non-negotiable rules

- **The API key stays a Worker secret.** Never paste it into `store.html`,
  `store.js`, or a chat window — anyone with it can create orders on your account.
- **Prices live in `CATALOG` inside `worker.js`**, not in the browser. The store
  sends `item` + `qty`; the Worker computes the amount. Editing a price means
  editing it in both places (store front-end and here) — the Worker's copy is the
  one that gets charged.
- The Worker caps Party Keys at 10 per order, same as the site.
- FamGateway must have an **active gateway** in its dashboard (FamPay Gmail IMAP,
  or Paytm for Business) or `create-order` will fail — the Worker returns
  `gateway_failed` in that case.

## Local test

```bash
npx wrangler dev            # http://127.0.0.1:8787
curl -s 127.0.0.1:8787/health
```

Use a **test** amount first (₹1 via the FamGateway dashboard) before switching the
site over — FamGateway settles straight into your UPI with no escrow, so a wrong
price charges a real person.
