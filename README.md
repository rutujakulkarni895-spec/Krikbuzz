# Krikbuzz Live

A real-time cricket match centre with a simulated T20 match, predictions, fan chat and AI commentary and Q&A.

**Live:** https://krikkbuzz.duckdns.org
**Stack:** Java 21, Spring Boot, React, Vite, PostgreSQL, Redis, Gemini, Caddy, Docker Compose

## Run locally
Needs Java 21, Node 22 and Docker.

```sh
cp .env.example .env
docker compose up -d db redis
set -a; source <(sed 's/\r$//' .env); set +a
./mvnw spring-boot:run
```

In a second terminal:

```sh
cd frontend && npm install && npm run dev
```

Open http://localhost:5173. `GEMINI_API_KEY` is optional.

## Deploy
Point a domain at the server, open ports 80 and 443, and set `DOMAIN`, `DATABASE_PASSWORD`, `REDIS_PASSWORD`, `JWT_SECRET` and the admin variables in `.env`.

```sh
docker compose -f docker-compose.prod.yml up -d --build
```

## Test login
Fan: `DEMO_EMAIL` / `DEMO_PASSWORD`

## Feature status
- Sign up, login, fan and admin roles
- Live two-innings match with replay after reconnecting
- Predictions and leaderboard
- Chat with rate limit and moderation
- AI commentary, Ask the Match and innings highlights, with fallbacks
- Two app instances with Redis pub/sub
- Not built: push notifications, offline PWA, voice

## Test log
- 26 Dec: `mvn test`, 23 passed
- 26 Dec: `npm run build` passed
- 27 Dec: live `/api/health` returned ok over HTTPS
- 50-client load test: not run

## AI usage log
- GitHub Copilot: code, deployment configuration and documentation.
- Claude: planning, prompts, AWS setup and debugging help, and README editing.
- Gemini: used by the app for commentary, Q&A and moderation.
