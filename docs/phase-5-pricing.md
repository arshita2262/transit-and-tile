# Phase 5: Quotes and pricing

## Run a private check

Use an isolated database and the Phase 3 demo staff account, with the `local` profile. Do not use a real mailbox, collect payment, or copy a production price or tax setting into the demo.

1. In Jaipur, select the Royal Deluxe Haveli Room for two future nights. With no rules, checkout shows a ₹13,000 quote. Reserve one fictional stay and retain its booking reference.
2. Open another checkout for those dates. In **Staff workspace → Properties → Room categories → Pricing rules**, publish a date-specific ₹8,500 rate for the first night. That rule's end date is the following date.
3. Confirm the first quote in the second checkout. The server should reject it and display the new ₹15,000 quote for review, without booking a room. Review it, then choose whether to confirm. The first booking still shows ₹13,000.
4. Optional fixture: add a ₹500 coupon, a ₹100 fee and a **demo-only** 10% tax on the accommodation after discount plus the fee. Applying the coupon to the revised two-night quote yields ₹16,060. The same amount and components appear after booking; the postcard's total matches. No money is collected.

## How the rules work

- The backend quotes one room in INR. The order per hotel-local night is date-specific, seasonal, weekday/weekend, then base. Highest priority wins within a class; active same-priority examples which overlap are rejected. Weekend days are set per property and default to Saturday and Sunday.
- Date intervals include the first day and exclude the end day. A promotion must cover the whole stay and meet the minimum nights. An explicitly entered, eligible coupon replaces the automatic promotion; invalid coupons cannot silently apply. Fees and demo tax windows are selected by property-local **arrival date** and apply to the declared booking-level basis, not arbitrary partial nights.
- Amounts round in INR to two decimals, HALF_UP. The selected discount is capped by accommodation; its rounded nightly allocations sum exactly, with the remaining amount assigned deterministically. Fees and independent taxes apply after discounts; each adjustment displays its saved value. Configuring a demo charge is not approval for commercial tax or collections.
- Quotes last ten minutes, do not hold rooms, and bind the room category, dates, party, cancellation terms, INR lines and prices. Checkout verifies the signed quote and rechecks stock and current terms under the category lock. Expiry or a material change requires review before another submit.
- A refreshed quote does not start a new booking attempt. If the original request already completed, the same unchanged intent returns that booking. If it completed under different terms, another quote with the same attempt does not duplicate it.
- The V6 migration tags past records with a **historical total only** and does not reconstruct taxes, discounts or nightly prices. New reservations persist the exact price lines, which remain available in Manage booking after cancellation, rate changes or a new policy. The postcard shows the settled booking record, not a refreshed quote.

## Staff and release notes

Read staff changes only on a safe fixture. Staff must provide recent proof, the currently displayed version and a short non-sensitive reason. To edit a rule, use **Supersede** to create a new version and retire the prior one atomically. To stop using it without replacement, use **Retire**. That cannot change a previously saved booking.

The local and CI profiles can use an ephemeral development signing key. Other environments must supply a shared, base64-encoded random secret of at least 32 bytes as `TRANSIT_QUOTE_SIGNING_KEY`. Keep it out of code, logs and backups of this worktree. For rotation, install the new key and provide the previous key as `TRANSIT_QUOTE_PREVIOUS_SIGNING_KEY` for the outstanding checkout and retry window. Use the same configuration across application instances.

Before a release, back up the database, quiesce pre-V6 writers, then verify both a fresh MySQL schema and an upgrade of populated disposable fixtures. Compare the sum of price lines with each historical total and verify V6.1's widened amounts. Check competing quoted reservations against the same last room. Verify the checkout and historical receipt before reopening writes.

Suggested commit boundaries: schema and immutable lines → decimal evaluator → signed quote/recheck → staff rate editor and customer UI/tests. If rollback is needed, freeze rate editing (`TRANSIT_PRICING_STAFF_WRITES=false`), block new sales if the compatible quote engine cannot run, and retain the V6-aware reader and frozen agreements. Do not restore flat pricing to new bookings while rules are in effect, and do not delete saved price lines.
