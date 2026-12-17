# Phase 1: Accounts and verified guest access

## What changed

- Same-origin server sessions with BCrypt passwords, CSRF checks, a customer role, session rotation, and protected account data. Registration creates customers only. There is no public administrator signup, account claiming or password recovery workflow.
- A booking made while signed in is linked to the immutable user ID, not the entered contact email. Signed-in customers see trips automatically and can update their name and phone. Existing guest bookings keep their reference, amount, status and guest ownership.
- An anonymous checkout still opens Manage booking immediately. The server grants the creating browser access for 30 minutes. An unchanged retry within that original window cannot create another booking or extend the grant.
- A new browser must verify a single-use email code, valid for 10 minutes. Guest cancellation requires a separate fresh code. No guest authorization depends on a reference/email match alone. The old `/api/bookings` HTTP endpoints respond with 410.
- The checkout key is scoped by customer or anonymous browser session, checked against the canonical request and protected by a unique database key. Reservation writes still lock the room category and recheck availability before saving. New references use a 20-character random hexadecimal suffix; legacy four-digit references remain valid.
- An unavailable availability response now shows “Couldn’t check availability” rather than “Available”. Those results cannot pass the availability filter or enable the room reservation button.
- Rates, room counts, the 24-hour cancellation policy and the postcard remain. No new inventory category, payment or administrative feature is introduced.

## Run the preview on your own computer

1. Use a **new empty** MySQL schema called `transit_and_tile_phase1_preview`, not your earlier working schema.
2. Set `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME` and `DB_PASSWORD` in the backend shell. Set `SPRING_PROFILES_ACTIVE=local`. The server binds to loopback and populates fictional properties in this profile only.
3. Start a local SMTP test mailbox on port 1025. If it uses a different port, set `SMTP_PORT`. Use `example.test` fixture addresses, never a real mailbox in the smoke tests.
4. Start the backend with `mvn spring-boot:run` from `backend`. Start Vite from `frontend` after `npm ci`. The Vite proxy keeps API requests same-origin.
5. Guest checkout → Manage booking → optional refresh → postcard. Open a second private browser context and recover that booking via the mailbox code. Verify again for cancellation. Separately sign in to two fictional customer accounts and confirm each sees only its own bookings. A guest stay does not appear on signup even if the email matches.

Profile `local` is loopback-only. Never deploy it. Without a local or CI profile, supply `GUEST_VERIFICATION_KEY` as a Base64-encoded 32-byte secret and use verified database TLS. Keep a stable secret across restarts of the same test or deployment. Set `TRANSIT_MAIL_ENABLED=true` only with an approved configured SMTP destination, and use `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASSWORD`, `SMTP_AUTH`, `SMTP_TLS` and `SMTP_FROM` as required. Recovery returns the same unavailable response for all challenges when mail is disabled. A local ephemeral key only lasts that process; already issued codes may need to be requested again after restart.

The single-instance session and request limiter are not a clustered deployment design. A shared session store, durable rate limiter, profile/session lifecycle policy and real transactional delivery verification are future production requirements. The sandbox runner uses fictional contacts; no live email test is necessary for this phase.

## Migrate a copy of an existing database

There is no automatic baseline. Fresh databases run V1 then V2. A populated pre-Flyway database must first be reviewed and explicitly baselined by the database operator.

- Back up the source and restore it into an isolated copy. Check actual engines, character sets, indexes and column types with SHOW CREATE TABLE and compare with V1. Unsupported schema drift stops the migration.
- Record entry counts, references, statuses, financial sums, orphan counts and a representative inventory result before making changes. The original tables, keys and history must remain.
- Use a MySQL-enabled Flyway installation compatible with the project to run the explicit `baseline` command at version 1 **against the verified copy only**. Supply the URL and a scoped migration identity via environment variables, not command history. Then run `validate` and `migrate`; confirm that only V2 is applied. Automatic baseline flags must stay off.
- Rerun the counts and selected availability results. Confirm the original bookings retain their reference, price, state and room type and have `user_id IS NULL`. Try a restart to prove no repeat migration. Exercise guest recovery with a synthetic booking representing a legacy reference.
- Do not use a cleaning command, drop data, run a baseline on an uninspected schema, or point regression tests at your normal working database. A move beyond a rehearsal needs explicit approval.

The CI workflow is configured to exercise fresh and populated upgrades in separate isolated MySQL schemas. The concurrency suite requires an explicit loopback URL for the disposable `transit_and_tile_test_db` fixture and is skipped otherwise. Local H2 tests provide fast feedback and are not evidence of MySQL lock behaviour.

## API boundary

|Path group|Phase 1 behaviour|
|---|---|
|`GET /api/v1/session`|Returns current actor if valid, same-session guest reference if granted and CSRF bootstrap. The server cookie carries the session. No credentials in URL or browser storage.|
|`POST /api/v1/auth/register`, `/login`, `/logout`|Customer-only public registration; login rotates; logout clears access. Writes require CSRF.|
|`GET/PATCH /api/v1/me`, `GET /api/v1/me/bookings`|Protected customer profile / paged history. Query uses the authenticated ID. Email and role are immutable through profile edits.|
|`POST /api/v1/bookings`|Requires a CSRF token and an Idempotency-Key. Owner determined on the server; guest grant is scoped to one stay.|
|`GET /api/v1/bookings/{reference}`, `POST /api/v1/bookings/{reference}/cancel`|Checks owner or guest scope. Guest cancellation needs a fresh proof. Another person’s record returns 404.|
|`POST /api/v1/guest/challenges`, `/verify`|Generic acknowledgement, scoped browser proof, expiration and attempt limits. Only matched guest records enqueue a code.|
|`GET /api/hotels`, hotel detail, availability|Read contracts retained. Unknown availability is never sold.|

The frontend refreshes session state when the browser regains focus or another tab signs in/out. A rejected protected write is not replayed under a refreshed session. Logs do not print the short code, email, full booking reference or request body. The mail worker encrypts its short-lived dispatch envelope, clears it on completion and never rolls back a reservation because mail delivery failed.

## Release and rollback

Suggested commits after review: (1) schema, seeds and configuration; (2) session, ownership and booking intent; (3) guest verification, history and interface; (4) regression tests and documentation. The Phase 1 review gate is separate from approval to commit or publish. Do not begin Phase 2 before Phase 1 has passed its release checks.

If access or delivery fails after release, pause affected booking-management features and mail delivery while preserving records. Do not deploy the old contact-only endpoints or delete current users and bookings. Use a compatible corrective release; rehearse recovery and restoration on a copy. Verify MySQL CI and the chosen test mail setup before treating Phase 1 as released.
