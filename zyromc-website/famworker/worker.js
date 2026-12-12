/**
 * ZYROMC — FamGateway + delivery backend (Cloudflare Worker, free tier).
 *
 * The store page talks to this. FamGateway's API key lives here as a Worker secret and
 * never reaches a browser.
 *
 * Routes
 *   POST /create   { item, qty, ign, dc? }  -> order { order_id, payable_amount, qr_url, checkout_url, upi_intent }
 *   GET  /status?order_id=fg_XXXX           -> { status: 'success'|'pending'|'expired', utr?, sender_name? }
 *   POST /webhook                           -> FamGateway calls this when a UPI credit lands
 *   GET  /pending                           -> paid orders not yet delivered  (Bearer QUEUE_TOKEN)
 *   POST /ack       { order_id }            -> mark an order delivered          (Bearer QUEUE_TOKEN)
 *   GET  /health
 *
 * Delivery has three shapes, pick whichever your Discord bot already speaks:
 *
 *   A. PUSH  — your bot exposes an HTTP endpoint. Set DELIVERY_URL (+ optional template).
 *   B. PULL  — your bot polls GET /pending every 15s, runs the command, then POSTs /ack.
 *              Nothing else to configure.
 *   C. DISCORD — your bot watches a channel. Set DELIVERY_URL to that channel's webhook
 *              and DELIVERY_BODY to {"content":"{{command}}"}.
 *
 * Secrets / vars (wrangler secret put …), never in this file:
 *   FAM_API_KEY            your fam_… key
 *   ORDERS                 KV namespace binding
 *   QUEUE_TOKEN            shared secret for /pending + /ack
 *   DELIVERY_URL           push target (your bot, or a Discord channel webhook)
 *   DELIVERY_METHOD        POST (default) or GET
 *   DELIVERY_BODY          optional JSON template, see fill() below
 *   DELIVERY_HEADER_NAME / DELIVERY_HEADER_VALUE   optional static auth header
 *   DELIVERY_SIGN          '1' to add X-Relay-Signature (HMAC of the body with RELAY_SECRET)
 *   RELAY_SECRET           HMAC secret shared with your bot
 *   DISCORD_WEBHOOK        fallback/notify channel
 *   UPSTREAM               defaults to https://famgateway.in
 */

const UPSTREAM_DEFAULT = 'https://famgateway.in';

/* ------- the price table lives HERE, not in the browser ------- */
const CATALOG = {
  gold:      { name: 'Gold',      price: 400,  type: 'rank' },
  emerald:   { name: 'Emerald',   price: 800,  type: 'rank' },
  diamond:   { name: 'Diamond',   price: 1500, type: 'rank' },
  zyro:      { name: 'ZYRO',      price: 2000, type: 'rank' },
  zyroplus:  { name: 'ZYRO+',     price: 2500, type: 'rank' },
  coins100:  { name: '100 Coins', price: 50,   type: 'coins', amount: 100 },
  coins200:  { name: '200 Coins', price: 100,  type: 'coins', amount: 200 },
  coins400:  { name: '400 Coins', price: 200,  type: 'coins', amount: 400 },
  coins800:  { name: '800 Coins', price: 400,  type: 'coins', amount: 800 },
  coins1000: { name: '1000 Coins', price: 800,  type: 'coins', amount: 1000 },
  partykey:  { name: 'Party Key', price: 100,  type: 'keys', max: 10 },
};

const IGN_RE = /^[A-Za-z0-9_.]{3,20}$/;
const CORS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET,POST,OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type,Authorization',
  'Access-Control-Max-Age': '86400',
};

const json = (body, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store', ...CORS },
  });

/* ---------------- the command that gets run on the server ---------------- */
function commandFor(order) {
  const it = CATALOG[order.item];
  if (!it) return null;
  if (it.type === 'rank') return {
    command: `lp user ${order.ign} parent add ${order.item}`,
    key: order.item,
  };
  if (it.type === 'coins') return {
    command: `eco give ${order.ign} ${it.amount * order.qty}`,
    key: 'coins' + it.amount,
  };
  if (it.type === 'keys') return {
    command: `crate key give ${order.ign} party ${order.qty}`,
    key: 'party',
  };
  return null;
}

/* {{command}} {{ign}} {{item}} {{name}} {{qty}} {{key}} {{order_id}} {{utr}} {{amount}} */
function fill(template, vars) {
  return String(template).replace(/\{\{(\w+)\}\}/g, (m, k) =>
    vars[k] === undefined || vars[k] === null ? '' : String(vars[k]));
}

async function hmacHex(secret, body) {
  const key = await crypto.subtle.importKey(
    'raw', new TextEncoder().encode(secret || ''),
    { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  const sig = await crypto.subtle.sign('HMAC', key, new TextEncoder().encode(body));
  return [...new Uint8Array(sig)].map(b => b.toString(16).padStart(2, '0')).join('');
}

/* ---------------- POST /create ---------------- */
async function create(request, env) {
  let body;
  try { body = await request.json(); } catch { return json({ error: 'bad_json' }, 400); }

  const item = CATALOG[String(body.item || '')];
  if (!item) return json({ error: 'unknown_item' }, 400);

  const ign = String(body.ign || '').trim();
  if (!IGN_RE.test(ign)) return json({ error: 'bad_username' }, 400);

  let qty = parseInt(body.qty || 1, 10);
  if (!Number.isFinite(qty) || qty < 1) qty = 1;
  qty = Math.min(qty, item.max || 1);

  const amount = item.price * qty;                 // server-side total, never the client's

  const res = await fetch(`${env.UPSTREAM || UPSTREAM_DEFAULT}/api/create-order`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Api-Key': env.FAM_API_KEY },
    body: JSON.stringify({
      amount,
      customer_name: ign.slice(0, 40),
      webhook_url: `${new URL(request.url).origin}/webhook`,
    }),
  });
  const out = await res.json().catch(() => ({}));
  if (!res.ok || out.status !== 'success' || !out.data) {
    return json({ error: 'gateway_failed', detail: out }, 502);
  }

  const d = out.data;
  if (env.ORDERS) {
    await env.ORDERS.put(d.order_id, JSON.stringify({
      order_id: d.order_id, item: body.item, qty, ign,
      dc: String(body.dc || '').slice(0, 40),
      amount, created: Date.now(), paid: false, delivered: false, attempts: 0,
    }), { expirationTtl: 60 * 60 * 24 * 90 });
  }

  return json({
    order_id: d.order_id,
    payable_amount: d.payable_amount,
    qr_url: d.qr_url,
    checkout_url: d.checkout_url,
    upi_intent: d.upi_intent,
    expires_at_ist: d.expires_at_ist,
  });
}

/* ---------------- GET /status ---------------- */
async function status(url, env) {
  const id = url.searchParams.get('order_id') || '';
  if (!/^[A-Za-z0-9_]{4,40}$/.test(id)) return json({ error: 'bad_order_id' }, 400);
  const r = await fetch(`${env.UPSTREAM || UPSTREAM_DEFAULT}/api/checkout-status.php?order_id=${encodeURIComponent(id)}`,
    { headers: { 'Cache-Control': 'no-store' } });
  const d = await r.json().catch(() => ({}));
  return json({ status: d.status || 'pending', utr: d.utr || null, sender_name: d.sender_name || null });
}

/* ---------------- push the command somewhere ---------------- */
async function deliver(env, order, payload) {
  const it = CATALOG[order.item] || {};
  const built = commandFor(order) || { command: null, key: null };
  const vars = {
    command: built.command || '',
    ign: order.ign, item: order.item, name: it.name || order.item,
    qty: order.qty, key: built.key || '',
    order_id: payload.order_id, utr: payload.utr || '', amount: payload.amount,
  };

  if (!env.DELIVERY_URL) return { ok: false, status: 0, sent: null, error: 'DELIVERY_URL not set' };

  const body = env.DELIVERY_BODY
    ? fill(env.DELIVERY_BODY, vars)
    : JSON.stringify({ command: vars.command, ign: vars.ign, item: vars.item,
                       qty: vars.qty, order_id: vars.order_id, utr: vars.utr });

  const headers = { 'Content-Type': 'application/json' };
  if (env.DELIVERY_HEADER_NAME && env.DELIVERY_HEADER_VALUE) {
    headers[env.DELIVERY_HEADER_NAME] = env.DELIVERY_HEADER_VALUE;
  }
  if (env.DELIVERY_SIGN === '1') headers['X-Relay-Signature'] = await hmacHex(env.RELAY_SECRET, body);

  const method = (env.DELIVERY_METHOD || 'POST').toUpperCase();
  let r = null;
  try {
    r = await fetch(env.DELIVERY_URL, {
      method,
      headers,
      body: method === 'GET' ? undefined : body,
      signal: AbortSignal.timeout(8000),      // a hung bot must not stall the webhook
    });
  } catch (e) {
    return { ok: false, status: 0, sent: body, error: String((e && e.message) || e) };
  }
  const text = await r.text().catch(() => '');
  return { ok: r.ok, status: r.status, sent: body, response: text.slice(0, 300) };
}

async function notify(env, text) {
  if (!env.DISCORD_WEBHOOK) return;
  await fetch(env.DISCORD_WEBHOOK, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ content: text }),
  }).catch(() => null);
}

/* ---------------- POST /webhook ---------------- */
async function webhook(request, env) {
  const raw = await request.text();
  const sig = request.headers.get('X-FamGateway-Signature') || '';
  const expect = await hmacHex(env.FAM_API_KEY, raw);
  if (!sig || sig !== expect) return json({ error: 'bad_signature' }, 401);

  let p;
  try { p = JSON.parse(raw); } catch { return json({ error: 'bad_json' }, 400); }
  if (p.status !== 'success') return json({ ok: true, ignored: p.status || 'unknown' });

  const stored = env.ORDERS ? await env.ORDERS.get(p.order_id) : null;
  const order = stored ? JSON.parse(stored) : null;

  if (!order) {
    await notify(env, `⚠️ **Paid but UNMAPPED** — order \`${p.order_id}\`, UTR \`${p.utr}\`, ` +
                      `₹${p.amount}. No order record; check the FamGateway dashboard.`);
    return json({ ok: true, delivered: false, mapped: false });
  }

  const built = commandFor(order);
  const res = built ? await deliver(env, order, p) : { ok: false, status: 0, error: 'no command' };
  const delivered = !!res.ok;
  const attempts = (order.attempts || 0) + 1;

  if (env.ORDERS) {
    await env.ORDERS.put(p.order_id, JSON.stringify({
      ...order, paid: true, utr: p.utr, amount: p.amount,
      delivered, attempts, paid_at: Date.now(),
    }), { expirationTtl: 60 * 60 * 24 * 90 });
  }

  if (!delivered) {
    await notify(env, [
      '**PAID — needs a human (auto-delivery did not confirm)**',
      '`' + (built ? built.command : 'no command mapped') + '`',
      `Order \`${p.order_id}\` · UTR \`${p.utr || '—'}\` · ₹${p.amount}`,
      `Payer: ${p.sender_name || '—'} · ${CATALOG[order.item].name}${order.qty > 1 ? ' x' + order.qty : ''} → ${order.ign}`,
      'Still queued at `/pending` if your bot polls.',
    ].join('\n'));
  }
  return json({ ok: true, delivered, command: built ? built.command : null });
}

/* ---------------- POST /test-deliver ---------------- */
/* Fire a fake paid order at your bot so you can check the wiring without paying.
   curl -X POST $WORKER/test-deliver -H "Authorization: Bearer $QUEUE_TOKEN" \
        -H 'Content-Type: application/json' -d '{"item":"gold","ign":"Aryanteco"}'      */
async function testDeliver(request, env) {
  if (!authed(request, env)) return json({ error: 'unauthorised' }, 401);
  let b;
  try { b = await request.json(); } catch { b = {}; }
  const item = CATALOG[b.item || 'gold'];
  if (!item) return json({ error: 'unknown_item' }, 400);
  const ign = String(b.ign || 'TestPlayer');
  if (!IGN_RE.test(ign)) return json({ error: 'bad_username' }, 400);

  const order = { order_id: 'fg_TESTDELIVER', item: b.item || 'gold', qty: 1, ign };
  const res = await deliver(env, order, { order_id: order.order_id, utr: '000000000000', amount: item.price });
  return json({
    delivered: res.ok, http_status: res.status,
    sent_body: res.sent, their_response: res.response || null, error: res.error || null,
    command: (commandFor(order) || {}).command || null,
  });
}

/* ---------------- GET /pending  ·  POST /ack ---------------- */
function authed(request, env) {
  const h = request.headers.get('Authorization') || '';
  const t = h.replace(/^Bearer\s+/i, '');
  return !!env.QUEUE_TOKEN && t === env.QUEUE_TOKEN;
}

async function pending(request, env) {
  if (!authed(request, env)) return json({ error: 'unauthorised' }, 401);
  if (!env.ORDERS) return json({ orders: [] });

  const out = [];
  let cursor;
  do {
    const page = await env.ORDERS.list({ cursor, limit: 200 });
    for (const k of page.keys) {
      const rec = await env.ORDERS.get(k.name);
      if (!rec) continue;
      const o = JSON.parse(rec);
      if (o.paid && !o.delivered) {
        const built = commandFor(o);
        out.push({
          order_id: o.order_id, ign: o.ign, item: o.item, qty: o.qty,
          key: built ? built.key : null, command: built ? built.command : null,
          utr: o.utr || null, amount: o.amount,
        });
      }
    }
    cursor = page.list_complete ? undefined : page.cursor;
  } while (cursor);
  return json({ orders: out });
}

async function ack(request, env) {
  if (!authed(request, env)) return json({ error: 'unauthorised' }, 401);
  let b;
  try { b = await request.json(); } catch { return json({ error: 'bad_json' }, 400); }
  const id = String(b.order_id || '');
  if (!id) return json({ error: 'order_id_required' }, 400);
  if (!env.ORDERS) return json({ ok: true });
  const rec = await env.ORDERS.get(id);
  if (!rec) return json({ error: 'unknown_order' }, 404);
  const o = JSON.parse(rec);
  o.delivered = true; o.delivered_at = Date.now();
  await env.ORDERS.put(id, JSON.stringify(o), { expirationTtl: 60 * 60 * 24 * 90 });
  return json({ ok: true, order_id: id });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === 'OPTIONS') return new Response(null, { headers: CORS });
    try {
      if (url.pathname === '/create' && request.method === 'POST') return await create(request, env);
      if (url.pathname === '/status' && request.method === 'GET') return await status(url, env);
      if (url.pathname === '/webhook' && request.method === 'POST') return await webhook(request, env);
      if (url.pathname === '/pending' && request.method === 'GET') return await pending(request, env);
      if (url.pathname === '/ack' && request.method === 'POST') return await ack(request, env);
      if (url.pathname === '/test-deliver' && request.method === 'POST') return await testDeliver(request, env);
      if (url.pathname === '/health') return json({ ok: true, catalog: Object.keys(CATALOG) });
      if (url.pathname === '/') return json({ ok: true, routes: ['/create', '/status', '/webhook', '/pending', '/ack', '/test-deliver'] });
      return json({ error: 'not_found' }, 404);
    } catch (err) {
      return json({ error: 'worker_error', message: String((err && err.message) || err) }, 500);
    }
  },
};
