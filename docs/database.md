# Database guide

PostgreSQL, accessed with JDBC. The hosted development database is Supabase (session pooler, port 5432); Docker
compose and the tests use their own throwaway PostgreSQL 16. Supabase API keys and Supabase Authentication are not used.

| Variable | Meaning |
| --- | --- |
| DB_URL | JDBC connection URL (add sslmode=require for Supabase) |
| DB_USERNAME | Database user |
| DB_PASSWORD | Database password |
| PORT | Application HTTP port, default 8081 |

## Tables

Relationships and columns: [er-diagram.md](er-diagram.md).

| Area | Tables |
| --- | --- |
| identity | identity_users, identity_roles, identity_user_roles, identity_revoked_tokens, identity_rate_limits |
| market | seller_profile, category, book, marketplace_resell_listings, marketplace_exchange_offers |
| cart | cart_item, resell_cart_item |
| order | purchase_order, order_item, seller_shipment |
| payment | payment_payments, payment_refunds, payment_gateway_callbacks |
| chat | exchange_conversation, exchange_chat_message |
| notification | notification_notifications |

## Migrations

Files are in `src/main/resources/db/migration`, currently V1 to V23.

Add a new file for every change. Never edit an applied migration or delete history to hide a checksum error.
`ddl-auto=validate` checks the entity mappings. Automatic baselining is off
(`spring.flyway.baseline-on-migrate=false`), so a non-empty schema without Flyway history fails at startup.

Demo rows are not a migration. They are written only under the `demo` profile into a local database; see
[demo-data.md](demo-data.md).

## Times

Instants are stored in UTC. Most columns are `TIMESTAMPTZ`. `exchange_chat_message.sent_at`,
`exchange_conversation.created_at`, `marketplace_resell_listings.created_at` and `marketplace_exchange_offers.created_at`
are `TIMESTAMP` without a zone; the application writes and reads them as UTC (checked for several JVM zones). Their
database default (`CURRENT_TIMESTAMP`) would use the connection's zone, so give an explicit UTC value in manual SQL.
Pages convert to `APP_TIMEZONE`.

## Upgrading a V14 database

V15 to V23 all run automatically on the next start against any configured database, including a start from source with
`.env`. **Back it up first** if it holds data you care about: some of them change or delete rows, and V21 cannot be
undone. This repository does not record which version any hosted database is at.

| Migration | Effect on existing data |
| --- | --- |
| V15 | `purchase_order.payment_method` accepts COD, MOCK, BKASH and NAGAD and is set from the order's payment. Orders without a payment that are past PLACED, or older than V12, get a cash on delivery payment (key `backfill-<order id>`): COMPLETED if delivered, FAILED if cancelled, otherwise PENDING. Pending cash payments of delivered orders become COMPLETED; pending payments of cancelled orders become FAILED |
| V16 | Adds `book.version`. Used-book sale listings without a positive price are removed from carts and closed, and a constraint forbids new ones. Pre-V10 used-book order lines are linked to their listing where only one can match |
| V17 | Adds `identity_users.token_version` with a trigger that raises it on a role change or disable, and a chat history index. Tokens issued before the upgrade carry no version, so everyone signs in again |
| V18 | Adds the notification table. Earlier events produce no notifications |
| V19 | Adds the resale listing category and the commission columns on order items; older rows keep NULL |
| V20 | Adds `purchase_order.payment_window_started_at`. Existing orders get the time of the migration, so unpaid online orders are expired no sooner than `ORDER_UNPAID_EXPIRY` after the upgrade |
| V21 | **One way.** Adds `identity_roles` and `identity_user_roles`, copies every account's role (a seller also gets BUYER) and drops `identity_users.role`. Earlier application versions cannot run against the result; going back means restoring the backup. Role changes raise the token version from now on |
| V22 | Adds the sign-in, sign-up and listing counter table, empty |
| V23 | Adds failed delivery and return states and columns, refund and gateway-callback tables, collected and refunded amounts on payments, new notification types, and `order_item.commission_reversed_at`, which is set on commission lines of shipments that were already cancelled |
