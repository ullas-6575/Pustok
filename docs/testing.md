# Testing and verification

## Commands

```bash
./mvnw -B test           # surefire: *Test classes, no database
./mvnw -B clean verify   # adds failsafe: *IT classes, plus the JaCoCo report in target/site/jacoco/
```

Integration tests need a running Docker daemon: `support/PostgresIT` starts a throwaway PostgreSQL 16 and Flyway
applies every migration to it. The `test` profile leaves `.env` out (`ApplicationContextIT`), and no test connects to a
hosted database. `support/WebIT` drives the application through MockMvc with the real security chain. `DemoDataIT` uses
a PostgreSQL container of its own.

## Measured results

`./mvnw -o -B clean verify` on 2026-11-29 (exit 0):

| Suite | Tests | Failures | Errors | Skipped |
| --- | --- | --- | --- | --- |
| Unit (surefire) | 430 | 0 | 0 | 0 |
| Integration (failsafe) | 142 | 0 | 0 | 0 |

The plan's targets are 31 unit and 13 integration tests.

JaCoCo, unit and integration runs combined:

| Package | Line coverage | Branch coverage |
| --- | --- | --- |
| (root) | 94.6% | 83.3% |
| cart | 86.5% | 78.3% |
| chat | 96.4% | 79.3% |
| demo | 99.0% | 82.3% |
| identity | 95.8% | 79.5% |
| market | 96.9% | 91.6% |
| notification | 96.5% | 88.2% |
| order | 96.3% | 90.4% |
| payment | 92.1% | 80.0% |
| time | 100.0% | 91.7% |
| **Total** | **95.8%** (2994/3126) | **85.8%** (1195/1392) |

The HTML report is not committed; CI uploads it as the `jacoco-report` artifact.

## The plan's integration checks

| Check | Test |
| --- | --- |
| Register 201, login returns a token, no token 401, wrong role 403 | `RubricFlowIT.registerLoginTokenAndRoleChecks`, `RouteAccessIT` |
| Category CRUD, admin approves a seller, seller book CRUD, buyer forbidden | `RubricFlowIT.categoryCrudSellerApprovalAndSellerBookCrud` |
| Cart to checkout | `CheckoutServiceIT`, `CheckoutFlowIT` |
| Seller ships an order | `SalesIT`, `OrderLifecycleIT` |
| Payment flow | `OrderLifecycleIT` |
| Unpaid orders expire from the latest attempt, never before the upgrade | `OrderLifecycleIT`, `MigrationBackfillIT` |
| An admin cannot settle a newer payment attempt than the one shown | `PaymentServiceTest`, `OrderLifecycleIT` |
| Sign-in works on the first try with a stale cookie | `IdentitySecurityIT` |
| A buyer cannot read another buyer's order | `RubricFlowIT.aBuyerCannotReadAnotherBuyersOrder` |
| Notifications list, ownership, rollback, idempotency, failure isolation | `NotificationIT` |
| Commission snapshot and database constraint | `CommissionIT` |
| Concurrency | `CheckoutConcurrencyIT`, `CrossPurchaseConcurrencyIT`, `BookVersionIT` |
| Module boundaries | `ArchitectureTest` (unit suite) |
| Demo data: local databases only, one transaction, repeatable start, consistent rows | `DemoDatabaseGuardTest`, `DemoDataIT` |
| Health checks use `/actuator/health`; hosted config selects no demo profile | `DeploymentConfigTest` |
| routes.md matches the application | `RouteAccessIT` |
| No inline script, style or event handler in templates; the policy header has no `unsafe-inline` | `TemplatePolicyTest`, `JwtAccessTest` |
| Times shown in the configured zone, stored values unchanged | `DisplayTimeTest`, `DisplayedTimeIT` |
| Direct `/error` is 404; favicon and scripts are public | `ErrorPageIT`, `IdentitySecurityIT` |
| New-listing limit | `AuthRateLimiterTest`, `ListingLimitIT` |

## Manual browser check

On 2026-11-29 the application ran from the packaged jar against a throwaway PostgreSQL with demo data, and a headless
Chrome (148) was driven over the DevTools protocol with a throwaway script (not kept in the repository). It visited 51
pages as anonymous, buyer, seller and admin accounts and found no Content-Security-Policy violation or script error on
them; confirmation questions (cancel and accept, form and button), the double-submit guard, the resell form toggle, the
live chat with the zone label, the simulated payment page and Swagger UI (listing, a read call, Authorize) worked. The one
violation is Swagger UI's inline logo style, which is blocked. This was one pass in one browser engine, not a test suite.

## Not covered

No automated browser tests, no load testing, no other browser engines, and no test of a deployed environment.

## Release walkthrough

1. Start the app, register a disposable account, sign in and out.
2. Approve a seller, list a book, order and pay as a buyer, check stock, shipment and notifications.
3. List a used book with a category, buy it, check the commission under Sales and on the admin order page.
4. Make and accept an exchange offer; check the offerer's notification.
5. Confirm another account cannot open that order or notification.
