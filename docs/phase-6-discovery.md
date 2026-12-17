# Phase 6: Search, saved hotels and verified reviews

## Try it on the local demo

Use a disposable schema, a fictional customer account, and the explicitly provisioned local staff account from Phase 3. Do not connect to a production database or an external mailbox.

1. Search Jaipur, choose dates and four guests. Apply the available-only and maximum total filters, then open a result. Its detail URL keeps the selected dates, guest count and category. Go back or reload: the filters and page are part of the URL. Browse without dates to see base nightly rates instead of whole-stay totals.
2. Save a property while signed in. It appears once under **Saved hotels**; removing it does not remove the property or a booking. A hotel that stops accepting bookings remains removable from your own saved list.
3. Reserve, then let the demo staff record a check-in and checkout. On **My Bookings**, open the completed stay to publish one review. Cancelled, checked-in, unowned guest, inaccessible and no-show stays cannot be reviewed. Your account can edit or withdraw its own review. Reviews are shown as plain text; leave out booking references, contact details and other private information.
4. In **Staff workspace → Reviews**, hide a published review with a reason and check that the public count changes. Restore it from **Hidden by staff**. Staff cannot change the rating or wording or restore a review the customer withdrew. An edit by the author does not undo a staff hide.

## Search consistency and bounds

`GET /api/v1/hotel-search` accepts a destination or hotel name, paired dates, guests for one room, category or property type, price bounds, stars, verified-rating floor, repeated amenity codes, free cancellation, available-only, sort, page and size. Amenity codes are server-provided in the result facets. Open two valid date selections for the same category to compare the exact payable totals; undated results use the lowest qualifying base rate. No coupons are assumed for public price estimates.

A dated query fetches candidates before applying date/stock/offer rules; it computes the entire eligible set within one repeatable-read snapshot, then sorts, counts and pages. Ties end in the property ID. Price and inventory use the same Phase 5 pricing evaluator and same stock time intervals as checkout. A known sold-out property is distinct from an offer that could not be checked. Unknown offers do not pass available-only, and a search that cannot truthfully match a price filter returns a retryable error rather than a partial exact count. Details and checkout revalidate current data.

The browser sends a single public search request per query; signed-in results add one optional batched saved-status request. The backend bounds a complete query to 1,600 candidate categories, 20,000 rows in any materialized detail batch and a six-second transaction timeout. Crossing a bound asks the customer to narrow their query. The bounded read consists of at most ten batches for a dated page (one candidate query, reviewed aggregates, popularity, two amenity batches, dated prices, three stock batches, and the selected page's photo batch). No database query runs per returned hotel or category. Live volume benchmarks and MySQL query plans remain release checks; V7 adds engagement indexes for the new access paths and no speculative hotel-search indexes.

## Release and rollback

V7 does not manufacture votes from seed ratings. It adds one unique saved-hotel link per customer/property and one unique verified review per completed booking. Public averages use only published verified reviews. Sorting and rating filters use exact averages; rounding to one decimal is presentation only. Staff moderation updates visibility and audit together, with a reason and expected revision.

Before publishing, verify V7 on fresh and populated disposable MySQL schemas, both account-isolation and duplicate-write races, exact dated page totals and price calculations, and the browser search/save/review/moderation flow. No Phase 6 enhancement requires a third-party service.

Suggested commit boundaries: search read model → filters and pagination UI → favorites → verified reviews and moderation. If needed, pause saved-hotel writes with `TRANSIT_ENGAGEMENT_FAVORITE_WRITES=false` and review writes/moderation with `TRANSIT_ENGAGEMENT_REVIEW_WRITES=false` independently. Do not delete saved links, reviews or audit history. Disable affected filters or close search temporarily rather than restoring a path that misstates date availability, totals, or reviewed scores.
