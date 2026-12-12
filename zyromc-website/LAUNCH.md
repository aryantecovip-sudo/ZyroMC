# ZYROMC — launch checklist

Work down the list. Everything in **A** you can do without me; everything in **B** needs a
decision or a number from you.

---

## A. Do these before you share the link (about 40 minutes)

### 1. Payments — the only thing that makes the site earn
Nothing works until this is done. Two ways, both fine:

**Fast path — direct UPI (already live).** Nothing to do. Buyers scan the QR or tap
"Open UPI app", pay `aaryanchavan@fam`, and send you the UTR in Discord. You deliver by hand.
Downside: manual.

**Better path — Razorpay links (card, netbanking, UPI, EMI).** In the Razorpay dashboard,
create one **Payment Link** per product — 11 of them, each with a fixed amount and a short
description:

| Product | Amount |
|---|---|
| Gold / Emerald / Diamond / ZYRO / ZYRO+ | ₹400 / ₹800 / ₹1,500 / ₹2,000 / ₹2,500 |
| Coins 100 / 200 / 400 / 800 / 1000 | ₹50 / ₹100 / ₹200 / ₹400 / ₹800 |
| Party Key | ₹100 |

Then: open `dashboard.html` → **Payment settings** → paste each link → **Download pay.js** →
upload `pay.js` next to `store.html`. Done — no code, no rebuild.

**Best path — FamGateway live orders.** Deploy `famworker/` (see its README), put the Worker
URL in the **FamGateway worker URL** box in the same panel, export `pay.js`. The tab then shows
a real QR per order, confirms itself, and can auto-deliver.

### 1b. Delivery — the plugin (5 minutes)
Everything above only takes money; this is what hands out the goods.

1. Drop `plugin/ZYRODelivery-1.0.0.jar` into the server's `plugins/` folder, restart.
2. `npx wrangler secret put QUEUE_TOKEN` (long random string), `npx wrangler deploy`.
3. In `plugins/ZYRODelivery/config.yml`: `worker-url`, `queue-token`, `poll-seconds: 5`.
4. `/zyrodelivery reload`, then `/zyrodelivery` — it should read "no errors since boot".
5. Buy 100 Coins yourself and watch for
   `[ZYRODelivery] delivered fg_XXXX -> eco give YourName 100`.

It pays out in about 5 seconds, survives the server being offline at purchase time, and can
only ever run rank / coin / crate-key commands (whitelist in `plugin/README.md`).

### 2. Any other method you take, by hand
Same panel → **Extra payment methods**. PhonePe, Paytm, bank transfer, a Cashfree link —
each becomes its own checkout tab. Put `{amount}` in a link where the price belongs:
`https://paytm.me/zyro?amount={amount}`.

### 3. Domain — the one thing still fake in the files
Every page carries `og:url`, a canonical link and `sitemap.xml` under the placeholder
`https://zyromc.pages.dev`. If you deploy to a Cloudflare Pages project called `zyromc` that
is already correct. If you use a custom domain (or Netlify), fix it in one step:

```bash
ZYRO_DOMAIN=https://zyromc.com python3 polish_site.py   # then copy site/* to the upload folder
```

That rewrites the canonical links, the OG tags, `sitemap.xml` and the `Sitemap:` line in
`robots.txt` in one pass. Nothing else in the site hardcodes the domain.

- Deploy: drag the folder into **Netlify Drop**, or Cloudflare Pages → Upload assets.
- Point `play.zyromc.online` at the server (A record or SRV — that's the Minecraft side, not
  this site). It already resolves and both 25565 and 19132 were reachable when this was built.

### 3b. Lock the two admin pages (10 minutes, free)
`dashboard.html` and `owner.html` are `noindex` and linked from nowhere, but that is
obscurity, not a lock — anyone who types the URL sees the payment panel. It holds no keys
(the UPI id is public on the store anyway), so this is privacy, not a breach. The proper fix
on Cloudflare is free:

Cloudflare dashboard → **Zero Trust → Access → Applications → Add an application → Self-hosted**
→ path `yourdomain.com/dashboard.html` (repeat for `owner.html`) → policy: *Allow* → emails:
yours → done. You get an email OTP before the page loads. Netlify's equivalent
(password protection) is a paid plan; Cloudflare Access is not.

### 4. Check the four things search engines read
- `<title>` and `<meta name="description">` on each page — already written, per page.
- `rel="canonical"` on each page — written by `polish_site.py`, points at `DOMAIN`.
- `robots.txt` — present, blocks `/dashboard.html` and `/owner.html`, names the sitemap.
- `sitemap.xml` — present, five public pages, clean URLs (`/` not `/index.html`).
- 404 page — present, styled like the site, `noindex`.

### 5. Test the store once with real money
Buy the cheapest thing (100 Coins, ₹50) yourself, end to end, on a phone. Confirm the QR
amount, the UTR, and the delivery. Delete the order afterwards in the dashboard.

---

## B. Waiting on you (the site stays half-real until these land)

| # | Item | Why it matters |
|---|---|---|
| 1 | **Real numbers**: top players, leaderboard, news items, vote standings | Right now they're demo data. Public demo data on a live server reads as fake. |
| 2 | **Real screenshots** in `img/` (hero + news) | The four artworks are AI-generated placeholders. |
| 3 | **1000 Coins pricing** — ₹800 is a worse rate than 800 Coins at ₹400 | A player who does the maths sees a bad deal and trusts the store less. Suggested: 1000 Coins ≈ ₹450. |
| 4 | **Rule 3.5** — repeat offender "ban up to 3 hours" | Almost certainly meant to be 3 days; it's next to 14-day griefing bans. |
| 5 | **`CONFIG.discord` invite permanence** | `discord.gg/WUYAax4s8P` — make sure it's a never-expiring invite, not a 7-day one. |

---

## Rebuilding the site (only needed if the HTML changes)

```bash
python3 build_v7.py && python3 build_store.py
for f in stats vote legal dashboard owner; do cp site_archive/dark-$f.html site/$f.html; done
python3 light_port.py
python3 patch_dashboard_ranks.py
python3 patch_vote.py
python3 patch_dashboard_payments.py
python3 polish_site.py
```

`pay.js` is **not** touched by a rebuild — payment settings survive.

## What is where

| File | Purpose |
|---|---|
| `store.html` | the store + checkout; loads `pay.js` |
| `pay.js` | payment settings, exported from `dashboard.html` |
| `dashboard.html` | staff tools: orders, **store manager**, **payment settings** (`noindex`) |
| `owner.html` | money numbers only (`noindex`) |
| `famworker/` | optional Cloudflare Worker for automatic FamGateway payments |
| `plugin/` | **ZYRODelivery.jar** — the server plugin that delivers orders in-game + `install.txt` |
| `ranks/` | LuckPerms setup + delivery tiers |
| `robots.txt`, `sitemap.xml`, `404.html` | launch plumbing |

---

## What the last pass fixed (all verified in a headless browser)

- **A card pane with no Razorpay link was a dead end.** It showed no Pay button at all. Now it
  says *"Card payments open shortly"* and offers a one-tap switch to UPI with the amount filled in.
- **The store opened on a tab that couldn't take money.** With no links configured it now opens
  on UPI; the moment one Razorpay link exists it opens on Razorpay as before.
- **"Or pay monthly" rendered as an empty box** under any item cheaper than ₹1,500 —
  `[hidden]` was losing to `display:flex`. Fixed globally.
- **Clicking the plan card did nothing** — only the small *Choose* button worked. The whole card
  now selects the item.
- **Delivery copy contradicted the plugin.** "Delivered by hand, under 24h" is gone from the
  homepage, the store badges, the FAQ and the meta descriptions. Card/FamGateway now say
  automatic; direct UPI honestly says it is checked by hand. The 24h refund promise stays.
- **The hero said "Server Online" even when it wasn't.** It now flips to "Server Offline" with a
  red dot when `api.mcsrvstat.us` says the server is down.
- **`legal.html` linked to a `#news` anchor that didn't exist.** Added.
- **No canonical links anywhere**, `og:url` on the 404 page said `legal.html`, and
  `robots.txt` shipped its sitemap line commented out. All corrected.
- **The homepage was 611 KB of embedded artwork**; it is now 431 KB with no visible loss.
- `store.js` "missing asset" in the dashboard was a false positive (it is text in a `<code>` block).

Still true and still yours to decide: the five items in table **B**, the domain in step 3, and
the placeholder `play.zyromc.online` server address if that ever changes.
