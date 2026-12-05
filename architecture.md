# Architecture

## Current system

One Spring Boot 4.1.2 application (Java 17) organised into modules under `com.example.EPustok`. It renders Thymeleaf
pages and serves a small JSON API. PostgreSQL stores everything; Flyway owns the schema and Hibernate only validates it.

```mermaid
flowchart LR
    root["root (home, error advice)"] --> market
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
    notification -. events .-> order
    notification -. events .-> payment
    notification -. events .-> market
    demo["demo (profile \"demo\" only)"] -.-> order
```

| Module | Responsibility |
| --- | --- |
| identity | Users, roles, JWT, security rules and headers, rate limits, admin account management |
| market | Seller profiles, categories, books, catalog, resell listings, exchange offers, commission |
| cart | Carts |
| order | Checkout, order and shipment lifecycle, cancellation, returns, what a refund means for the goods, unpaid-order expiry |
| payment | Payment gateways, factory, idempotent charging, signed simulated callbacks, refund records |
| chat | Exchange chat over WebSocket |
| notification | In-app notifications created from business events, sender channels |
| time | `DisplayTime`, the one formatter for times shown to people; used by templates and chat. Depends on no module |
| demo | Seeds a local database under the `demo` profile; calls the other modules, and none calls it |

The earlier idea of `api`/`internal` subpackages per module was not applied; modules are single packages.

## Module rules

`ArchitectureTest` (ArchUnit) enforces these on every build:

- No package cycles between modules.
- identity depends on no other module.
- No module depends on notification. Publishers do not know their listeners. The one exception is demo, which waits for
  the seeded notifications and marks older ones read.
- No module depends on demo.
- payment does not depend on market, cart, order or chat. market does not depend on cart, order, payment or chat.
- Modules do not depend on classes in the root package.
- Controllers do not use `JdbcTemplate` or `EntityManager`. Services do not depend on controllers.

`market` and `chat` used to depend on each other. The cycle is broken by the port `market/ExchangeChats`, implemented
by `chat/ChatExchangeAdapter`.

### Documented exceptions

These are real deviations from "a module uses only its own data access". They are named here so they stay visible.

| Exception | Used by | Why it is accepted |
| --- | --- | --- |
| `identity.UserRepository` and `identity.User` | cart, order, payment, market, chat, notification | Mapping the login email to a user id. A narrow `UserDirectory` interface would be the cleanup |
| `market.Books`, `market.Categories` | cart, root home page | Read-only catalog lookups |
| `market.ResellListings`, `market.ResellListing` | chat (service and controller) | Listing details for a conversation |
| Repositories of identity, market and chat | demo | Categories, books, listings and conversations have no creating service the seeder could call (a conversation's service runs outside the seed transaction) |
| Controllers using repositories directly | `CatalogController`, `MarketController`, `ResellController`, `ChatController`, `HomeController` | Simple reads and category forms |
| `CatalogController` builds JPA Criteria specifications | market | Search filters |
| SQL that reads or writes another module's tables | order, cart, payment, notification | ArchUnit sees Java types only, so it cannot check this. Checkout locks cart, book, listing and order rows in one transaction; payment updates `purchase_order`; order updates `payment_payments`; notification reads order and offer rows |

The ArchUnit test `crossModuleRepositoryUseIsLimitedToTheDocumentedExceptions` fails on any new cross-module
repository dependency.

## Design patterns

Paths are relative to `src/main/java/com/example/EPustok/` unless they start with `src/`.

| Pattern | Where |
| --- | --- |
| Strategy | `payment/PaymentGateway.java` with `CodGateway`, `MockGateway`, and the `SimulatedGateway` subclasses `BkashGateway`, `NagadGateway`; `market/CommissionStrategy.java` with `FlatCommission`, `CategoryCommission`, chosen by `market/CommissionPolicy.java` |
| Factory | `payment/PaymentGatewayFactory.java` |
| State | `order/OrderState.java`; `market/ExchangeState.java` |
| Observer | `order/OrderPlacedEvent.java`, `order/ShipmentProblemEvent.java`, `order/RefundIssuedEvent.java`, `payment/PaymentCompletedEvent.java`, `market/ExchangeAcceptedEvent.java`, observed by `notification/NotificationEventListener.java` |
| Template Method | `notification/AbstractNotificationSender.java` with `LogNotificationSender`, `EmailNotificationSender` |
| Builder (Lombok `@Builder`) | `notification/NotificationMessage.java` (built in `NotificationComposer`), `notification/NotificationView.java` (built in `NotificationStore`), test-data builder `src/test/java/com/example/EPustok/support/TestListing.java` |
| Repository | Spring Data interfaces such as `market/Books.java`, `identity/UserRepository.java`; JDBC stores `payment/JdbcPaymentStore.java`, `notification/NotificationStore.java` |
| Adapter (port) | `market/ExchangeChats.java` implemented by `chat/ChatExchangeAdapter.java` |

## Boundaries

The Content-Security-Policy (`identity/SecurityConfig`) allows scripts and styles only from this origin (and Google
Fonts stylesheets), with no inline code. Behaviour is attached from `static/js` through `data-` attributes;
`TemplatePolicyTest` fails on inline scripts, styles or event handlers in templates.

CSRF protects cookie-authenticated writes. Roles and ownership are enforced in services. Client-provided totals, roles
and seller approval are never trusted. Checkout computes totals, stores immutable order item prices and the resale
commission, and reserves stock with conditional updates and row locks. Payments are idempotent per key and per order.

## Notifications

1. A service publishes an event inside its transaction.
2. `NotificationEventListener` receives it only `AFTER_COMMIT`, so a rollback notifies nobody.
3. `NotificationDispatcher` queues the work on one background thread. A failure there cannot fail or delay the request,
   and the request does not need a second database connection while it still holds the first.
4. `NotificationDelivery` writes the rows in a new transaction. `(user_id, type, reference)` is unique, so a repeated
   event stores nothing.
5. Only newly stored messages go to the senders. The email sender is a stub that logs; no mail leaves the application.

| Event | Published when | Notified |
| --- | --- | --- |
| `OrderPlacedEvent` | A new order commits (not on a replayed checkout) | Buyer and each seller |
| `PaymentCompletedEvent` | Simulated-gateway success, admin confirmation, or cash collected at delivery | Buyer and each seller |
| `ShipmentProblemEvent` | A shipment becomes DELIVERY_FAILED or RETURNED | Buyer and that seller |
| `RefundIssuedEvent` | A shipment's refund is recorded | Buyer and that seller |
| `ExchangeAcceptedEvent` | A listing owner accepts an offer | The offerer |

Limit: there is no outbox. A notification queued when the process stops uncleanly, or dropped because the queue of
1000 is full, is lost and not retried. The business data is unaffected.

## Commission

Resale order lines store `commission_rate` and `commission_amount` at checkout (V19). The rate is the higher of
`FlatCommission` (default 5%) and, when the listing's category has a configured rate, `CategoryCommission`. The seller
chooses the category, so it can raise the commission but never lower it; a seller can still leave the category out and
pay the flat rate. Amounts have two
decimals, rounded HALF_UP. The commission is part of the sale price, so the buyer pays the listed price. It is recorded
for reporting: no payout or settlement is implemented. A cancelled, returned or refunded shipment marks its lines
`commission_reversed_at`; the snapshot stays. Sellers see it under Sales, admins on the order page.

| Setting | Environment variable | Default |
| --- | --- | --- |
| `market.commission.flat-rate-percent` | `COMMISSION_FLAT_RATE_PERCENT` | 5 |
| `market.commission.category-rates` | `COMMISSION_CATEGORY_RATES` (`Name=percent,Name=percent`) | empty |

A category rate at or below the flat rate has no effect. Category rates are matched by category name, so renaming a
category changes which rate applies to later sales.

## Decisions

**Authentication: stateless JWT, not HTTP sessions.** The website keeps the JWT in an HttpOnly cookie; JSON APIs send it as a Bearer token. Spring Security creates no session for authentication (`SessionCreationPolicy.STATELESS`), so there is no session ID to fix. Session fixation is therefore handled by token rotation: every successful signin invalidates any pre-login HTTP session and revokes the token the request presented before issuing a new one. A small session may still exist for CSRF and flash messages. See [docs/authentication.md](docs/authentication.md).

**Authorization: many-to-many roles (V21).** `identity_users` and `identity_roles` are joined by `identity_user_roles`;
`identity/User` maps it with `@ManyToMany`, and Spring Security receives one authority per row. This replaced the earlier
single `role` column: a seller is also a buyer, and it matches the planned design.
- A new account holds BUYER. Approving a seller application adds SELLER. Only SELLER can be withdrawn on the admin page.
- ADMIN is never granted through the application's pages or API; the one-time bootstrap creates an account that holds
  ADMIN alone, so that account cannot buy.
- Seller status stays a separate concept: `SellerProfile` is PENDING, APPROVED or REJECTED. Selling new books needs the
  SELLER role and an approved profile.
- A database trigger raises the account's token version on any change to its role rows, so earlier logins end.
- Cost accepted: V21 drops the old column, so application versions before it cannot run against a migrated database.

Authorization for ownership (a seller editing only their own books, a buyer reading only their own orders) is enforced
in services, not by role alone.

**Rate limits in PostgreSQL, not in memory.** Sign-in, sign-up and new-listing counters are rows with a 15 minute fixed
window (`identity/AuthRateLimiter`), so they survive restarts and are shared between instances. If they cannot be
written the attempt is refused (503).

**Metrics are ADMIN only.** An owner decision: no credential-free scraper access exists, so the bundled Prometheus and
Grafana receive no application data.

**Times are stored in UTC and formatted in one place.** `time/DisplayTime` applies `app.timezone` (`APP_TIMEZONE`,
default Asia/Dhaka) and prints the UTC offset, not a zone abbreviation, because "BDT" already means the currency.
