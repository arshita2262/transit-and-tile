# Phase 3 · staff and inventory

Phase 3 adds a separate staff area for a platform administrator. It does not add partner staff, housekeeping, check-in or checkout, automatic pricing, payments or production deployment.

## Preview with disposable data

Follow [the Phase 1 local setup](phase-1-accounts.md), but create a **new**, empty MySQL schema such as `transit_and_tile_phase3_preview`. Use the `local` profile and fictional test records as before. Never use the app’s demo administrator provisioner against an existing or real booking database. To create a staff account only in the local preview, set these in that same backend PowerShell terminal before `mvn spring-boot:run`:

```powershell
$env:TT_DEMO_ADMIN_EMAIL = "staff@example.test"
$env:TT_DEMO_ADMIN_PASSWORD = [System.Net.NetworkCredential]::new('', (Read-Host 'New local staff password' -AsSecureString)).Password
```

Choose a unique password with at least 15 characters and no more than 72 UTF-8 bytes. Nothing defaults to a privileged user. Existing regular accounts are never promoted and existing staff passwords are never replaced by changing these settings. Only the local profile honors these variables. Public registration always creates a customer. Sign in normally with the locally provisioned credentials; the app opens **Staff workspace**. Do not share the password or commit real secrets.

## Workflows

- **Properties**: add an inactive draft, add one or more room categories, activate a category, and then activate the property. A newly opened property needs an address and an active room. Earlier demo properties may keep their previously missing address on unrelated edits but cannot remove a supplied address while open. A property must close before its last active category closes. Closing a property/category hides new sales, not stored reservations, guest recovery or the agreed price and cancellation terms.
- **Inventory calendar**: choose up to 93 nights at a time. The end date is excluded. Capacity is dated, not a single number painted across the calendar. Reserved and blocked units are counted separately per night. Capacity changes and maintenance requests that would displace existing stays or blocks return a conflict with the affected night and shortfall. Released blocks retain their past portion and audit record; a second release is rejected. Future bookings, availability and staff changes use the same category lock and stock rules.
- **Photo uploads**: staff can attach a JPEG or PNG to either a property or a category. The server verifies the real image format and dimensions, caps the file at 5 MB and 20 megapixels, re-encodes it without original metadata, and only serves it publicly once the owner is open. The upload returns a private staff preview while the property is a draft. SVG, WebP and other formats are not accepted in this build.
- **Customers**: view names and masked emails and enable or disable regular customer accounts with a reason. Disabling revokes old sessions and keeps reservations intact; re-enabling requires a new sign-in. Staff accounts cannot be changed from this screen.
- **Audit**: successful protected writes save the actor, UTC time, changed resource, before/after data and reason in the same transaction. Audit reads are recorded too, and increasing record IDs provide a stable pagination cursor. Do not include guest contact details in audit reasons. Failed writes are rolled back and leave no misleading success audit.
- **Overview**: totals and scheduled arrivals/departures are read from records. “Confirmed booking value” is not payment or recognized revenue. No checkout state is inferred from elapsed time.

The server independently checks staff role, CSRF, account validity and expected versions. A stale version returns a conflict, never silently overwriting another staff action. High-impact operations require the account password to have been verified within the last five minutes. The browser has a separate **Reconfirm staff access** control for this; it never replays an administrative action automatically.

## Verification and rollout gate

The migration is additive: V4 adds capacity periods, maintenance blocks, a session revocation epoch, audit rows and validated image storage; V4.1 records baseline capacity as of the property's local cutover date without changing booked terms. Capacity before the first recorded period is only a baseline estimate, not verified historical operations. Rehearse against a fresh MySQL fixture and an isolated populated copy. Keep old writers quiesced, verify backups, then reconcile reservations, individual totals, room stock, block dates and audit entries before turning on staff changes. No previously sold room, reference, payment amount, or cancellation agreement should be modified.

Test customer denial and staff CSRF before creating a property. Add a category with two units, activate it and the property, and book one unit on a future date as a guest. Try to block both units for those dates: this must fail without an audit success. Block one: the night should become sold out. Release the block: the remaining unit should return. Deactivate the property and check that the original guest can still manage that booking. Check that pressing a stale-version save doesn't replace a newer edit. Validate an uploaded fixture photo and reject a non-image; keep public image access closed until the property/category is active.

Suggested commit boundaries: (1) additive schema, privilege and audit groundwork; (2) catalogue, image and customer operations; (3) shared stock ledger, calendar and guards; (4) verification and documentation. If a rollout fails, stop staff writes and continue using a **block-aware** reader. Do not roll back to a build that ignores maintenance or dated capacity, and do not drop blocks, audit history, categories or bookings. Apply a compatible correction or rehearse a coordinated restore/reconciliation on a copy. Real MySQL migration and concurrency CI on an approved feature branch remain required before merging.
