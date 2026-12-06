# TenderHaat — VPS Deployment Guide

This repository contains everything needed to deploy TenderHaat on a Linux VPS (Ubuntu 22.04/24.04 or Debian 12+ with Docker):

- Full source (`src/`, `pom.xml`) and a multi-stage Java 21 `Dockerfile`
- Hardened `docker-compose.vps.yml` (PostgreSQL and Prometheus kept internal; app and Grafana bound to loopback by default)
- Automated setup, backup, and restore scripts (`setup-vps.sh`, `backup-db.sh`, `restore-db.sh`)
- Flyway migrations `V1` and `V2` for a fresh database; backup and restore scripts for existing data
- Reverse proxy templates (`reverse-proxy/Caddyfile`, `reverse-proxy/nginx-tenderhaat.conf`)
- Prometheus scraper and provisioned Grafana dashboard (`monitoring/`)

---

## 1. Prepare the VPS

Install Git, Docker Engine, and Docker Compose v2 on the VPS. Clone the reviewed release branch (or download its source archive), then enter the repository:

```bash
git clone https://github.com/mehadi105/SEPM-FINAL-PROJECT.git /var/tenderhaat
cd /var/tenderhaat
chmod +x setup-vps.sh backup-db.sh restore-db.sh
```

If `/var/tenderhaat` already exists, update it through the reviewed PR/release workflow and keep its existing `.env` and Docker volumes. Do not copy a development database or production credentials into Git.

---

## 2. Deploy With Docker Compose

### Option A — Behind Nginx or Caddy with a Domain (Recommended)
Run directly:

```bash
./setup-vps.sh
```

Then point your domain's DNS `A` record to your VPS IP and enable HTTPS:
- **Using Caddy (automatic Let's Encrypt HTTPS):** edit `reverse-proxy/Caddyfile` with your domain and reload Caddy (`sudo cp reverse-proxy/Caddyfile /etc/caddy/Caddyfile && sudo systemctl reload caddy`).
- **Using Nginx + Certbot:** install `nginx`, `certbot`, and `python3-certbot-nginx`; replace the example `server_name` in `reverse-proxy/nginx-tenderhaat.conf` with your domain; copy the file to `/etc/nginx/sites-available/tenderhaat`; symlink it from `/etc/nginx/sites-enabled/`; run `sudo nginx -t && sudo systemctl reload nginx`, then `sudo certbot --nginx -d yourdomain.com`. Renewals are handled by Certbot's system timer. For the current deployment, the domain is `tenderhaat.patronbd.shop`.

### Option B — Quick Direct-IP Check (No Domain Yet)
If you want to access `http://<vps-ip>:8080/` directly for quick testing:

```bash
APP_BIND_HOST=0.0.0.0 ./setup-vps.sh
sudo ufw allow 8080/tcp
```

*(Recommended: switch back to `APP_BIND_HOST=127.0.0.1` + Nginx/Caddy HTTPS and close port `8080` once your domain is attached.)*

---

## 3. View Generated Admin Credentials
`setup-vps.sh` generates strong random credentials in `.env` (`chmod 600 .env`), including `GRAFANA_ADMIN_PASSWORD`. Inspect them on the VPS with:

```bash
cat .env
```

---

## 4. Restore a Backup If Needed
By default, TenderHaat boots with a clean Flyway-migrated database + bootstrapped `ADMIN`. To restore a trusted backup instead:

```bash
./restore-db.sh backups/tenderhaat_YYYYMMDD_HHMMSS.sql.gz
```

---

## 5. Useful Operations
- **Check container status & logs:** `docker compose -f docker-compose.vps.yml ps` / `docker compose -f docker-compose.vps.yml logs -f app`
- **Backup PostgreSQL:** `./backup-db.sh`
- **Restart after `.env` changes:** `docker compose -f docker-compose.vps.yml up -d`
- **Rebuild after a reviewed source update:** `docker compose -f docker-compose.vps.yml up -d --build`

## 6. Prometheus and Grafana

Prometheus scrapes `app:8080/actuator/prometheus` every 15 seconds and stores seven days of samples. Keep `SERVER_PORT=8080` unless you also change the scrape target in `monitoring/prometheus.yml`. Grafana starts with a Prometheus data source and the **TenderHaat application** dashboard from `monitoring/grafana/`. Grafana is only published on VPS loopback port `GRAFANA_PORT` (`3000` by default; `3001` on the current VPS because port `3000` is occupied), so use an SSH tunnel to view it:

```bash
ssh -L 3001:127.0.0.1:3001 <vps-user>@<vps-host>
```

Open `http://127.0.0.1:3001` for the current VPS (or your configured local tunnel port), sign in as `admin` with `GRAFANA_ADMIN_PASSWORD` from the VPS `.env`, and open the **TenderHaat application** dashboard. The scrape health panel should show `1` after the first 15-second interval. Check target status and logs on the VPS with:

```bash
docker compose -f docker-compose.vps.yml exec prometheus wget -qO- 'http://127.0.0.1:9090/api/v1/query?query=up%7Bjob%3D%22tenderhaat%22%7D'
docker compose -f docker-compose.vps.yml logs --tail=50 prometheus grafana
```
