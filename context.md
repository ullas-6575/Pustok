# Project context

Snapshot: 2026-11-28. Inspect the code before relying on this.

## Goal

A marketplace for new books, resale and exchange, with buyer checkout, approved sellers and admin oversight. Confirm
requirements against the actual academic rubric; the original plan is a proposal.

## Implemented

Authentication with many-to-many roles; sign-out on all devices; sign-in, sign-up and new-listing limits stored in
PostgreSQL; seller approval; categories and books; catalog search and paging; cart; checkout; payments with simulated
bKash and Nagad pages; order and shipment states with failed delivery and return; cancellation, refund records and
unpaid-order expiry; resell listings with commission; exchange offers and chat; notifications; a Content-Security-Policy
without inline code; times shown in a configurable zone; migrations V1 to V23; unit, integration and architecture tests;
Dockerfile, compose, CI workflow and Render blueprint; demo data under the `demo` profile
([docs/demo-data.md](docs/demo-data.md)).

Work after commit `2d6f1e8` was uncommitted in the working tree at this snapshot, so CI had not run on it.

## Known gaps

- No live deployment URL is recorded, and branch protection cannot be verified from the repository.
- Prometheus and Grafana get no data: `/actuator/prometheus` is ADMIN only by the owner's decision and no scraper
  credential exists.
- No payment provider is integrated. A refund is a record: money collected in cash has to be returned by hand, and the
  simulated gateways move none. If a simulated gateway is enabled, a buyer can mark their own order as paid.
- Commission is recorded and shown; there is no payout or settlement.
- Older used-book listings without a category pay the flat commission until their owner edits them.
- Notifications have no outbox: one queued during an unclean stop is lost. Email is a logging stub.
- Chat message limits, the notification queue and the chat message broker live in one instance's memory: run one
  instance.
- The listing limit slows creation (30 per account in 15 minutes); it does not cap how many an account can accumulate.
  Exchange offers are not limited this way.
- The HTML page for a refused request (403) mentions seller applications whatever was refused.
- Swagger UI's top-bar logo is drawn without its colours: the security policy blocks the one inline style it adds.
- JSON responses give timestamps in UTC; pages and chat messages use `APP_TIMEZONE`.
- Modules share `identity.UserRepository` and a few market repositories (documented in architecture.md).
- No automated browser tests and no load tests.
- Team contributions in README are blank, for the team to write.
