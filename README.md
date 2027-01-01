# Hexatech Ops Dashboard

Quarkus admin panel for Farma, Pčelinjak, Notification Service, CV Maker, Teren (+ custom repos).

## Features

- Login (single admin user, session cookie)
- Health cards for each service
- **Start / Stop / Restart / Deploy** (git pull + `docker compose up -d --build`)
- **Add service** form → saves to `data/services.json`
- Optional clone of new git repo into `/opt/<id>`

## Config model (`data/services.json`)

```json
{
  "services": [
    {
      "id": "plainday",
      "name": "Plainday",
      "gitUrl": "https://github.com/mardjo97/plainday.git",
      "deployPath": "/opt/plainday",
      "composeProject": "plainday",
      "composeFile": "docker-compose.yml",
      "healthUrl": "http://host.docker.internal:8091/q/health",
      "statsUrl": "http://host.docker.internal:8091/admin/stats",
      "adminKey": ""
    }
  ]
}
```

`deployPath` must be under `OPS_DEPLOY_ROOT` (default `/opt`).

## Deploy (server)

```powershell
.\deploy\deploy.ps1 -Environment prod -Setup
.\deploy\deploy.ps1 -Environment prod -Build
```

UI: http://SERVER:8090

Compose mounts:
- `/var/run/docker.sock` — control host Docker
- `/opt` → `/host/opt` — git + compose project dirs
- `/root/.ssh` (ro) — so **Deploy** in the UI can `git pull` `git@…` remotes (needs `openssh-client` in the image)
- `/var/log/hexatech-watchdog.log` — Watchdog page
- `/data` — persistent `services.json`

## Local run

```bash
./mvnw quarkus:dev
```

Local Start/Deploy needs Docker CLI on PATH. Seed file: `./data/services.json`.
