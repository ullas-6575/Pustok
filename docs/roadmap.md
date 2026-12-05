# Roadmap to completion

Updated 2026-11-29. A box is ticked only when a test or a file in the repository shows it.

## Milestone 1: Authentication foundation

- [x] Signup, signin, logout, session renewal, duplicate and password validation (AuthFlowTest, RegistrationServiceTest).
- [x] Many-to-many roles, admin provisioning and authorization (RoleMappingIT, RouteAccessIT, IdentitySecurityIT).
- [x] Sign out on all devices; rate limits in PostgreSQL (IdentitySecurityIT, AuthRateLimiterIT).

## Milestone 2: Seller and catalog

- [x] Seller application and approval, category CRUD, book CRUD with ownership (MarketSecurityTest, RubricFlowIT).
- [x] Catalog search, paging and details; home page renders books from the database (HomeControllerTest, SellerVisibilityIT).
- [x] New-listing limit (ListingLimitIT).

## Milestone 3: Checkout

- [x] Cart, server totals, price snapshots, concurrency-safe stock (CheckoutConcurrencyIT, CrossPurchaseConcurrencyIT).
- [x] Order history, shipments and cancellation (OrderLifecycleIT, SalesIT).
- [x] Failed delivery, returns and refund records (ReturnIT, RefundIT).

## Milestone 4: Payments and marketplace

- [x] Gateway strategies, factory, idempotent payment and retry (PaymentServiceTest, OrderLifecycleIT).
- [x] Simulated bKash and Nagad pages with signed callbacks (SimulatedPaymentIT, SimulatedGatewayTest).
- [x] Resale listings, commission snapshot (ResellPageIT, CommissionIT).
- [x] Exchange offer states and chat (ExchangeStateTest, MarketExchangeOfferTest, ResellPageIT).
- [x] Notifications after commit, without duplicates (NotificationIT).

## Milestone 5: Delivery

- [x] Unit, integration and architecture tests (docs/testing.md).
- [x] Dockerfile and compose with local PostgreSQL.
- [x] CI workflow for pull requests.
- [x] Content-Security-Policy without inline code; times in a configured zone (TemplatePolicyTest, DisplayedTimeIT).
- [ ] Branch protection and reviewed merges (GitHub settings; check by hand).
- [x] Route table, OpenAPI for the JSON API, ER diagram, design pattern links.
- [ ] Deployment with HTTPS, secrets and health checks; record the live URL.
- [ ] Prometheus scraping of the application: not planned, since metrics are ADMIN only by the owner's decision.
- [ ] Team contributions and demo rehearsal.

Original ownership: A identity/common/notifications/CI; B catalog/seller/marketplace; C orders/payments/Docker.
Feature branches merge into develop, then main, through review. Commits and pushes are manual unless authorized.
