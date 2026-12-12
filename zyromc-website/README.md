# ZYROMC — website package

**Before you upload:** everything is ready except the domain baked into the SEO tags. If you
are deploying to a Cloudflare Pages project named `zyromc`, `https://zyromc.pages.dev` is
correct and you can upload as-is. On any other domain, run this once first:

```bash
ZYRO_DOMAIN=https://yourdomain.com python3 polish_site.py   # rewrites canonical, OG, sitemap, robots
```

**Also in this folder:** `plugin/ZYRODelivery-1.0.0.jar` — the server plugin that delivers paid
orders in-game (see `plugin/install.txt`), and `LAUNCH.md`, the launch checklist.

Seven pages, no build step. Each page is a single file with its CSS and JS inline, so the
whole site works by just opening `index.html`.

**Design:** full-bleed photo hero, icon navigation, card rows — the layout you pointed at.
Sky-blue and blue throughout, Inter typeface, no external images (the artwork is embedded
in `index.html` as base64, so it works offline and on any host with zero setup).

| File | What it is | Public? |
|---|---|---|
| `index.html` | Home: hero, server row, top players, news, Discord, **store teaser**, team, FAQ, join | yes |
| `store.html` | **The store**: five ranks, coins, party keys, checkout, how delivery works | yes |
| `stats.html` | Leaderboard, playtime, K/D, balances | yes |
| `vote.html` | Five vote sites, reward ladder, top voters | yes |
| `legal.html` | Rules, terms, privacy, refunds | yes |
| `dashboard.html` | Staff dashboard + **Store Manager** | no — never link it |
| `owner.html` | Owner-only money numbers | no — never link it |
| `img/` | The four artworks used on the homepage | — |
| `pay.js` | Payment settings exported from `dashboard.html` | yes (loaded automatically) |
| `404.html` | Styled not-found page (auto-generated, `noindex`) | yes |
| `robots.txt`, `sitemap.xml` | Search-engine plumbing | yes |

**Navigation:** Home · Store · Stats · Vote · Rules, plus a "Play Now" button. Every page
carries the same header, with the current page highlighted.

## Swapping in your own screenshots
The homepage ships with four AI-generated images embedded directly in the HTML.
There is also an `img/` folder holding the same four files. **Replace a file in `img/`
keeping the same name** (`hero.jpg`, `news1.jpg`, `news2.jpg`, `discord.jpg`) and the page
picks it up automatically — no editing needed. `hero.jpg` wants roughly 1700×900.


## The catalogue (as built)

| Product | Price | Delivery command |
|---|---|---|
| Gold | ₹400 | `lp user <IGN> parent add gold` |
| Emerald | ₹800 | `lp user <IGN> parent add emerald` |
| Diamond | ₹1,500 | `lp user <IGN> parent add diamond` |
| ZYRO | ₹2,000 | `lp user <IGN> parent add zyro` |
| ZYRO+ | ₹2,500 | `lp user <IGN> parent add zyroplus` |
| 100 / 200 / 400 / 800 / 1000 Coins | ₹50 / ₹100 / ₹200 / ₹400 / ₹800 | `eco give <IGN> <amount>` |
| Party Key | ₹100 (1–10 per order) | `crate key give <IGN> party <qty>` |

Server-side setup — the five LuckPerms groups, inheritance, a promote track and every
permission node — is in `ranks/luckperms-setup.txt` (paste it into the console).
Delivery levels and the Razorpay-relay plan are in `ranks/DELIVERY.md`.

**Check this before you launch:** 800 Coins costs ₹400 (₹0.50 per coin) but 1000 Coins
costs ₹800 (₹0.80 per coin) — the bigger pack is the worse deal. Either drop 1000 Coins
to about ₹450 or make it 1,600 Coins at ₹800. Change it in the Store Manager in ten
seconds; the site takes the price you set.

## Editing payments without touching code

Open `dashboard.html` → **Payment settings**. You can set, by hand:

- UPI id and payee name
- the EMI threshold
- the FamGateway worker URL
- a **Razorpay link and a FamGateway link for each of the 11 products**
- **any number of extra payment methods** — PhonePe, Paytm, bank transfer, a Cashfree link…
  each one becomes its own tab in checkout, and `{amount}` in a link is replaced by the total

Then press **Download pay.js** and upload it next to `store.html`, overwriting the one that
ships with the site. That is the entire publish step — `store.html` already loads it, and a
site rebuild never touches it. Values save in that browser until you export.

Skeleton of the exported file:

```js
window.ZYRO_PAY = {
  upi: "aaryanchavan@fam", payee: "Aaryan Chavan", emiMin: 1500, famApi: "",
  razorpayLinks: { diamond: "https://rzp.io/…" },
  famLinks: {},
  methods: [
    { label: "PhonePe", sub: "instant · zero fee", kind: "link",
      target: "https://paytm.me/zyro?amount={amount}", note: "Opens the PhonePe page." },
    { label: "Bank transfer", sub: "NEFT / IMPS", kind: "note",
      target: "", note: "A/c 1234… · IFSC HDFC0000123" }
  ]
};
```

`kind` is `link` (a checkout page), `upi` (a bare UPI id the player pays directly) or
`note` (instructions only, no button).

## Payment methods

Checkout offers three, in this order:

| Tab | What it does | Needs |
|---|---|---|
| **Card / UPI · Razorpay** | Card, netbanking, UPI, and card EMI on orders from ₹1,500 | Razorpay Payment Links (one per product) |
| **UPI direct** | `upi://` deep link + QR to your UPI id, buyer sends proof in Discord | nothing — works today |
| **UPI · FamGateway** | hosted FamGateway page, confirmed automatically | one FamGateway link per product |

Your UPI id and payee name are already set (`aaryanchavan@fam` / `Aaryan Chavan`) in
`CONFIG.upi` and `CONFIG.payee`, in `store.html` and in `index.html`.

### FamGateway links
`CONFIG.famLinks` mirrors `razorpayLinks`:

```js
famLinks: { gold:'', emerald:'', diamond:'', zyro:'', zyroplus:'',
            coins100:'', coins200:'', coins400:'', coins800:'', coins1000:'',
            partykey:'' }
```

Make a hosted payment link for each product in your FamGateway account, paste the URL in the
matching slot. Empty slot → that product falls back to Razorpay/UPI and the tab says so.
Quantity orders (2+ Party Keys) always use direct UPI, same as Razorpay.

**Why links and not the live API?** A static site can't call `api/qr.php` safely — your API
key would sit in the page source for anyone to read. Fixed links are pre-created by you, so
nothing secret ships to the browser. If you want truly dynamic orders + webhook verification
(FamGateway tells a server the moment money lands, and the server runs the LuckPerms command
by itself), that needs a small backend — a Cloudflare Worker is free and about 40 lines. Ask
and I'll build it.

## Making FamGateway fully automatic

The store's FamGateway tab has two modes:

- **Links only** (works now): paste hosted payment links into `CONFIG.famLinks`.
- **Live orders** (recommended): deploy `famworker/` to Cloudflare, then set
  `CONFIG.famApi` to the Worker URL. The tab then shows a real QR per order and
  confirms the payment by itself. See `famworker/README.md`.

The Worker keeps your `fam_…` API key server-side — that key can create real orders,
so it must never appear in `store.html` or in a chat message. If a key has ever been
pasted somewhere public, revoke it in the FamGateway dashboard and issue a new one.

## Razorpay links

`CONFIG.razorpayLinks` now has eleven slots, one per product:

```js
razorpayLinks: { gold:'', emerald:'', diamond:'', zyro:'', zyroplus:'',
                 coins100:'', coins200:'', coins400:'', coins800:'', coins1000:'',
                 partykey:'' }
```

Leave a slot empty and that product quietly falls back to direct UPI. Quantity orders
(2+ Party Keys) always use UPI, because a fixed Payment Link can't carry a quantity.

## Open it in VS Code
1. `File → Open Folder…` → choose this folder.
2. Install the **Live Server** extension by Ritwick Dey.
3. Right-click `index.html` → **Open with Live Server** → opens at `http://127.0.0.1:5500`.

No extension? In this folder run `python -m http.server 5500` and open
`http://127.0.0.1:5500`.

## Edit these 5 things before going live
Open `index.html`, search for `var CONFIG` (near the bottom of the file):

```js
var CONFIG = {
  name: 'ZYROMC',
  ip: 'play.zyromc.online',                    // <- real server IP
  discord: 'https://discord.gg/YOUR-INVITE',   // <- real invite
  upi: 'yourupi@okhdfcbank',                   // <- your UPI id
  payee: 'Your Name',                          // <- name shown in the UPI app
  razorpayLinks: { gold:'', emerald:'', diamond:'', zyro:'', zyroplus:'',
                   coins100:'', coins200:'', coins400:'', coins800:'', coins1000:'',
                   partykey:'' }   // <- one Razorpay link per product
};
```

The same block sits in **`store.html`** too (that is where `razorpayLinks` is read), so the
IP and name fill in everywhere. The homepage teaser only links to `store.html` — it carries
no checkout of its own.

**How payment behaves**
- Razorpay link filled in for an item → the "Pay ₹X securely" button opens it.
- Razorpay link empty → that button hides and the page offers direct UPI
  (deep link + QR) built from `upi` and `payee`.
- So the store already works with only a UPI id; adding Razorpay links upgrades it.

**Vote page:** four lists are live and wired:

| # | Site | Your page |
|---|---|---|
| 1 | planetminecraft.com | `planetminecraft.com/server/zyromc/vote/` |
| 2 | topg.org | `topg.org/minecraft-servers/server-689412` |
| 3 | minecraft-mp.com | `minecraft-mp.com/server-s367679` |
| 4 | minecraftservers.org | `minecraftservers.org/vote/695330` |

Each link is in the anchor's `href` **and** in `CONFIG.votes` at the bottom of the file.
Sign up for minecraft-server-list.com too, send the link, and a fifth row gets added.
Because there are four lists, the reward ladder reads "all 4 sites in a day" and
"28 votes in a week" (4 × 7). Change those numbers if you add or drop a list.

## Orange "Owner:" notes
You'll see a few yellow setup notes while you edit locally. They disappear
automatically once the site is on a real domain — they only show on
`file://`, `localhost` and `127.0.0.1`. Nothing to delete.

## Store Manager (staff)
1. Open `dashboard.html` (Live Server) and scroll to **Store Manager**.
2. Edit any item: name, price, per-unit, badge text, badge colour, perks,
   which tier is highlighted, and the delivery console command.
   Add / reorder / delete items with the buttons on each row.
3. Press **Download store.js** (or **Copy JS array** if downloads are blocked).
4. Save `store.js` next to `store.html`, then add this line to **`store.html`**
   just **above** the last `<script>` block:

   ```html
   <script src="store.js"></script>
   ```

5. Refresh — the store page now uses your items. Change a price in the
   manager, download again, re-upload and the price changes on the store.

Edits are saved in that browser's `localStorage` until you export them.

## Put it online (free)
- **Netlify Drop** → `app.netlify.com/drop`, drag this folder in. Done.
- **Cloudflare Pages** → Workers & Pages → Create → Pages → Upload assets.
  You get `zyromc.pages.dev`.

Upload only the four public pages if you don't want the staff pages online.
If you do upload them, put **Cloudflare Access** (free for up to 50 users) in
front of `dashboard.html` and `owner.html` — they show player names and money.

## Still needed from you
1. Real server IP.
2. Discord invite link.
3. UPI id + the name shown in the payment app.
4. Four Razorpay Payment Link URLs (one per tier).
5. Five vote-site URLs.
