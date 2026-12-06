# Pustok

A book marketplace: new books and used-book resales from approved merchants, community book exchange with
chat and photo sharing, checkout with payments, and notifications. Built with Spring Boot 4.1.2 (Java 17), Spring
Security, JPA, Flyway, Thymeleaf and PostgreSQL.

**No real money moves anywhere in this project.** Cash on delivery is only recorded;

## Roles

| Role     | Can do                                                                                                               |
| -------- | -------------------------------------------------------------------------------------------------------------------- |
| BUYER    | Browse, cart, order, pay, cancel unpaid orders, exchange used books, apply to become a merchant                      |
| MERCHANT | Manage own books (including cover photos), list used books for resale, and fulfil own shipments                      |
| ADMIN    | Accounts, merchant applications, categories, all orders, delivery, payment confirmation, refunds, listing moderation |

Roles are many-to-many (`identity_roles`, `identity_user_roles`). Public signup creates `BUYER`; an approved merchant
holds `BUYER` and `MERCHANT`; no page or API grants `ADMIN`, which comes from the one-time bootstrap
([docs/admin-access.md](docs/admin-access.md)).

## Features

- **Identity & security**: JWT login (HttpOnly cookie or Bearer token), logout and sign-out on all devices (token
  versioning), many-to-many roles (`BUYER`, `MERCHANT`, `ADMIN`), account enable/disable, PostgreSQL-backed rate limits,
  CSRF protection, host-prefixed cookies, and a strict Content-Security-Policy without inline scripts or styles.
- **Catalog & merchant management**: Search and paging across new books, merchant resales, and community exchanges;
  book detail pages; merchant application & admin review workflow; category CRUD; merchant book CRUD with optimistic
  locking, listing rate limits, and optional JPEG/PNG cover photo uploads (re-encoded to JPEG, up to 2 MiB); automatic
  hiding of disabled/demoted accounts' listings.
- **Cart & checkout**: Carts for both new books and resale listings, live nav cart counter, server-side totals,
  concurrency-safe stock reservation, and idempotent checkout.
- **Payments**: Cash on delivery plus optional simulated gateways (test card, bKash, Nagad) with signed single-use
  callbacks; admin payment confirmation/failure and recorded refunds (no real money moves).
- **Orders & fulfilment**: Per-merchant shipment state machine (`PLACED` → `PROCESSING` → `SHIPPED` → `DELIVERED` /
  `DELIVERY_FAILED` → `RETURNED`, plus `CANCELLED`), buyer/admin unpaid cancellation, scheduled expiry of overdue unpaid
  online orders, and automatic stock/listing restoration.
- **Resale, exchange & chat**: Merchant-only used-book resale with flat and category-based commission strategies;
  community book exchange listings and offer lifecycle (`PROPOSED`, `ACCEPTED`, `REJECTED`, `WITHDRAWN`); real-time
  participant-only STOMP WebSocket chat with paged history and image uploads (JPEG, PNG, WebP, GIF up to 3 MB).
- **Notifications & time**: Event-driven in-app notifications (orders, payments, delivery issues, returns, refunds,
  accepted exchanges; email sender is a logging stub) and UTC storage displayed in a configurable timezone (default
  `Asia/Dhaka`).
- **Demo data & operations**: Idempotent `demo` profile seeder, OpenAPI / Swagger UI, Docker Compose setup, Render
  deployment manifest, GitHub Actions CI/CD, and Actuator health/metrics endpoints.

## Architecture

A modular monolith: `identity`, `market`, `cart`, `order`, `payment`, `chat`, `notification`, plus the small shared
`time` package. The module diagram, boundary rules and their documented exceptions are in
[architecture.md](architecture.md).

## ER diagram

23 application tables across 27 Flyway migrations (`V1`–`V27`). See [docs/er-diagram.md](docs/er-diagram.md).

## API and routes

Most features are server-rendered pages. The main JSON endpoints:

| Method | Path                                                      | Access              |
| ------ | --------------------------------------------------------- | ------------------- |
| POST   | /api/auth/register, /api/auth/login                       | Public              |
| GET    | /api/auth/me                                              | Signed in           |
| POST   | /api/auth/logout, /api/auth/logout-all                    | Signed in           |
| GET    | /api/notifications                                        | Signed in, own only |
| POST   | /api/notifications/{id}/read, /api/notifications/read-all | Signed in, own only |
| GET    | /api/admin/users                                          | ADMIN               |
| PUT    | /api/admin/users/{id}/roles                               | ADMIN               |
| POST   | /api/admin/users/{id}/signout                             | ADMIN               |
| PATCH  | /api/admin/users/{id}/enabled                             | ADMIN               |

Every route with its role: [docs/routes.md](docs/routes.md). OpenAPI for `/api/**` is at `/swagger-ui.html` and
`/v3/api-docs` after signing in. In Swagger UI the logo in the top bar is drawn without its colours, because the
Content-Security-Policy blocks the one inline style Swagger UI adds for it.

To try a write in Swagger UI, choose **Authorize** and paste an access token; a Bearer call needs no CSRF token. One
way to get a token (local demo account shown):

```bash
jar=$(mktemp)
csrf=$(curl -s -c "$jar" http://localhost:8081/api/auth/csrf | sed -E 's/.*"token":"([^"]+)".*/\1/')
curl -s -b "$jar" -H "X-XSRF-TOKEN: $csrf" -H 'Content-Type: application/json' \
  -d '{"email":"admin@demo.pustok.local","password":"PustokDemo-2026"}' http://localhost:8081/api/auth/login
```

## Design patterns

| Pattern         | Main files (under `src/main/java/com/example/EPustok/`)                                    |
| --------------- | ------------------------------------------------------------------------------------------ |
| Strategy        | `payment/PaymentGateway.java`, `market/CommissionStrategy.java`                            |
| Factory         | `payment/PaymentGatewayFactory.java`                                                       |
| State           | `order/OrderState.java`, `market/ExchangeState.java`                                       |
| Observer        | `notification/NotificationEventListener.java` and the `*Event` records                     |
| Template Method | `notification/AbstractNotificationSender.java`                                             |
| Builder         | `notification/NotificationMessage.java`, `notification/NotificationView.java`              |
| Repository      | `market/Books.java`, `identity/UserRepository.java`, `notification/NotificationStore.java` |

The full table, with implementations, is in [architecture.md](architecture.md#design-patterns).

## Run with Docker (local demo)

```bash
docker compose --env-file .env.docker.example up --build -d
# open http://localhost:8081
docker compose --env-file .env.docker.example stop      # stop and keep the demo database
docker compose --env-file .env.docker.example down -v   # stop and delete the demo database
```

Always pass `--env-file`; without it Compose would auto-load `.env`. The values in the example file are for local use
only. See the comments in `docker-compose.yml`. A demo stack that is already running keeps its old image until it is
started again with `--build`; its database is then migrated.

The stack runs the `demo` profile, which seeds accounts, books, orders and chats into its own local database and turns
on the simulated payment gateways. Sign in as `admin@demo.pustok.local`, `seller1@demo.pustok.local` or
`buyer1@demo.pustok.local`; the password and every account are in [docs/demo-data.md](docs/demo-data.md).

## Run from source

1. Install a JDK (17 or newer; `pom.xml` targets 17).
2. Copy `.env.example` to `.env` only if `.env` does not exist, then set the database and JWT values.
3. Check which database `.env` points to. Starting the application migrates it
   ([docs/deployment.md](docs/deployment.md#before-any-start-against-an-existing-database)): back it up first.
4. Run `./mvnw spring-boot:run` (Windows: `.\mvnw.cmd spring-boot:run`) from the project root (add
   `-Dspring-boot.run.profiles=demo` to seed demo data and enable simulated gateways).
5. Open http://localhost:8081. `PORT` overrides 8081.

Optional settings:

| Variable                                                                 | Meaning                                                     | Default          |
| ------------------------------------------------------------------------ | ----------------------------------------------------------- | ---------------- |
| `APP_TIMEZONE`                                                           | Zone pages show times in, for example `Asia/Dhaka` or `UTC` | `Asia/Dhaka`     |
| `PAYMENT_MOCK_ENABLED`, `PAYMENT_BKASH_ENABLED`, `PAYMENT_NAGAD_ENABLED` | Simulated gateways; never where money is real               | off              |
| `PAYMENT_SANDBOX_SIGNING_SECRET`                                         | Signing key of the simulated bKash and Nagad pages          | random per start |
| `ORDER_UNPAID_EXPIRY`                                                    | When unpaid online orders are cancelled                     | 24 hours         |
| `COMMISSION_FLAT_RATE_PERCENT`, `COMMISSION_CATEGORY_RATES`              | Resale commission                                           | 5, none          |
| `SPRINGDOC_ENABLED`                                                      | API documentation                                           | on               |

## Tests

```bash
./mvnw -B test          # unit tests (*Test), no database
./mvnw -B clean verify  # unit and integration tests (*IT) plus coverage; Docker must be running
```

Integration tests start a throwaway PostgreSQL 16 with Testcontainers. Measured counts and coverage are in
[docs/testing.md](docs/testing.md).

## CI/CD

`.github/workflows/ci.yml` runs on pull requests and pushes to `main` and `develop`:

- `test`: `mvn verify` on JDK 17, uploads the JaCoCo report.
- `docker`: builds the image.
- `deploy`: only on a push to `main`, after both pass; calls the Render deploy hook if the
  `RENDER_DEPLOY_HOOK_URL` secret exists, otherwise skips.

Intended branch flow: feature branches into `develop`, then `develop` into `main`, by reviewed pull requests.
Branch protection is a GitHub setting and is not part of this repository.

## Monitoring

`/actuator/health` is public and is the health check of the Docker image and of `render.yaml`.

**The bundled Prometheus and Grafana receive no application data.** By the owner's decision `/actuator/prometheus` is
readable by ADMIN accounts only, and Prometheus has no credentials, so its scrapes fail and the Grafana dashboard
stays empty. `docker compose --env-file .env.docker.example --profile monitoring up --build` still starts Prometheus
(http://localhost:9090) and Grafana (http://localhost:3000), as configuration only. The endpoint is exposed in the
compose demo; elsewhere it exists only if `MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE` lists it.

## Live URL

Not recorded. `render.yaml` describes the Render deployment; add the URL here once it is live.

## Team contributions

> **BLANK: to be written by the team.** Fill this in from the merged pull requests before submission. Nothing below has
> been filled in.

| Member              | GitHub account | Contributions | Pull requests |
| ------------------- | -------------- | ------------- | ------------- |
| _(to be filled in)_ |                |               |               |
| _(to be filled in)_ |                |               |               |
| _(to be filled in)_ |                |               |               |

## Documentation

| File                                                                                                                 | Purpose                                  |
| -------------------------------------------------------------------------------------------------------------------- | ---------------------------------------- |
| [architecture.md](architecture.md)                                                                                   | Modules, rules, patterns, decisions      |
| [context.md](context.md)                                                                                             | Current status and known gaps            |
| [docs/routes.md](docs/routes.md)                                                                                     | Routes and roles                         |
| [docs/er-diagram.md](docs/er-diagram.md)                                                                             | ER diagram                               |
| [docs/database.md](docs/database.md)                                                                                 | Configuration, tables, migrations        |
| [docs/testing.md](docs/testing.md)                                                                                   | Test commands, counts, coverage          |
| [docs/demo-data.md](docs/demo-data.md)                                                                               | Demo accounts and seeded data            |
| [docs/authentication.md](docs/authentication.md), [docs/admin-access.md](docs/admin-access.md)                       | Login, roles, first admin                |
| [docs/seller-catalog.md](docs/seller-catalog.md), [docs/cart.md](docs/cart.md), [docs/checkout.md](docs/checkout.md) | Selling, cart, checkout and payment      |
| [docs/order-tracking.md](docs/order-tracking.md), [docs/seller-orders.md](docs/seller-orders.md)                     | Order states, delivery, returns, refunds |
| [docs/deployment.md](docs/deployment.md)                                                                             | Release steps and upgrade warnings       |
| [docs/development.md](docs/development.md), [docs/troubleshooting.md](docs/troubleshooting.md)                       | Working on the code                      |
| [docs/roadmap.md](docs/roadmap.md)                                                                                   | Remaining work                           |
| [Original plan](Pustok-Final-Implementation-Plan.md), [10-day plan](docs/10-day-plan.md)                             | Historical proposals                     |
