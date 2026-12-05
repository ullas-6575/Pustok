# JWT authentication

The website authenticates requests with signed HS256 JWTs. Spring Security does not store login authentication in HTTP
sessions. A small session may still exist for flash messages.

## Browser

POST /signin verifies credentials and sets the token cookie, HttpOnly and SameSite=Lax with a one-hour lifetime. Every
protected request verifies signature, issuer, expiration, revocation and the account's token version, then loads the
account and its roles from the database. A refused cookie token is cleared, and a form rendered by that request carries
the anonymous CSRF token, so it submits on the first try. Anonymous pages redirect to /signin.

| Cookie | `JWT_COOKIE_SECURE=true` | `false` (local HTTP) |
| --- | --- | --- |
| Login token | `__Host-PUSTOK_TOKEN` | `PUSTOK_TOKEN` |
| Anonymous CSRF token | `__Host-PUSTOK_CSRF` | `PUSTOK_CSRF` |
| Session (flash messages) | `__Host-PUSTOK_SESSION` | the container's default |

Forms of a signed-in browser carry a CSRF value derived from the token cookie with a server key; anonymous forms use the
CSRF cookie.

## Ending logins

| Action | Effect |
| --- | --- |
| Sign out (`POST /signout`, `/api/auth/logout`) | The presented token is added to `identity_revoked_tokens` and the cookie cleared |
| Sign out of all devices (`POST /signout-all`, `/api/auth/logout-all`; button on My account and on the admin accounts page) | The account's token version rises: every earlier token and chat connection stops being accepted |
| Admin force sign-out (`/admin/users/{id}/signout`) | The same for another, non-admin account |
| Role change, including seller approval, or disabling the account | A database trigger raises the token version |
| Expiry | After one hour. There is no refresh token |

Revocation rows are deleted daily once the token would have expired anyway.

## JSON API

GET /api/auth/csrf returns headerName and token. Retain its cookie and send that CSRF header on registration and login
requests.

- POST /api/auth/register (alias /signup): JSON name, email, password; creates BUYER.
- POST /api/auth/login (alias /signin): JSON email, password; returns accessToken, tokenType=Bearer, expiresIn=3600.
- GET /api/auth/me: email and authorities.
- POST /api/auth/logout: revokes the presented token.
- POST /api/auth/logout-all: ends every login of the account.

For protected API requests send `Authorization: Bearer <accessToken>`. Explicit Bearer requests do not require CSRF;
cookie-authenticated requests do. API authentication failures return 401.

## Rate limits

Fixed windows of 15 minutes, counted in `identity_rate_limits` under keyed hashes (no address or email is stored).

| Counted | Limit per window |
| --- | --- |
| Failed sign-ins for one email from one address | 5 |
| Failed sign-ins for one email from all addresses | 50 |
| Failed sign-ins from one address | 20 |
| Sign-ups from one address (including ones that reveal a used email) | 20 |
| New books and used-book listings by one account, together | 30 |

A refused sign-in or sign-up gets 429; a refused listing is explained on the page. If the counters cannot be written,
the attempt is refused. The client address is the connection's, unless `SERVER_FORWARD_HEADERS_STRATEGY` is set behind a
trusted proxy; without it, everyone behind a proxy shares one address.

## Configuration

`JWT_SECRET` is a Base64-encoded random key of at least 32 bytes. Keep it stable across restarts; changing it ends every
login and starts the rate-limit counters afresh. Never commit the real value.

Keep `JWT_COOKIE_SECURE=true` (the default) for HTTPS; set `false` only for local HTTP. Tokens contain subject, issuer,
issued and expiry times, a random id and the token version, never passwords.

## Session fixation and renewal

Authentication state is the JWT, not an HTTP session, so there is no authenticated session ID for an attacker to fix.
Two measures still apply:

- Signin (`AuthController.signin`, `AuthApiController.login`) calls `JwtService.rotate`, which revokes the tokens the
  request presented and issues a new one with a fresh id. The page signin also invalidates any pre-login HTTP session.
- Logout runs through `JwtService.logout` for both `/signout` and `/api/auth/logout`: it revokes the presented token,
  clears the cookie and clears the security context.

Covered by `AuthFlowTest.successfulLoginRotatesTokenAndInvalidatesPreLoginSession` and
`AuthFlowTest.browserLogoutRevokesTokenAndClearsCookie`.

## Routes

`SecurityConfig` permits these `/api/auth` paths without authentication: `signup`, `register`, `signin`, `login` and
`csrf`. Each has a handler in `AuthApiController`. `AuthFlowTest.permittedApiAuthPathsAllHaveHandlers` checks that none
routes to nothing.

## Response headers

Responses carry a Content-Security-Policy without `unsafe-inline` (scripts from this origin only; styles from this
origin and Google Fonts), `Referrer-Policy: same-origin` and Spring Security's default headers.
