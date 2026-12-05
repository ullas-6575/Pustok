# Roles and first administrator

Public signup creates an account that holds BUYER, even if the JSON includes a role field. Roles are stored in
`identity_user_roles` and read on every request. Changing a role (including by approving a seller application),
disabling an account or a force sign-out ends that account's logins: the old token is refused and the user signs in
again.

| Route | Required role |
| --- | --- |
| /admin, /admin/**, /api/admin/** | ADMIN |
| /actuator/prometheus | ADMIN |
| /seller/orders, /seller/orders/** | BUYER or SELLER (own sales only; a buyer sells used books) |
| other /seller and /seller/** paths | SELLER |
| /buyer/seller-application | BUYER who is not a SELLER |
| other /buyer and /buyer/** paths | BUYER or SELLER |
| / | Any signed-in account |

An account may hold several roles. An approved seller holds BUYER and SELLER. ADMIN does not include BUYER or SELLER, so
the bootstrapped administrator cannot buy. `AdminService` also requires ADMIN by method security. Per-route access is
listed in [routes.md](routes.md).

## Create the first admin

Edit your ignored `.env` using an email that has never signed up:

```properties
ADMIN_BOOTSTRAP_ENABLED=true
ADMIN_EMAIL=your-new-admin@example.com
ADMIN_PASSWORD=YOUR_STRONG_PASSWORD
```

Use at least 12 password characters and no more than 72 UTF-8 bytes. Start or restart the application with the project
root as working directory. Bootstrap creates one ADMIN account and hashes the password. It refuses to promote an
existing non-admin account and never resets an existing admin password.

After a successful start, set `ADMIN_BOOTSTRAP_ENABLED=false` and remove `ADMIN_PASSWORD`. Sign in at /signin and open
/admin. Bootstrap is off by default; no default admin credentials are generated.

## Manage access

The accounts page lists 50 accounts per page. For a non-admin account an administrator can, after a confirmation
question:

- remove the SELLER role (the seller profile becomes REJECTED, so the account may apply again);
- force a sign-out on all devices;
- disable the account. Enabling it again asks no question and does not revive old logins.

SELLER is granted only by approving an application at /admin/applications. Admin accounts cannot be changed through
these pages or the API. The page also has the administrator's own "Sign out of all my devices" button.

| API | Body |
| --- | --- |
| GET /api/admin/users?page=0&size=50 | none |
| PUT /api/admin/users/{id}/roles | `{"roles":["BUYER"]}` (the complete set; BUYER is required) |
| POST /api/admin/users/{id}/signout | none |
| PATCH /api/admin/users/{id}/enabled | `{"enabled":false}` |

Send an admin Bearer token, or the admin cookie plus CSRF. Missing credentials give 401, another role 403. Admin targets
are refused (409), and so are requests to assign ADMIN, or SELLER to an account without it (400).

## Tests

`JwtServiceTest` covers claims, expiry, tampering and revocation. `JwtAccessTest` runs the real security chain with
mocked persistence. `AdminBootstrapTest` covers opt-in creation and the refusal to promote existing accounts.
`IdentitySecurityIT`, `RoleMappingIT`, `RoleMigrationIT` and `RouteAccessIT` check roles and access on a throwaway
PostgreSQL.
