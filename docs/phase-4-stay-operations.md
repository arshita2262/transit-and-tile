# Phase 4: Stay operations and cancellation

## Local check

Use only a fresh or purpose-built disposable database. Follow the Phase 3 runbook to sign in with an explicitly provisioned fictional staff account. Do not point these checks at a live database or enable an external mail server.

1. Reserve a room as a customer or guest. In **Manage booking**, check the timeline and the saved cancellation terms.
2. Open **Staff workspace → Arrivals and departures**. Filter by the date at the property or by exact booking reference. A still-confirmed stay can be checked in from its booked arrival time until its booked departure. The no-show grace period defaults to six hours after arrival time. After that, staff can still receive a late guest unless the stay has been marked no-show. The server owns these clocks.
3. After verifying the guest in person, check them in and enter a short operational reason, not identity numbers, contact details or other private information. A checked-in stay still uses its existing room allocation. In Manage booking, cancellation is no longer available.
4. Check out on the booked departure day, or record an authorized early departure with a reason. An early departure releases nights from that property-local date; dates before it retain their occupancy. An unrecorded late checkout is not silently backdated or reopened. That case remains for an explicitly approved exception policy, outside Phase 4.
5. After the grace period, a still-confirmed missed arrival may instead be marked no-show with a reason. Nights before the property's operational date are left unchanged.
6. In **Cancellation policies**, publish a new immutable version and apply its number to a room category. New guests must see that version at review; historical bookings keep their saved deadline and do not move to the new version. No charge or refund is made in this phase.

The customer timeline and downloadable postcard display confirmed, cancelled, checked-in, checked-out and no-show states without treating every status as confirmed. An imported baseline status is visible without inventing an event time. Guest cancellation keeps its separate fresh verification and nothing is sent to a live mailbox during testing.

## Data and release controls

- V5 assigns the existing 24-hour policy to existing bookings and categories, preserves the frozen agreement JSON, and adds append-only booking history. Cutoffs are inclusive and use the original property's local check-in converted to a particular instant.
- Staff mutations require an active platform administrator, recent staff proof, an expected version and a reason. Lock order is room category, then booking. Status, history, stock cutoff, one notification intent and privileged audit commit together. Notification intents have no external delivery in Phase 4.
- Retain closed historical dates. A shortened stock interval does not alter the originally agreed check-out or historical price. The public availability calculation and staff calendar use the same intervals.
- Proposed commit boundaries: schema and immutable policy data; lifecycle and shared inventory; staff desk; customer timeline, postcard and verification evidence.
- Before publishing, verify V5 against both fresh and populated MySQL fixtures and exercise the concurrent staff transition gate. Run browser smoke on fictional records. This branch is not a deployment.
- If rollback is needed after V5 has been used, pause staff changes with `TRANSIT_STAY_STAFF_WRITES=false` and keep the new status-aware readers. Do not restore a two-status reader or delete versioned agreements or history. Roll back forward with a compatible patch, after verifying the database backup and quiescing older writers.
