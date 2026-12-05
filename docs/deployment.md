# Deployment

Files: `Dockerfile` (multi-stage, JRE 17, non-root), `docker-compose.yml` (local demo with PostgreSQL and optional
Prometheus and Grafana), `render.yaml` (Render web service and database), `.github/workflows/ci.yml`.

The repository records no test of a deployed environment.

## Before any start against an existing database

> **Back up the database first.** On the next start, every pending migration up to V23 (for a V14 database: V15 to V23)
> runs automatically. Some change or delete rows. **V21 is one way**: it drops `identity_users.role`, so an earlier
> version of the application cannot run afterwards; the way back is restoring the backup. Each effect is listed in
> [database.md](database.md#upgrading-a-v14-database).

> **A sandbox gateway must never be enabled where money is real.** Leave `PAYMENT_MOCK_ENABLED`,
> `PAYMENT_BKASH_ENABLED` and `PAYMENT_NAGAD_ENABLED` unset or `false`. All three are simulations: they move no money and
> let a buyer mark their own order as paid. `render.yaml` sets none of them.

The Docker image and `render.yaml` check `/actuator/health`, which is public and fails while the database is
unreachable. `render.yaml` selects no Spring profile: never set `SPRING_PROFILES_ACTIVE=demo` on a hosted service (the
demo seeder also refuses a non-local database host).

## Release steps

1. Merge into `main` through a reviewed pull request; CI must pass.
2. In Render, create the Blueprint from `render.yaml` and set every `sync: false` variable. `DB_URL` must be in
   `jdbc:postgresql://host:5432/database` form.
3. Store the service's deploy hook URL as the GitHub secret `RENDER_DEPLOY_HOOK_URL`. The `deploy` job calls it.
4. Check that Flyway applied every migration, then bootstrap an admin once and switch the flag off.
5. Verify `/actuator/health`, signin, checkout, notifications and chat, then record the URL in README.

## Upgrading an existing database

- Upgrading from before V17: everyone has to sign in again.
- Unpaid online orders are cancelled `ORDER_UNPAID_EXPIRY` (default 24 hours) after their latest payment attempt, and
  never sooner than that after the V20 migration ran. A retry starts a new period. Confirm or fail pending payments
  within it. Cash on delivery orders never expire.
- A completed simulated payment that has a gateway transaction id can be refunded only while that gateway is enabled.

## Settings to decide

| Variable | Note |
| --- | --- |
| `APP_TIMEZONE` | Zone shown on pages, default Asia/Dhaka. An unknown id stops the application at startup |
| `JWT_SECRET`, `JWT_COOKIE_SECURE` | Stable random key; cookies Secure over HTTPS |
| `APP_WEBSOCKET_ALLOWED_ORIGINS` | The live origin, or chat cannot connect |
| `SERVER_FORWARD_HEADERS_STRATEGY` | `native` behind a trusted proxy (set in `render.yaml`), so rate limits see client addresses |
| `COMMISSION_FLAT_RATE_PERCENT`, `COMMISSION_CATEGORY_RATES` | Resale commission, default 5 (the minimum) |
| `SPRINGDOC_ENABLED` | `false` hides the API documentation; when on, any signed-in account can read it |

## Monitoring

Prometheus and Grafana are configured in compose only and **receive no application data**: by the owner's decision
`/actuator/prometheus` is ADMIN only, and no scraper credential exists. `render.yaml` does not expose the endpoint; by
default only `health` is exposed.

## Limits

Run one instance: chat message limits, the notification queue and the chat message broker are held in memory. Sign-in,
sign-up and listing limits are in the database. Flash messages use an HTTP session. JWT logins survive restarts while the
signing key is unchanged. Without `PAYMENT_SANDBOX_SIGNING_SECRET`, open simulated payment pages stop working after a
restart.
