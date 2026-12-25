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

Install Docker Engine and the Docker Compose plugin on the EC2 instance. Copy the project to the instance, then create and edit the production environment file:

```sh
cp .env.example .env
```

Set strong, unique values for `DATABASE_PASSWORD`, `REDIS_PASSWORD`, and `JWT_SECRET` in `.env`. `JWT_SECRET` must be at least 32 bytes. Set `ADMIN_EMAIL` and `ADMIN_PASSWORD` if you want to seed an administrator. Set `GEMINI_API_KEY` to enable Gemini-backed commentary, Ask function selection, and chat moderation; it is optional. Do not commit `.env`.

Build and start the complete production stack:

```sh
docker compose -f docker-compose.prod.yml up --build -d
docker compose -f docker-compose.prod.yml logs -f app
```

The production image builds the React app and Spring Boot serves it on port 8080. Only the app port is published; PostgreSQL and Redis have no published ports and are reachable only inside the Compose network. Configure your EC2 security group to allow only the app port needed by your deployment (or put a TLS reverse proxy in front of it).

Stop the production stack without deleting persistent database data:

```sh
docker compose -f docker-compose.prod.yml down
```

## Match behavior

The demo scores two T20 innings per cycle. Wides and no-balls add runs without consuming a legal ball; byes, wickets, strike rotation, run rate, and the second-innings target are included. After both innings, a new cycle starts without resetting the match's ball sequence.
