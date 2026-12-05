# Routes and access

Every application route and who may call it. `RouteAccessIT` keeps the first table honest: it fails when a controller
route is missing here, when a row has no controller route, or when the running security chain answers differently from
the Access column.

Access values:

- **Public**: no login.
- **Signed in**: any account (BUYER, SELLER or ADMIN).
- **BUYER**, **SELLER**, **ADMIN**, **BUYER, SELLER**: only these kinds of account. Others get 403. An approved seller
  holds the BUYER and SELLER roles and counts as SELLER here, so a route listed as **BUYER** refuses it.

Anonymous callers of a protected route are redirected to `/signin` (HTML) or get 401 (`/api/**`).
A role grants the route, not the data: services also check ownership, and another user's record is a 404 or 403.

State-changing requests need a CSRF token. The one exception is `/api/**` called with an `Authorization: Bearer` header.

## Controller routes

| Method | Path | Access | Behaviour |
| --- | --- | --- | --- |
| GET | /signup | Public | Registration form |
| POST | /signup | Public | Creates a BUYER, redirects to signin |
| GET | /signin | Public | Signin form |
| POST | /signin | Public | Issues the JWT cookie, redirects to /catalog |
| POST | /signout | Signed in | Revokes the token, redirects to /signin?logout |
| POST | /signout-all | Signed in | Signs the caller out on every device, redirects to /signin?signedOutEverywhere |
| GET | /api/auth/csrf | Public | CSRF header name and token (JSON) |
| POST | /api/auth/register | Public | Creates a BUYER, 201 (JSON) |
| POST | /api/auth/signup | Public | Alias of register |
| POST | /api/auth/login | Public | Returns a Bearer token (JSON) |
| POST | /api/auth/signin | Public | Alias of login |
| GET | /api/auth/me | Signed in | Caller's email and authorities (JSON) |
| POST | /api/auth/logout | Signed in | Revokes the token |
| POST | /api/auth/logout-all | Signed in | Signs the caller out on every device |
| GET | / | Signed in | Home with the newest books |
| GET | /catalog | Signed in | Search and filter books and community listings |
| GET | /catalog/books/{id} | Signed in | Book details |
| GET | /resell | Signed in | Own used-book listings and exchange offers |
| POST | /resell | Signed in | Create a resell or exchange listing |
| POST | /resell/{id}/edit | Signed in | Owner edits a listing |
| POST | /resell/{id}/close | Signed in | Owner or ADMIN closes a listing |
| POST | /resell/{id}/delete | Signed in | Owner or ADMIN deletes an unordered listing |
| POST | /resell/{listingId}/offers | Signed in | Offer a book on another user's exchange listing |
| POST | /exchange-offers/{offerId}/accept | Signed in | Listing owner accepts an offer |
| POST | /exchange-offers/{offerId}/reject | Signed in | Listing owner declines an offer |
| POST | /exchange-offers/{offerId}/withdraw | Signed in | Offerer withdraws an offer |
| POST | /exchange-offers/{offerId}/chat | Signed in | Either party opens the offer's chat |
| GET | /chat | Signed in | Own conversations |
| GET | /chat/{conversationId} | Signed in | One conversation, participants only |
| GET | /chat/{conversationId}/messages | Signed in | Message history (JSON), participants only |
| POST | /chat/exchange/{listingId} | Signed in | Start a chat about an exchange listing |
| POST | /chat/{conversationId}/images | Signed in | Send a photo (JPEG, PNG, WebP or GIF, 3 MB) with an optional caption; participants only, CSRF required |
| GET | /chat/{conversationId}/images/{imageId} | Signed in | One photo; participants only, anyone else gets 404 |
| GET | /notifications | Signed in | Own notifications, 20 per page (`?page=`) |
| POST | /notifications/{id}/read | Signed in | Mark one of your own as read; otherwise 404 |
| POST | /notifications/read-all | Signed in | Mark all your own as read |
| GET | /api/notifications | Signed in | Own notifications and unread count (JSON, `?page=`) |
| POST | /api/notifications/{id}/read | Signed in | 204; another user's id is 404 |
| POST | /api/notifications/read-all | Signed in | Number marked (JSON) |
| GET | /buyer | BUYER, SELLER | Account page |
| GET | /buyer/seller-application | BUYER | Seller application and its status |
| POST | /buyer/seller-application | BUYER | Apply to become a seller |
| GET | /buyer/cart | BUYER, SELLER | Cart |
| POST | /buyer/cart/add | BUYER, SELLER | Add a new book |
| POST | /buyer/cart/resell/add | BUYER, SELLER | Add a used book |
| POST | /buyer/cart/{bookId}/update | BUYER, SELLER | Change a quantity |
| POST | /buyer/cart/{bookId}/remove | BUYER, SELLER | Remove a new book |
| POST | /buyer/cart/resell/{listingId}/remove | BUYER, SELLER | Remove a used book |
| GET | /buyer/checkout | BUYER, SELLER | Checkout form |
| POST | /buyer/checkout | BUYER, SELLER | Place and pay an order (idempotent per request id) |
| GET | /buyer/orders | BUYER, SELLER | Own orders |
| GET | /buyer/orders/{id} | BUYER, SELLER | Own order detail |
| POST | /buyer/orders/{id}/pay | BUYER, SELLER | Pay or retry payment of an own order |
| POST | /buyer/orders/{id}/cancel | BUYER, SELLER | Cancel an own unpaid order |
| GET | /buyer/orders/{id}/sandbox-payment | BUYER, SELLER | SIMULATED gateway page of an own pending bKash or Nagad payment |
| POST | /buyer/orders/{id}/payment/callback | BUYER, SELLER | Signed, single-use result of the simulated gateway page |
| GET | /seller | SELLER | Redirects to /seller/books |
| GET | /seller/books | SELLER | Own books (approved sellers) |
| POST | /seller/books | SELLER | Create or edit an own book |
| POST | /seller/books/{id}/delete | SELLER | Delete an own book |
| GET | /seller/orders | BUYER, SELLER | Own sales, with resale commission |
| POST | /seller/orders/{id}/status | BUYER, SELLER | Move own shipment to processing or shipped; report a failed delivery (RETURNED is admin only) |
| GET | /admin | ADMIN | Accounts |
| POST | /admin/users/{id}/roles | ADMIN | Set an account's roles (withdraw SELLER) |
| POST | /admin/users/{id}/signout | ADMIN | Sign a non-admin account out on every device |
| POST | /admin/users/{id}/enabled | ADMIN | Disable or enable an account |
| GET | /admin/applications | ADMIN | Seller applications |
| POST | /admin/applications/{id} | ADMIN | Approve or reject an application |
| GET | /admin/categories | ADMIN | Categories |
| POST | /admin/categories | ADMIN | Create or rename a category |
| POST | /admin/categories/{id}/delete | ADMIN | Delete an empty category |
| GET | /admin/orders | ADMIN | All orders |
| GET | /admin/orders/{id} | ADMIN | Order detail with resale commission |
| POST | /admin/orders/{id}/status | ADMIN | Advance every shipment of an order |
| POST | /admin/orders/{id}/cancel | ADMIN | Cancel an unpaid order |
| POST | /admin/orders/{id}/shipments/{seller}/status | ADMIN | Advance one shipment, including delivery, failed delivery and return |
| POST | /admin/orders/{id}/refund | ADMIN | Cancel a paid, unshipped order and record its refund |
| POST | /admin/orders/{id}/shipments/{seller}/refund | ADMIN | Refund one shipment |
| POST | /admin/orders/{id}/payment/confirm | ADMIN | Confirm a pending online payment |
| POST | /admin/orders/{id}/payment/fail | ADMIN | Mark a pending online payment failed |
| GET | /api/admin/users | ADMIN | Accounts (JSON, `?page=&size=`) |
| PUT | /api/admin/users/{id}/roles | ADMIN | Set an account's roles (JSON) |
| POST | /api/admin/users/{id}/signout | ADMIN | Sign a non-admin account out on every device (JSON) |
| PATCH | /api/admin/users/{id}/enabled | ADMIN | Disable or enable (JSON) |

## Other endpoints

| Path | Access | Notes |
| --- | --- | --- |
| /css/**, /js/**, /images/** | Public | Static files |
| /error | Public | Error page without internal details. Opened directly, with no failure to show, it answers 404 |
| /actuator/health | Public | Health status only; the Docker and Render health check |
| /actuator/prometheus | ADMIN | Exists only when `MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE` lists it. There is no scraper access: the compose Prometheus receives no data |
| /v3/api-docs, /swagger-ui.html, /swagger-ui/** | Signed in | OpenAPI description of `/api/**`; `SPRINGDOC_ENABLED=false` turns it off |
| /ws-chat | Signed in | Chat WebSocket (STOMP). Destinations: send `/app/chat/{conversationId}`, subscribe `/topic/chat/{conversationId}` and `/user/queue/errors`; participants only |

See [authentication.md](authentication.md) for tokens and CSRF.
