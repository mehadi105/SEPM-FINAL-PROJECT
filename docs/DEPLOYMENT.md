# TenderHaat — CI and VPS Deployment

TenderHaat is deployed at [https://tenderhaat.patronbd.shop](https://tenderhaat.patronbd.shop) on a VPS. The production stack uses [Docker Compose](../docker-compose.vps.yml), PostgreSQL, Nginx with Certbot TLS, Prometheus, and Grafana. See [the VPS deployment guide](../VPS_DEPLOY.md) for initial setup, environment variables, backups, restore, monitoring, and troubleshooting.

## CI checks

[GitHub Actions](../.github/workflows/ci.yml) runs on pushes to `feature/**`, `develop`, and `main`, on pull requests, and on manual dispatch. The `test` job runs `mvn -B -ntp clean verify` with PostgreSQL 16. After it passes, the `docker` job validates the Compose configuration and builds the application image.

## Release

1. Merge a reviewed feature pull request into `develop`, then merge a reviewed release pull request from `develop` into `main` after CI passes.
2. Update the VPS source to the reviewed `main` release. Keep the existing `.env` and Docker volumes on the server.
3. Rebuild and restart the stack:

   ```bash
   docker compose -f docker-compose.vps.yml up -d --build
   ```

4. Verify container status, the live health endpoint, and the Prometheus target:

   ```bash
   docker compose -f docker-compose.vps.yml ps
   curl -fsS https://tenderhaat.patronbd.shop/actuator/health
   docker compose -f docker-compose.vps.yml exec prometheus wget -qO- 'http://127.0.0.1:9090/api/v1/query?query=up%7Bjob%3D%22tenderhaat%22%7D'
   ```

GitHub Actions verifies the release; deployment to the VPS is performed on the server after the reviewed merge.
