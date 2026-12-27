# Krikbuzz Live

## Local development in WSL

Install Java 21, Node.js, npm, and Docker Compose in WSL. The backend and Vite run directly in WSL; Docker runs only PostgreSQL and Redis. Both database ports are published on `127.0.0.1`, not on your network interfaces.

From the project root, create your local environment file and start the backing services:

```sh
cp .env.example .env
docker compose up -d db redis
```

In a WSL terminal, start Spring Boot:

```sh
set -a
source <(sed 's/\r$//' .env)
set +a
./mvnw spring-boot:run
```

The `sed` step strips Windows CRLF endings while loading `.env`; it avoids carriage returns being appended to host, port, and database values when sourcing a Windows-created file in WSL.

In another WSL terminal, start Vite:

```sh
cd frontend
npm install
npm run dev
```

Open [http://localhost:5173](http://localhost:5173). Vite proxies `/api` and WebSocket connections at `/ws` to Spring Boot on `localhost:8080`. PostgreSQL and Redis hosts, ports, and credentials are configurable in `.env`; the default hosts are `localhost`.

The backend uses Gemini when `GEMINI_API_KEY` is set in `.env`. Commentary is prewarmed in batches of 20 and cached by a SHA-256 hash of stable delivery facts, so identical cycle deliveries reuse the same text. These cache entries are independent of ball retention. Gemini requests are spaced by at least five seconds per backend instance and capped at `GEMINI_DAILY_CALL_LIMIT` (default 100) using Redis. After quota (429) or temporary server (503) responses, Gemini calls pause temporarily and template commentary is cached. Common Ask questions use keyword matching without Gemini; for other questions Gemini may select only a fixed query function, and Java computes the answer. Ask is limited to `ASK_DAILY_LIMIT` (default 20) per user per UTC day, and unanswerable questions are refused. If moderation cannot reach Gemini, the configured blocklist remains active. To run the application in Compose instead of starting Spring Boot on the host, use `docker compose --profile container-app up --build`; the profile passes these settings into the backend container.

The demo adds a saved ball every 2.5 seconds and streams updates to the scoreboard. For backend tests, run `./mvnw test` from the project root. To run the WebSocket load/reconnect check while the app is running, run `npm run test:websocket-load` from `frontend/`.

Stop local infrastructure with `docker compose down`. The named database volumes are retained.

## Production on AWS EC2

Install Docker Engine and the Docker Compose plugin on the EC2 instance. Point a DNS A/AAAA record for your public hostname at the instance, allow inbound TCP ports 80 and 443 (and optionally UDP 443 for HTTP/3), copy the project to the instance, then create and edit the environment file:

```sh
cp .env.example .env
```

Set `DOMAIN` to the hostname in DNS and set strong, unique values for `DATABASE_PASSWORD`, `REDIS_PASSWORD`, and `JWT_SECRET`. `JWT_SECRET` must be at least 32 bytes. Set `ADMIN_EMAIL` and `ADMIN_PASSWORD` to seed an administrator. `GEMINI_API_KEY` is optional. Never commit `.env`.

Build and start PostgreSQL, Redis, two application instances, and Caddy:

```sh
docker compose -f docker-compose.prod.yml up --build --scale app=2 -d
docker compose -f docker-compose.prod.yml logs -f app
```

The app and database ports are not published to the host. Caddy proxies HTTP/WebSocket traffic to the app service, obtains and renews the HTTPS certificate, and redirects HTTP to HTTPS. Redis pub/sub fans out committed ball/chat events to both instances, and a Redis lease elects one simulator leader. Browser connections replay saved balls from PostgreSQL after reconnecting.

Stop the production stack without deleting persistent database data:

```sh
docker compose -f docker-compose.prod.yml down
```

## Test logins

- Fan account: sign up from the web app with an email and password of at least eight characters.
- Local development admin: `admin@krikbuzz.local` / `local-admin-change-me` from the default `.env.example`, when the admin seeder is enabled. Change both for any shared or deployed environment.

## Feature status

- Live two-innings T20 demo, persistent sequence numbers, detailed scoring, reconnect/replay, and innings highlights.
- Signup/login, admin-only manual simulation, predictions, leaderboard, moderated chat, grounded Ask, and cached commentary.
- Two app instances, Redis pub/sub and simulator leadership, mobile-responsive UI, keyboard/screen-reader basics, and Caddy HTTPS are configured.

## Test log

- 2026-12-26: `mvn -B test` — 23 tests passed, 0 failures, against isolated PostgreSQL 17 and Redis 7 containers (Java 21).
- 2026-12-26: `npm run build` — passed with Node.js 22.
- 2026-12-26: `docker compose -f docker-compose.prod.yml config --quiet` — passed with temporary validation values.

## AI usage log

- Copilot AI assisted with the Redis fan-out/leader wiring, innings-summary endpoint, accessible UI states, deployment configuration, and documentation. No external service received repository code or credentials. Validation and final test outcomes are recorded above.

## Match behavior

The demo scores two T20 innings per cycle. Wides and no-balls add runs without consuming a legal ball; byes, wickets, strike rotation, run rate, and the second-innings target are included. After both innings, a new cycle starts without resetting the match's ball sequence.
