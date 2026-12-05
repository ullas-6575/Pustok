## What and why

<!-- One or two sentences. Link the plan day or issue if there is one. -->

## Changes

-

## How it was tested

<!-- Commands you ran and their real results (test counts, manual steps). -->

- [ ] `mvn -B verify` passes (Docker running, for the integration tests)
- [ ] `docker build .` passes, if the build, dependencies or configuration changed

## Checklist

- [ ] New behaviour has a test
- [ ] No credentials, tokens or `.env` files are included
- [ ] Database changes are a new Flyway migration; existing migrations are unchanged
- [ ] New environment variables are added to `.env.example`, `docker-compose.yml` and `render.yaml` as needed
- [ ] Docs are updated for what this PR actually finishes
