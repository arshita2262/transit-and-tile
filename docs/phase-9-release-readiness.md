# Phase 9: release preparation, not a release

Phase 9 adds candidate production and private rehearsal profiles, non-root build definitions, a same-origin TLS edge, scoped operations endpoints, redacted request signals, staff second-factor checks for release profiles and an accessible session retry. The established customer APIs are unchanged. The old unverified booking API still returns Gone (410); there is no plan to restore it. No hosting, deployment, live payment, real email, public monitoring, or automatic promotion is enabled.

## What normal checks do

GitHub CI verifies Java against disposable MySQL, including fresh and populated legacy→V9 migrations and payment/stock regressions, checks the production frontend bundle, and validates the optional release configuration. This CI does not invoke `deploy/ci-rehearsal.sh`, bring up containers, send mail, publish images or modify a release environment. The [project walkthrough](project-walkthrough.md) works as a local portfolio demonstration without Docker or deployment.

## Local rehearsal assets

The optional Compose definition uses a disposable fixture database and an HTTPS port reachable only on loopback. Never point the fixture, load or restore scripts at any real database. They use generated keys, certificate and passphrase under ignored `.phase9/`, and only generated hotel/customer data. On a dedicated test runner, the manual scripts in `deploy/` can build the images, seed fictional records, exercise browser flows, measure latency and verify encrypted logical recovery. They are not run automatically. Local H2 timings and synthetic smoke evidence are not substitutes for equivalent MySQL or production checks.

## Boundary and health

The edge owns external TLS. The Java API binds to loopback, with the edge in the same namespace; do not expose the Java port, install another local proxy, or accept ordinary forwarded identity/headers. The edge sets the client-certificate assertion from its own accepted TLS connection; a valid, individually pinned certificate is needed in addition to the staff password. Rehearsal pins are read per request so removing a staff pin cuts off the protected session. Use separately controlled keys and approve a managed device certificate or stronger identity strategy before any real release. Image digests and staffed certificate lifecycle remain release gates.

Only a local client with a separate high-entropy operations token can read `/internal/live`, `/internal/ready`, `/internal/metrics` or the generated API route reference. The edge denies this prefix. Treat these as private diagnostics; poll them for liveness versus database readiness, 5xx, pool waiters, overdue holds, notification backlog and unresolved sandbox exceptions. Track notifications and payment states separately from money and bookings. Emit no credentials, guest email, booking inputs or request URLs in request fault telemetry. Confirm external log sinks separately before any real launch.

The candidate supports **one** process: sessions, rate limiting and a guest nonce initialization lock are process-local. Expect a new sign-in or guest proof on instance loss. Never add replicas until a shared session/limiter and cross-instance guest/idempotency behavior have passed failure/revocation tests.

## Recovery and go/no-go

**No-go for public release.** Release owner approval, TLS/database least-privilege checks, image verification/scans, external monitoring, representative MySQL load and recovery, and a decided and verified payment policy are release gates. No public gateway credentials are present. The candidate production profile refuses test checkout and external mail; keep it unpublished until the release scope is approved.

Before any future promotion, capture reviewed image digests, supported Flyway state, encryption/key escrow, snapshot and point-in-time restore position. With unsafe writers paused, restore into an isolated database. Compare booking counts and agreed totals, per-date stock and holds, payment ledger/refunds and last processed outbound events before resuming. Rehearse using a compatible known image; V9's `PENDING` and `EXPIRED` states mean a pre-V9 binary is not an assumed rollback. If an older binary cannot read the current data, keep writes off and roll forward or restore into isolation rather than reverse-migrating in place. Verify payment discrepancies and stock before reopening. A logical fixture restore is not proof of the 15-minute RPO or two-hour RTO.
