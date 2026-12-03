# saswatch relay (Cloudflare Worker)

When you're away from your iPhone, the watch uploads health data here over Wi-Fi. The iPhone app pulls it later.
The watch encrypts every batch with AES-256-GCM before it uploads. The key exists only on the watch and your iPhone,
so Cloudflare stores blobs it can't read. Unread batches are deleted after 30 days.

Analogy: an SQS queue backed by SQLite (D1), fronted by a tiny HTTPS function, with two API keys.

| Token | Held by | Can do |
|---|---|---|
| `WATCH_TOKEN` | watch | add batches only |
| `PHONE_TOKEN` | iPhone app | read and delete batches |

## One-time setup (on your Mac, in `relay/`)

```
npm install
npx wrangler login
npx wrangler d1 create saswatch
```

Copy the `database_id` it prints into `wrangler.toml`. Then:

```
npx wrangler d1 execute saswatch --remote --file=schema.sql
openssl rand -hex 32 | npx wrangler secret put WATCH_TOKEN
openssl rand -hex 32 | npx wrangler secret put PHONE_TOKEN
npx wrangler deploy
```

`deploy` prints your URL, for example `https://saswatch-relay.<you>.workers.dev`. Check it with:

```
curl https://saswatch-relay.<you>.workers.dev/health
```

Wrangler doesn't show a secret again after you set it, so generate each token into a variable first and keep it.
In practice, run `openssl rand -hex 32` yourself, copy the value, and paste it when `wrangler secret put` asks.

## Point the watch at it

Add these lines to `local.properties` in the repo root. That file is git-ignored, like a `.env` file.

```
saswatch.relayUrl=https://saswatch-relay.<you>.workers.dev
saswatch.watchToken=<the WATCH_TOKEN value>
```

Then rebuild and install (`./gradlew installDebug`). The watch uploads about every 15 minutes, and only on Wi-Fi.
The iPhone app gets the URL, the `PHONE_TOKEN` and the encryption key during setup.
