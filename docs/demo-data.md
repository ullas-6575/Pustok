# Demo data

The `demo` Spring profile fills a **local** database with accounts, books, orders and chats so every page has something
to show. All names, shops, addresses and phone numbers are invented. The code is in
`src/main/java/com/example/EPustok/demo/`.

## Start and stop

```bash
docker compose --env-file .env.docker.example up --build -d   # start; open http://localhost:8081
docker compose --env-file .env.docker.example logs -f app     # watch the log
docker compose --env-file .env.docker.example stop            # stop, keep the data
docker compose --env-file .env.docker.example down            # remove the containers, keep the data
docker compose --env-file .env.docker.example down -v         # remove everything; the next start seeds afresh
```

The data is written a few seconds after startup. The log then says `Demo data created`.

## Safety

- The seeder exists only under the `demo` profile. Compose selects it; `render.yaml`, the Dockerfile and
  `application.properties` do not (`DeploymentConfigTest`).
- It refuses to run unless every host in the database URL is `localhost`, `127.0.0.1` or the compose service `db`.
  Otherwise startup fails and nothing is seeded (`DemoDatabaseGuardTest`). Flyway migrations still run before that
  check, as on any start.
- The check reads the host name only. It cannot see that a local port is a tunnel to a remote database, and any local
  database, including one holding your own data, receives the demo accounts.
- Seeding is one transaction: a failure leaves no demo rows and stops the application.
- It runs once. When `admin@demo.pustok.local` exists, later starts write nothing, so your own changes stay.
- Notifications are written after the seed commits. If the process is killed in those few seconds, some are missing;
  reset with `down -v`.

## Password

Every demo account uses the same demo-only password:

```text
PustokDemo-2026
```

To use another one, set `PUSTOK_DOCKER_DEMO_PASSWORD` (compose) or `DEMO_PASSWORD` (from source), 8 to 72 characters,
**before the first start**. It is applied only while seeding. Never use these accounts on a shared or deployed host.

## Accounts

All addresses end in `@demo.pustok.local`.

| Sign in as | Name | What to look at |
| --- | --- | --- |
| admin | Demo Admin | Accounts, applications, categories, all orders, payment confirmation, delivery, refunds and returns |
| seller1 | Farhana Rahman | Nilkhet Book House: Bangla literature and fiction; a delivered purchase; a book in the cart; a returned parcel and one still on its way back |
| seller2 | Tanvir Ahmed | Boi Bazar: history, self-help, business; a used-book listing |
| seller3 | Nusrat Jahan | Campus Textbooks: textbooks and science; an exchange listing with an open offer and a chat |
| seller4 | Imran Hossain | Little Readers Corner: children's books; a returned and refunded sale |
| applicant1 | Rakib Hasan | Pending seller application |
| applicant2 | Sadia Islam | Pending seller application |
| rejected | Mahmud Karim | Rejected application, may apply again |
| buyer1 | Ayesha Siddiqua | Cart, orders (delivered, processing, shipped), an accepted exchange, chats, a refunded used-book sale |
| buyer2 | Rafiul Alam | Orders (processing, placed), two offers received on The Hobbit |
| buyer3 | Mitu Akter | Pending bKash payment (continue on the simulated page), a cancelled order, a failed delivery, a used-book sale, a withdrawn offer |
| buyer4 | Shakib Noor | Failed Nagad payment, a shipped order, a partly refunded bKash order, a used-book sale to ship |
| buyer5 | Priya Das | Declined test card, a delivered order, an order cancelled with a refund, an accepted offer |
| buyer6 | Arif Chowdhury | Orders cancelled, delivered and returned, closed and accepted exchanges, cart |
| disabled | Jamil Uddin | Disabled: cannot sign in, and the used book is hidden |

## What is seeded

| Table | Rows | Notes |
| --- | --- | --- |
| identity_users | 15 | 1 admin, 4 sellers, 10 buyers (1 disabled) |
| seller_profile | 7 | 4 approved, 2 pending, 1 rejected |
| category | 8 | |
| book | 42 | Four catalog pages; some out of stock |
| marketplace_resell_listings | 27 | 19 used books for sale (two catalog pages) and 8 for exchange |
| marketplace_exchange_offers | 10 | Proposed, accepted, rejected and withdrawn |
| exchange_conversation, exchange_chat_message | 5, 13 | |
| cart_item, resell_cart_item | 5, 2 | |
| purchase_order | 19 | 4 placed, 3 processing, 2 shipped, 5 delivered, 3 cancelled, 1 returned, 1 delivery failed |
| order_item | 28 | Multi-seller orders and used books with commission |
| seller_shipment | 28 | |
| payment_payments | 19 | Cash on delivery, test card, bKash and Nagad; pending, completed, failed and refunded |
| payment_refunds | 3 | One order cancelled with a refund (two shipments), one returned parcel refunded |
| payment_gateway_callbacks | 1 | A payment completed on the simulated bKash page |
| notification_notifications | 87 | Read and unread |

Carts, checkout, payments, shipments, offers, messages and account changes go through the application services. Order
dates are spread over the past ten days. `DemoDataIT` seeds a real PostgreSQL and checks stock, totals, statuses,
payments and that a second run changes nothing.

Pages show times in `APP_TIMEZONE` (compose: `PUSTOK_DOCKER_APP_TIMEZONE`, default Asia/Dhaka).

## Demo settings in compose

| Setting | Compose variable | Compose value | Elsewhere |
| --- | --- | --- | --- |
| Test card, bKash and Nagad gateways (no real money) | `PUSTOK_DOCKER_PAYMENT_MOCK_ENABLED`, `..._BKASH_ENABLED`, `..._NAGAD_ENABLED` | on | off |
| Expiry of unpaid online orders | `PUSTOK_DOCKER_ORDER_UNPAID_EXPIRY` | 30 days | 24 hours |

In the test card field, type `DECLINE` to simulate a declined payment. bKash and Nagad are **local simulations**:
checkout opens a page labelled "SIMULATED payment" on which you choose success, failure or cancel. No provider is
contacted and no money moves. An admin can also confirm or fail a pending payment.

## From source

Only against a local PostgreSQL. Set `SPRING_PROFILES_ACTIVE=demo`, the three `PAYMENT_*_ENABLED` variables to `true`
(seeding fails without them), `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` and `JWT_SECRET`. A start from the project root
also reads `.env`, so check where it points; the compose setup avoids this.
