# Delivery — how a payment becomes a rank

There are three levels. Pick the one that matches how many orders you actually get,
not how many you hope to get.

---

## Level 0 — manual (do this first)

**No backend. No service. Works the day you open.**

1. Buyer picks Diamond on the site, pays ₹1,500 through a Razorpay Payment Link.
2. Razorpay emails/WhatsApps you *"Payment of ₹1,500 received"*.
3. You open the server console and paste:

   ```
   lp user Aryanteco parent add diamond
   ```

4. You reply in Discord: *"Diamond delivered — thanks."*

Two minutes per sale. At five sales a month this is the correct answer and building
anything more is procrastination dressed up as engineering.

**When to move on:** when you forget an order, or someone waits more than a few
hours. That's the actual signal.

---

## Level 1 — the relay (when you're past ~20 orders/month)

One small Node process on the same machine as the Minecraft server. It listens for
Razorpay's webhook, verifies it, runs the console command over RCON, and tells
Discord. About 120 lines.

```
Razorpay ──webhook──▶ relay.js ──RCON 127.0.0.1:25575──▶ Minecraft console
                          │
                          ├─▶ orders.json      (dedupe + audit trail)
                          └─▶ Discord webhook  ("₹1,500 Diamond → Aryanteco ✓")
```

### Why it has to live on the server box
RCON is plain TCP with a password. Exposing it to the internet is how servers get
taken over. On the same box, the relay talks to `127.0.0.1:25575` and nothing outside
ever touches it.

### Exposing it safely
Put the relay behind a **Cloudflare Tunnel** (`cloudflared`), not a port forward.
You get `https://api.zyromc.com` with TLS, your VPS IP stays hidden, and you can put
Cloudflare Access in front of it in one click.

### The three things that make it correct rather than "it seemed to work"

1. **Verify the signature.** Razorpay signs the raw body with HMAC-SHA256 using your
   webhook secret. Compare with `crypto.timingSafeEqual`. No signature, no delivery —
   otherwise anyone who finds the URL gives themselves ZYRO+.

2. **Dedupe on payment id.** Razorpay retries webhooks. Without a check, a retry is a
   second `/parent add` (harmless) or a second `eco give 1000` (not harmless — that's
   free coins). Store `payment.id` in `orders.json` and ignore repeats.

3. **Deliver on a fixed map, never on user input.**
   ```js
   const DELIVERY = {
     gold:     ign => `lp user ${ign} parent add gold`,
     emerald:  ign => `lp user ${ign} parent add emerald`,
     diamond:  ign => `lp user ${ign} parent add diamond`,
     zyro:     ign => `lp user ${ign} parent add zyro`,
     zyroplus: ign => `lp user ${ign} parent add zyroplus`,
   };
   ```
   The only buyer-supplied part is the Minecraft name — validate it against
   `/^[A-Za-z0-9_.]{3,20}$/` before it reaches the console. Never build a command out
   of a free-text field.

### Coins need the quantity, so their webhook is different
A Razorpay Payment Link is a fixed amount, which is why the site forces UPI-only when
someone orders 4 Party Keys (₹400). For coins/keys, the clean solution is the
**Orders API** rather than payment links: create an order server-side for
`price × qty`, put the qty in `notes`, and read it back in the webhook.

---

## Level 2 — managed store (Tebex / CraftingStore)

Handles checkout, delivery, refunds, chargebacks and VAT. Costs ~5% plus a monthly
fee, wants business details and pays out over a longer cycle. Given you're under 18
with no KYC and Razorpay is already the rail — this is the wrong door for now.

---

## What stays manual forever

**Direct UPI has no webhook.** Money lands in your bank account and the site never
hears about it. There is no bank API a minor can subscribe to that would change this.
So the UPI path ends with the buyer pasting their UTR into Discord, and you delivering
by hand. That is not a gap to fix — it's the reason UPI is the zero-fee option.

---

## Access control for the staff pages

`dashboard.html` and `owner.html` show player names and money. Put **Cloudflare
Access** in front of them (free up to 50 users, email one-time codes, no code to
write). Without it, anyone who guesses the filename sees yesterday's orders.
