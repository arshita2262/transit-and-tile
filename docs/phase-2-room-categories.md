# Phase 2 · room categories and dated inventory

## What changed

A hotel can offer more than one category. Each has its own nightly rate, maximum guest count, total inventory, bed configuration, optional area, amenities and illustrative photos. A guest can compare categories for their party and dates, then reserve **one room** in the selected category. The local fixtures have a second category in Jaipur and Goa; property names, rates, inventory and imagery remain demonstration data.

Availability follows the busiest occupied night **in that category**. The checkout day does not consume inventory. A sold-out night doesn't block another category; a single full night still makes a multi-night stay unbookable in its category. A card distinguishes a room that is sold out, one that is too small and one whose availability could not be checked. The server validates the guest count and category status after acquiring the category lock, rechecks stock, and calculates the amount from the database.

Bookings now record the party and freeze the hotel and room names, destination, check-in/out times, time zone and cancellation terms. Existing rate and total fields remain unchanged. Legacy terms are reconstructed from the recorded property at the migration boundary, explicitly marked as reconstructed; the migration cannot establish historic facts that weren't previously saved. A later catalog edit does not change a booking's confirmation, trip list, postcard or deadline. Guest proof, account history and one-room checkout continue to work. One-room checkout is not an inventory hold.

Scope does not include room numbers, multi-room checkout, child/adult split, maintenance blocks, catalogue upload and partner/admin editing. Existing seed ratings and property imagery are illustrative. When photo delivery is unavailable, the gallery uses a labelled local illustration instead of a broken image. No classification, real-world address or availability is fabricated for an unknown property. All demo properties currently use India-local operating dates and INR.

## API and compatibility

| Endpoint | What it does |
|---|---|
| `GET /api/v1/hotels/{hotelId}/rooms` | Lists active categories and independent offers. Pass `checkIn` and `checkOut` together, and optional `guests` (1–30, default 1). A request without dates gets catalogue detail but no availability. |
| `GET /api/v1/rooms/{roomId}/availability` | Returns the selected category, exact dates, quote and available rooms for the stay. `partyFits` and availability `bookable` are separate from stock. Both dates are required. |
| `POST /api/v1/bookings` | For list-capable clients send the selected `roomTypeId` and `partySize`. Existing clients that omit party size still mean one guest; an omitted value also preserves the legacy submission digest for Phase 1 replays. |
| `GET /api/hotels/{hotelId}` | Adds optional structured property info. Its legacy `roomType` remains the oldest active category, not combined stock. |
| `GET /api/hotels/{hotelId}/availability` | Remains a read for that one designated legacy category. New search cards and hotel pages use the category list instead. |

Inactive properties and categories cannot be added to new stays. Prior bookings remain available to their existing authorized owner or verified guest. A 409 at checkout means that the selected category no longer fits or no longer has inventory; the UI requires a fresh choice instead of allocating a different category silently.

## Migration and release review

- **V3** expands the catalogue, optional room features and snapshot fields. It creates separate links for amenities and media, an index beginning with the room's foreign key, and a uniqueness rule for hotel plus category name.
- **V3.1** verifies the replacement index and the single legacy uniqueness rule, copies valid existing hotel media/amenity lists and snapshots existing bookings, then removes only the obsolete one-category restriction. Keys, prices, totals, states and room foreign keys remain. Invalid imported JSON stops migration to allow repair without discarding the original data. Original list columns remain as compatibility data. The local fixture runner alone adds example categories after schema initialization.
- Rehearse from a fresh database and a backed-up V2 copy before using these migrations on existing data. Verify restore first. Quiesce all older application instances and reservation writers from the preflight through the post-migration checks, otherwise old code could insert unsnapshotted rows or assume a single category. MySQL DDL commits independently; investigate an interrupted migration on a copy, never blindly repair or rerun it. Confirm unchanged booking counts, references, owner IDs, individual amounts, nightly availability by original category, no orphan bookings, and no null agreement snapshots on previously migrated stays. Check both MySQL FK coverage and `(hotel_id, room_name)` uniqueness. Repeat startup and check seed idempotence. Do not use automatic baselining on an unknown schema.

Suggested commit boundaries: (1) expand catalogue and preserve booking agreements; (2) category APIs, server validation and comparison UI; (3) migration/regression tests and docs. Keep changes on a feature branch for verification before merging into main. Real MySQL fresh/upgrade, foreign-key/index and concurrent category booking checks are a release gate, not a claim based on H2. If the rollout fails before categories are introduced, pause the affected routes and correct it against a cloned database. Once a property has multiple categories, do not roll back to a single-category binary or restore the old unique key; use a compatible reader or a forward fix without dropping rooms or bookings.

## Quick preview

Use a new disposable database with the `local` profile and local SMTP test mailbox as in [Phase 1](phase-1-accounts.md). Open Jaipur with two nights comfortably ahead of today. Compare the two categories; change the party to four and confirm the smaller room cannot be selected for checkout. Book the family suite and verify its two-night total, party count, postcard and immediate Manage booking. In a second browser, recover it with the test mailbox and verify fresh cancellation. Inspect rate and availability again for both categories. Repeat with Goa if you want to see a second property.
