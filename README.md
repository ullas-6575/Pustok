<div align="center">

# Pustok

**A university book marketplace for new books, merchant resales, community book exchanges, real-time chat, and order fulfilment.**

[![Live App](https://img.shields.io/badge/Live%20App-pustok.onrender.com-2563EB?style=for-the-badge&logo=render&logoColor=white)](https://pustok.onrender.com/signin)
[![Java](https://img.shields.io/badge/Java-17-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1?style=for-the-badge&logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Docker](https://img.shields.io/badge/Docker-Compose-2496ED?style=for-the-badge&logo=docker&logoColor=white)](https://www.docker.com/)

[Live Deployment](https://pustok.onrender.com/signin) · [Architecture](architecture.md) · [Routes & Access](docs/routes.md) · [ER Diagram](docs/er-diagram.md) · [Testing](docs/testing.md)

</div>

---

## Overview

**Pustok** is a full-stack university book marketplace built as a **modular monolith** with Spring Boot 4 (Java 17), Spring Security, JPA, Flyway, Thymeleaf, WebSockets (STOMP), and PostgreSQL.

## Students and readers can browse new books from approved merchants, buy used books resold by merchants, swap books with other readers through exchange offers and real-time photo-enabled chat, and track orders from checkout to delivery.

## Live Deployment

- **Application URL:** https://pustok.onrender.com/signin
- **Health Check:** https://pustok.onrender.com/actuator/health
- **Hosting:** Render (Docker Web Service, Singapore region) + Supabase PostgreSQL

---

## Roles & Permissions

Roles are stored in a many-to-many schema (`identity_roles`, `identity_user_roles`). Public registration creates a `BUYER`; approving a merchant application grants `MERCHANT` alongside `BUYER`; `ADMIN` accounts are provisioned only via one-time bootstrap ([docs/admin-access.md](docs/admin-access.md)).

| Role         | Capabilities                                                                                                                                                                                             |
| ------------ | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **BUYER**    | Browse catalog, manage cart, place and pay for orders, cancel unpaid orders, list & offer book exchanges, chat with exchange peers, apply to become a merchant                                           |
| **MERCHANT** | Everything a `BUYER` can do, plus manage own new-book inventory (with cover photo uploads), list used books for resale (with commission), and fulfil own shipments                                       |
| **ADMIN**    | Manage user accounts/roles/sign-out/status, approve or reject merchant applications, manage categories, oversee all orders, confirm/fail payments, process deliveries/returns/refunds, moderate listings |

---

## Key Features

- **Authentication & Security**
  - JWT authentication via HttpOnly cookies (web) and Bearer tokens (`/api/**`), BCrypt password hashing, token revocation, and **Sign out of all devices** via database-managed `token_version`.
  - PostgreSQL-backed rate limiting for sign-in, sign-up, and new listings.
  - CSRF protection, host-prefixed cookies, forwarded-header support behind proxies, and a strict Content-Security-Policy with no inline scripts or styles.
- **Catalog, Merchant Onboarding & Cover Photos**
  - Searchable, filterable, paginated catalog covering new books, merchant resales, and community exchanges.
  - Merchant application and admin review workflow; demoting a merchant resets their profile to `REJECTED` and closes active resale listings.
  - Merchant book CRUD with optimistic locking and optional JPEG/PNG cover photo uploads (validated, re-encoded to JPEG up to 2 MiB, served at `/catalog/books/{id}/image`).
- **Used-Book Resale & Book Exchange**
  - Merchant-only resale listings with flat and category-based commission snapshots (`CommissionStrategy`).
  - Community book exchange listings and offer state machine (`PROPOSED`, `ACCEPTED`, `REJECTED`, `WITHDRAWN`).
- **Real-Time Exchange Chat**
  - Participant-only WebSocket (STOMP at `/ws-chat`) messaging with paged history, 24-hour timestamps in the configured timezone, and image sharing (JPEG, PNG, WebP, GIF up to 3 MB).
- **Cart, Checkout, Payments & Fulfilment**
  - Unified cart for new books and resale listings with live navigation counter.
  - Idempotent checkout with server-side totals and concurrency-safe stock reservation.
  - Cash on delivery plus optional simulated gateways (test card, bKash, Nagad) with signed single-use callbacks.
  - Per-merchant shipment state machine (`PLACED` → `PROCESSING` → `SHIPPED` → `DELIVERED` / `DELIVERY_FAILED` → `RETURNED`, plus `CANCELLED`), unpaid online order expiry, and recorded refunds with automatic stock/commission reversal.
- **Notifications & Timezones**
  - Event-driven in-app notifications for orders, payments, delivery issues, returns, refunds, and accepted exchanges (email sender is a logging stub).
  - All timestamps stored in UTC and displayed in `APP_TIMEZONE` (default `Asia/Dhaka`).

---

## Tech Stack

| Layer    | Technology                                                                                          |
| -------- | --------------------------------------------------------------------------------------------------- |
| Backend  | Java 17, Spring Boot 4.1.2, Spring Security, Spring Data JPA, Spring JDBC, Spring WebSocket (STOMP) |
| Frontend | Thymeleaf, Vanilla CSS & JS (CSP-compliant, zero inline scripts/styles)                             |
| Database | PostgreSQL 16 (Supabase in production), Flyway migrations (`V1`–`V27`, 23 tables)                   |
| API Docs | SpringDoc OpenAPI / Swagger UI (`/swagger-ui.html`, `/v3/api-docs`)                                 |
| Testing  | JUnit 5, Mockito, Spring MockMvc, ArchUnit, Testcontainers (PostgreSQL 16), JaCoCo                  |
| DevOps   | Docker (multi-stage JRE 17, non-root), Docker Compose, GitHub Actions CI/CD, Render                 |

---

## Architecture Diagram

Pustok is structured as a **modular monolith** with enforced package boundaries (`ArchitectureTest`) over PostgreSQL:

```mermaid
flowchart LR
    client["Browser / REST Client"] --> web["Spring Security (JWT + CSRF + CSP)"]
    web --> root["root (Home, Error Advice)"]
    web --> identity
    web --> market
    web --> cart
    web --> order
    web --> payment
    web --> chat
    web --> notification

    root --> market
    root --> identity
    cart --> identity
    cart --> market
    order --> identity
    order --> cart
    order --> market
    order --> payment
    payment --> identity
    chat --> identity
    chat --> market
    chat --> time
    market --> identity
    notification --> identity
    notification -. domain events .-> order
    notification -. domain events .-> payment
    notification -. domain events .-> market
    demo["demo (profile demo only)"] -.-> order

    identity --> db[("PostgreSQL 16 (Flyway V1-V27)")]
    market --> db
    cart --> db
    order --> db
    payment --> db
    chat --> db
    notification --> db
```

### Design Patterns

| Pattern             | Main Files (`src/main/java/com/example/EPustok/`)                                          |
| ------------------- | ------------------------------------------------------------------------------------------ |
| **Strategy**        | `payment/PaymentGateway.java`, `market/CommissionStrategy.java`                            |
| **Factory**         | `payment/PaymentGatewayFactory.java`                                                       |
| **State**           | `order/OrderState.java`, `market/ExchangeState.java`                                       |
| **Observer**        | `notification/NotificationEventListener.java` and `*Event` records                         |
| **Template Method** | `notification/AbstractNotificationSender.java`                                             |
| **Builder**         | `notification/NotificationMessage.java`, `notification/NotificationView.java`              |
| **Repository**      | `market/Books.java`, `identity/UserRepository.java`, `notification/NotificationStore.java` |
| **Adapter (Port)**  | `market/ExchangeChats.java` → `chat/ChatExchangeAdapter.java`                              |

Full module rules and architectural decisions: [architecture.md](architecture.md).

---

## ER Diagram

23 application tables managed by 27 Flyway migrations (`V1`–`V27`). Full column-level diagram: [docs/er-diagram.md](docs/er-diagram.md).

```mermaid
erDiagram
    identity_users ||--o{ identity_user_roles : "has"
    identity_roles ||--o{ identity_user_roles : "assigned"
    identity_users ||--o| seller_profile : "applies"
    seller_profile ||--o{ book : "sells"
    category ||--o{ book : "categorizes"
    book ||--o| book_image : "cover"
    identity_users ||--o{ cart_item : "holds"
    book ||--o{ cart_item : "in"
    identity_users ||--o{ marketplace_resell_listings : "lists"
    category |o--o{ marketplace_resell_listings : "categorizes"
    identity_users ||--o{ resell_cart_item : "holds"
    marketplace_resell_listings ||--o{ resell_cart_item : "in"
    marketplace_resell_listings ||--o{ marketplace_exchange_offers : "receives"
    identity_users ||--o{ marketplace_exchange_offers : "offers"
    marketplace_resell_listings ||--o{ exchange_conversation : "discussed_in"
    exchange_conversation ||--o{ exchange_chat_message : "contains"
    exchange_chat_message ||--o| exchange_chat_image : "attachment"
    identity_users ||--o{ purchase_order : "places"
    purchase_order ||--o{ order_item : "lines"
    book |o--o{ order_item : "new_book"
    marketplace_resell_listings |o--o{ order_item : "used_book"
    purchase_order ||--o{ seller_shipment : "shipments"
    purchase_order ||--o| payment_payments : "payment"
    seller_shipment ||--o| payment_refunds : "refund"
    purchase_order ||--o{ payment_gateway_callbacks : "callbacks"
    identity_users ||--o{ notification_notifications : "notified"
```

---

## API Endpoints

Every HTML and JSON route with its access rule is verified by `RouteAccessIT` against [docs/routes.md](docs/routes.md).

### JSON REST API (`/api/**`)

| Method  | Endpoint                                 | Access    | Description                                     |
| ------- | ---------------------------------------- | --------- | ----------------------------------------------- |
| `GET`   | `/api/auth/csrf`                         | Public    | Fetch CSRF header name and token                |
| `POST`  | `/api/auth/register`, `/api/auth/signup` | Public    | Register a new `BUYER` account (`201`)          |
| `POST`  | `/api/auth/login`, `/api/auth/signin`    | Public    | Authenticate and receive a Bearer JWT           |
| `GET`   | `/api/auth/me`                           | Signed in | Current user email and authorities              |
| `POST`  | `/api/auth/logout`                       | Signed in | Revoke current JWT                              |
| `POST`  | `/api/auth/logout-all`                   | Signed in | Sign out of all devices (`token_version++`)     |
| `GET`   | `/api/notifications`                     | Signed in | Paginated own notifications and unread count    |
| `POST`  | `/api/notifications/{id}/read`           | Signed in | Mark one notification as read (`204`)           |
| `POST`  | `/api/notifications/read-all`            | Signed in | Mark all own notifications as read              |
| `GET`   | `/api/admin/users`                       | `ADMIN`   | List accounts (`?page=&size=`)                  |
| `PUT`   | `/api/admin/users/{id}/roles`            | `ADMIN`   | Update account roles (e.g. withdraw `MERCHANT`) |
| `POST`  | `/api/admin/users/{id}/signout`          | `ADMIN`   | Force sign-out on all devices                   |
| `PATCH` | `/api/admin/users/{id}/enabled`          | `ADMIN`   | Enable or disable an account                    |

### Key Web & Media Endpoints

| Area              | Endpoints                                                                                                                                            | Access                                   |
| ----------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------- |
| Catalog & Covers  | `GET /`, `GET /catalog`, `GET /catalog/books/{id}`, `GET /catalog/books/{id}/image`                                                                  | Signed in                                |
| Resale & Exchange | `GET/POST /resell`, `POST /resell/{id}/edit\|close\|delete`, `POST /resell/{id}/offers`, `POST /exchange-offers/{id}/accept\|reject\|withdraw\|chat` | Signed in (`RESELL` requires `MERCHANT`) |
| Real-Time Chat    | `GET /chat`, `GET /chat/{id}`, `GET /chat/{id}/messages`, `POST/GET /chat/{id}/images`, `WS /ws-chat`                                                | Signed in (participants only)            |
| Cart & Checkout   | `GET/POST /buyer/cart/**`, `GET/POST /buyer/checkout`, `GET/POST /buyer/orders/**`                                                                   | `BUYER`, `MERCHANT`                      |
| Merchant Area     | `GET/POST /buyer/seller-application` (`BUYER` only), `GET/POST /seller/books/**`, `GET/POST /seller/orders/**`                                       | `MERCHANT`                               |
| Admin Area        | `GET/POST /admin/**` (users, applications, categories, orders, payments, refunds)                                                                    | `ADMIN`                                  |
| Ops & Docs        | `GET /actuator/health` (Public), `GET /swagger-ui.html`, `GET /v3/api-docs` (Signed in)                                                              | Public / Signed in                       |

---

## Running Locally

### Option 1: Docker Compose (Recommended — Local Demo)

Starts the Spring Boot app and a local PostgreSQL 16 container with seeded demo data and simulated payment gateways:

```bash
docker compose --env-file .env.docker.example up --build -d
# Open http://localhost:8081
```

Stop commands:

```bash
docker compose --env-file .env.docker.example stop     # stop and keep demo DB
docker compose --env-file .env.docker.example down -v  # stop and delete demo DB
```

Demo accounts (password `PustokDemo-2026`; full list in [docs/demo-data.md](docs/demo-data.md)):

- **Admin:** `admin@demo.pustok.local`
- **Merchant:** `seller1@demo.pustok.local`
- **Buyer:** `buyer1@demo.pustok.local`

_(Always pass `--env-file .env.docker.example` so Compose does not load a local `.env` pointing to a remote database.)_

### Option 2: Run From Source (JDK 17+ & PostgreSQL)

1. Install **JDK 17** or newer.
2. Copy `.env.example` to `.env` and fill in your PostgreSQL JDBC URL, credentials, and `JWT_SECRET` (`openssl rand -base64 32`).
3. Start the application from the project root:
   ```bash
   ./mvnw spring-boot:run
   ```
   _(Windows: `.\mvnw.cmd spring-boot:run`. Add `-Dspring-boot.run.profiles=demo` to seed local demo data.)_
4. Open http://localhost:8081 (override port with `PORT`).

---

## Environment Variables

| Variable                                                    | Description                                      | Default                                       |
| ----------------------------------------------------------- | ------------------------------------------------ | --------------------------------------------- |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`                      | PostgreSQL JDBC URL and credentials              | _(required)_                                  |
| `JWT_SECRET`                                                | Base64-encoded secret (at least 32 random bytes) | _(required)_                                  |
| `JWT_COOKIE_SECURE`                                         | Mark auth cookie `Secure` (`true` over HTTPS)    | `true`                                        |
| `APP_WEBSOCKET_ALLOWED_ORIGINS`                             | Allowed origin(s) for STOMP chat WebSockets      | `http://localhost:8081,http://localhost:8080` |
| `SERVER_FORWARD_HEADERS_STRATEGY`                           | Set `native` behind Render/reverse proxies       | `none`                                        |
| `APP_TIMEZONE`                                              | Display timezone for pages and chat              | `Asia/Dhaka`                                  |
| `ADMIN_BOOTSTRAP_ENABLED`, `ADMIN_EMAIL`, `ADMIN_PASSWORD`  | One-time initial admin creation                  | `false`                                       |
| `COMMISSION_FLAT_RATE_PERCENT`, `COMMISSION_CATEGORY_RATES` | Resale commission rates                          | `5`, none                                     |
| `SPRINGDOC_ENABLED`                                         | Toggle OpenAPI / Swagger UI                      | `true`                                        |

---

## Testing

```bash
./mvnw -B test          # Unit tests (*Test), no Docker/DB required
./mvnw -B clean verify  # Unit + PostgreSQL integration tests (*IT) + JaCoCo coverage (requires Docker)
```

- **Unit tests:** 397 `@Test` methods (445 executed cases, including ArchUnit & template CSP policy checks).
- **Integration tests:** 163 `@Test` methods running against real PostgreSQL 16 via Testcontainers.
- Details and coverage notes: [docs/testing.md](docs/testing.md).

---

## CI/CD Pipeline & Deployment

The pipeline in [.github/workflows/ci.yml](.github/workflows/ci.yml) automates building, testing, container verification, and production deployment on every PR and push to `main` and `develop`:

```mermaid
flowchart LR
    trigger["PR or Push (main / develop)"] --> test["Job 1: test\nJDK 17 + mvn verify\n(Unit + Testcontainers IT + JaCoCo)"]
    trigger --> docker["Job 2: docker\ndocker build (multi-stage JRE 17)"]
    test --> deploy["Job 3: deploy (main only)\nPOST RENDER_DEPLOY_HOOK_URL"]
    docker --> deploy
    deploy --> render["Render Web Service\n(pustok.onrender.com)\n+ Supabase PostgreSQL"]
```

1. **`test` job**: Checks out the repository, sets up Temurin JDK 17 with Maven caching, runs `mvn -B -ntp verify` (executing all unit tests, PostgreSQL 16 Testcontainers integration tests, and ArchUnit rules), and uploads the JaCoCo coverage report as an artifact.
2. **`docker` job**: Builds the production multi-stage Docker image (`Dockerfile`) to verify packaging before deployment.
3. **`deploy` job**: Runs **only on pushes to `main`** after both `test` and `docker` succeed. Sends an authenticated POST request to Render via the `RENDER_DEPLOY_HOOK_URL` GitHub secret, triggering a zero-touch rebuild and rollout on Render (`autoDeployTrigger: "off"` in [render.yaml](render.yaml) ensures broken commits never deploy).
4. **Health Check**: Render monitors `GET /actuator/health` (public, verifies database connectivity).

---

## Monitoring (Prometheus & Grafana)

Pustok exposes Micrometer metrics at `GET /actuator/prometheus` (restricted to `ADMIN` accounts). A pre-provisioned **Prometheus** and **Grafana** stack (with the `Pustok` dashboard in [monitoring/grafana/dashboards/pustok.json](monitoring/grafana/dashboards/pustok.json)) is included under Docker Compose's `monitoring` profile.

1. Start the app along with Prometheus and Grafana:
   ```bash
   docker compose --env-file .env.docker.example --profile monitoring up --build -d
   ```
2. Generate an Admin Bearer token for Prometheus (writes to gitignored `monitoring/prometheus/token`, which Prometheus re-reads automatically every 15s):
   ```bash
   ./monitoring/refresh-token.sh
   ```
3. Open the dashboards:
   - **Prometheus:** http://localhost:9090 (**Status → Targets** shows `pustok` as `UP`)
   - **Grafana:** http://localhost:3000 (login `admin` / `local-demo-only`, pre-loaded **Pustok** dashboard)

To stop the monitoring stack:

```bash
docker compose --env-file .env.docker.example --profile monitoring down
```

---

## Team

| Member              | GitHub                                       |
| ------------------- | -------------------------------------------- |
| Ullas Biswas Shontu | [@ullas-6575](https://github.com/ullas-6575) |
| Md Feroz Shah       | [@fer0zshah](https://github.com/fer0zshah)   |
| Mahi Woaliu Hasan   | [@22woaliu](https://github.com/22woaliu)     |

---

## Documentation

| Document                                                                                                                                   | Purpose                                                       |
| ------------------------------------------------------------------------------------------------------------------------------------------ | ------------------------------------------------------------- |
| [architecture.md](architecture.md)                                                                                                         | Modules, boundaries, design patterns, architectural decisions |
| [docs/routes.md](docs/routes.md)                                                                                                           | Complete route and role access matrix                         |
| [docs/er-diagram.md](docs/er-diagram.md)                                                                                                   | Database ER diagram                                           |
| [docs/database.md](docs/database.md)                                                                                                       | Schema, tables, and Flyway migration history                  |
| [docs/testing.md](docs/testing.md)                                                                                                         | Test strategy, commands, and coverage                         |
| [docs/authentication.md](docs/authentication.md) · [docs/admin-access.md](docs/admin-access.md)                                            | Auth, JWT/CSRF, roles, and admin bootstrap                    |
| [docs/seller-catalog.md](docs/seller-catalog.md) · [docs/cart.md](docs/cart.md) · [docs/checkout.md](docs/checkout.md)                     | Catalog, cart, checkout, and payments                         |
| [docs/order-tracking.md](docs/order-tracking.md) · [docs/seller-orders.md](docs/seller-orders.md)                                          | Orders, shipments, returns, and refunds                       |
| [docs/deployment.md](docs/deployment.md) · [docs/development.md](docs/development.md) · [docs/troubleshooting.md](docs/troubleshooting.md) | Deployment, local dev, and troubleshooting                    |
