# Hexatech Ops Dashboard

Quarkus admin panel for Farma, Pčelinjak, Notification Service, and CV Maker.

- **Auth:** single admin user (session cookie)
- **Health:** polls each service `/q/health`
- **Stats:** polls `/admin/stats` with `X-Admin-Key` (shows “not implemented” until each backend adds it)

## Deploy (server)

Same style as Farma / notification-service:

```powershell
# config.local already prepared for beeback (or copy from config.example)
.\deploy\deploy.ps1 -Environment prod -Setup
.\deploy\deploy.ps1 -Environment prod -Build
```

UI: http://SERVER:8090  

Login: `OPS_ADMIN_USERNAME` / `OPS_ADMIN_PASSWORD` from `deploy/config.local`.

## Run locally

```bash
cp .env.example .env
# set OPS_ADMIN_PASSWORD
./mvnw quarkus:dev
```

Open http://localhost:8090 — login with `admin` / your password.

## Docker

```bash
docker compose up -d --build
```

Port default: **8090**.

## Adding /admin/stats on backends

Each backend should expose (admin-key protected):

```http
GET /admin/stats
X-Admin-Key: ...
```

Example JSON:

```json
{
  "usersTotal": 120,
  "usersActive7d": 45
}
```

Until then, the dashboard still shows UP/DOWN health.
