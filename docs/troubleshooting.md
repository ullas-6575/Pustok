# Troubleshooting

| Symptom | Action |
| --- | --- |
| Connection refused | Read the startup console, wait for "Started EPustokApplication", confirm port 8081 or the `PORT` override. |
| Port occupied | Stop the matching instance or choose another `PORT`. |
| Database authentication failed | Check the database password and pooler username privately; API keys are different. |
| `.env` not loaded | Start from the project root; inspect environment overrides without exposing secrets. |
| Users missing in Supabase Auth | The application does not use Supabase Auth; look at the `identity_users` table. |
| Non-empty schema without history | Startup fails on purpose (`baseline-on-migrate=false`). Inspect the schema before any intentional baselining. |
| Migration checksum mismatch | Restore the applied migration and put changes in a new migration. |
| Startup applies many migrations | Expected on an older database: back it up first, see [deployment.md](deployment.md). V21 cannot be undone. |
| Startup fails: `app.timezone (APP_TIMEZONE) is not a known time zone` | Use an id such as `Asia/Dhaka` or `UTC`, or unset it. |
| Anonymous request redirects to /signin | Expected: protected pages redirect, `/api/**` answers 401. |
| Signed out unexpectedly | Tokens last one hour. A role change, disabling, "sign out of all devices" or a changed `JWT_SECRET` also ends them. |
| Cannot stay signed in on `http://localhost` | Set `JWT_COOKIE_SECURE=false` for local HTTP. |
| 403 "form security token is missing or expired" | Load the page again and resubmit. |
| 429 on sign-in or sign-up | Too many attempts: wait 15 minutes. 503 means the counters in the database could not be written. |
| "too many listings in a short time" | 30 new books and used-book listings per account per 15 minutes; wait. |
| Chat shows "Connecting..." or "Reconnecting..." | `APP_WEBSOCKET_ALLOWED_ORIGINS` must contain the page's origin; a proxy must pass WebSockets. |
| A button does nothing, or a question is not asked | Scripts load from `/js/app.js`. The security policy silently blocks inline scripts, styles and handlers: put code in `src/main/resources/static/js`. |
| Times are 6 hours off | Pages use `APP_TIMEZONE` (default Asia/Dhaka, shown as `UTC+06:00`); stored values are UTC. |
| bKash, Nagad or test card missing at checkout | They are off unless `PAYMENT_*_ENABLED` is true. |
| Demo profile refuses to start | The database host must be local, and the three `PAYMENT_*_ENABLED` variables must be true. |
| Prometheus target is down, Grafana empty | Expected: the endpoint is ADMIN only and Prometheus has no credentials. |
| Swagger UI logo is black on dark | The security policy blocks one inline style of Swagger UI. Cosmetic only. |

## Windows wrapper

This workspace once reported "Cannot index into a null array" / "Cannot start maven from wrapper". The root cause was
never found; a cached Maven executable worked directly.

Use IntelliJ's Maven integration or an installed Maven with `mvn spring-boot:run`. Do not copy another user's absolute
cache path. Successful compilation does not prove startup: migrations run during startup.
