# Database ER diagram

Generated from `pg_attribute` and `pg_constraint` of a throwaway PostgreSQL 16 after applying migrations V1 to V23.
Regenerate it after adding a migration. `flyway_schema_history` is omitted.

`UK` marks a column that belongs to a unique constraint, which may span several columns. Check constraints, plain
indexes, the partial unique index `uq_exchange_offer_one_proposed` on open exchange offers and the two token-version
triggers are not drawn; see [database.md](database.md) and the migrations.

```mermaid
erDiagram
    identity_users ||--o| seller_profile : "id"
    category ||--o{ book : "category_id"
    seller_profile ||--o{ book : "seller_id"
    book ||--o{ cart_item : "book_id"
    identity_users ||--o{ cart_item : "user_id"
    identity_users ||--o{ purchase_order : "buyer_id"
    book |o--o{ order_item : "book_id"
    marketplace_resell_listings |o--o{ order_item : "listing_id"
    purchase_order ||--o{ order_item : "order_id"
    identity_users ||--o{ order_item : "seller_id"
    identity_users |o--o{ seller_shipment : "delivery_failed_by"
    purchase_order ||--o{ seller_shipment : "order_id"
    identity_users |o--o{ seller_shipment : "returned_by"
    identity_users ||--o{ seller_shipment : "seller_id"
    category |o--o{ marketplace_resell_listings : "category_id"
    identity_users ||--o{ marketplace_resell_listings : "user_id"
    marketplace_resell_listings ||--o{ resell_cart_item : "listing_id"
    identity_users ||--o{ resell_cart_item : "user_id"
    marketplace_resell_listings ||--o{ exchange_conversation : "listing_id"
    identity_users ||--o{ exchange_conversation : "offerer_id"
    identity_users ||--o{ exchange_conversation : "owner_id"
    exchange_conversation ||--o{ exchange_chat_message : "conversation_id"
    identity_users ||--o{ exchange_chat_message : "sender_id"
    marketplace_resell_listings ||--o{ marketplace_exchange_offers : "listing_id"
    identity_users ||--o{ marketplace_exchange_offers : "offerer_id"
    purchase_order ||--o| payment_payments : "order_id"
    identity_users ||--o{ notification_notifications : "user_id"
    identity_roles ||--o{ identity_user_roles : "role_name"
    identity_users ||--o{ identity_user_roles : "user_id"
    seller_shipment ||--o| payment_refunds : "order_id, seller_id"
    purchase_order ||--o{ payment_refunds : "order_id"
    identity_users ||--o{ payment_refunds : "requested_by"
    identity_users ||--o{ payment_refunds : "seller_id"
    purchase_order ||--o{ payment_gateway_callbacks : "order_id"
    book {
        bigint id PK
        bigint seller_id FK
        varchar title
        varchar author
        numeric price
        integer stock
        bigint category_id FK
        bigint version
    }
    cart_item {
        bigint user_id PK, FK
        bigint book_id PK, FK
        integer quantity
    }
    category {
        bigint id PK
        varchar name UK
    }
    exchange_chat_message {
        bigint id PK
        bigint conversation_id FK
        bigint sender_id FK
        varchar content
        timestamp sent_at
    }
    exchange_conversation {
        bigint id PK
        bigint listing_id FK, UK
        bigint owner_id FK
        bigint offerer_id FK, UK
        timestamp created_at
    }
    identity_rate_limits {
        char key_hash PK
        integer attempts
        timestamptz window_started_at
    }
    identity_revoked_tokens {
        varchar token_id PK
        timestamptz expires_at
    }
    identity_roles {
        varchar name PK
    }
    identity_user_roles {
        bigint user_id PK, FK
        varchar role_name PK, FK
    }
    identity_users {
        bigint id PK
        varchar name
        varchar email UK
        varchar password_hash
        timestamptz created_at
        boolean enabled
        integer token_version
    }
    marketplace_exchange_offers {
        bigint id PK
        bigint listing_id FK
        bigint offerer_id FK
        varchar offered_title
        varchar offered_author
        varchar status
        timestamp created_at
        bigint version
    }
    marketplace_resell_listings {
        bigint id PK
        bigint user_id FK
        varchar listing_type
        varchar title
        varchar author
        varchar book_condition
        numeric price
        varchar desired_book
        varchar description
        varchar status
        timestamp created_at
        bigint category_id FK
    }
    notification_notifications {
        bigint id PK
        bigint user_id FK, UK
        varchar type UK
        varchar reference UK
        varchar title
        varchar message
        timestamptz created_at
        timestamptz read_at
    }
    order_item {
        bigint id PK
        uuid order_id FK
        bigint book_id FK
        bigint seller_id FK
        varchar title
        numeric unit_price
        integer quantity
        bigint listing_id FK
        numeric commission_rate
        numeric commission_amount
        timestamptz commission_reversed_at
    }
    payment_gateway_callbacks {
        bigint id PK
        uuid order_id FK, UK
        bigint attempt UK
        varchar gateway
        varchar outcome
        varchar transaction_id
        timestamptz received_at
    }
    payment_payments {
        bigint id PK
        uuid order_id FK, UK
        varchar gateway
        numeric amount
        varchar status
        varchar idempotency_key UK
        timestamptz created_at
        bigint version
        numeric collected_amount
        numeric refunded_amount
        varchar transaction_id
    }
    payment_refunds {
        bigint id PK
        uuid order_id FK, UK
        bigint seller_id FK, UK
        numeric amount
        varchar gateway
        varchar method
        varchar gateway_reference
        varchar reason
        bigint requested_by FK
        timestamptz created_at
    }
    purchase_order {
        uuid id PK
        bigint buyer_id FK, UK
        varchar recipient_name
        varchar phone
        varchar address
        numeric total
        varchar payment_method
        varchar status
        timestamptz created_at
        uuid request_id UK
        timestamptz payment_window_started_at
    }
    resell_cart_item {
        bigint user_id PK, FK
        bigint listing_id PK, FK
    }
    seller_profile {
        bigint id PK, FK
        varchar shop_name
        varchar phone
        varchar address
        varchar status
        bigint version
    }
    seller_shipment {
        uuid order_id PK, FK
        bigint seller_id PK, FK
        varchar status
        timestamptz delivery_failed_at
        bigint delivery_failed_by FK
        varchar delivery_failure_reason
        timestamptz returned_at
        bigint returned_by FK
    }
```
