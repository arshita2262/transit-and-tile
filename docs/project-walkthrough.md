# Transit & Tile: portfolio walkthrough

**Scope:** the local hotel-booking demo. No public site, live payment gateway, real charges or outbound mail.

## Set up the demo

Use the [README](../README.md) for Java 17, MySQL, and the React frontend. For the checkout screens, use the explicitly named disposable payment database and the loopback recipe in [Phase 8](phase-8-sandbox-payments.md), not an existing database. Use a fictional traveller and dates in the future. Keep demo credentials off the recording.

## Walk through both sides

1. **Search as a guest.** Open the home page, choose Jaipur and a two-night stay, and search. Point out room-category choices, dated availability and the total for the chosen dates. Change a filter and reload to show the URL retains it.
2. **Reserve a room.** Open the hotel, choose a category, and review dates, total and cancellation terms. For an account-based demo, sign in first; the same customer view also supports guest bookings. The backend issues and rechecks the quote; the browser does not choose the price.
3. **Show test checkout.** Reserve a test hold. Try a simulated decline, start another attempt, then choose simulated success. The room is confirmed only after server verification. Open the private test invoice. Say out loud that this is a simulation, not a gateway connection.
4. **Show what the guest gets.** Continue to the confirmation page, download the destination-themed postcard, and open **Manage booking** directly. Open **My Bookings**, the booking inbox and postcard history using the signed-in account. **Find a booking** is the separate verified guest fallback; a booking reference alone is not access.
5. **Switch to staff.** Sign in with the fixture staff account. Open **Properties → Room categories → Inventory calendar**. Show reserved, blocked and free rooms for a date; add one fictional maintenance block and release it. Open the matching booking in **Arrivals and departures**. Staff can record check-in, checkout or no-show when the state and dates permit; do not imply a future stay is ready for check-in.
6. **Close on operations.** Show **Reports** for a single property and **Sandbox payments**. Explain that booked value is not money collected. **Audit log** records the staff change.

### What to say if asked how it works

- **Stack:** React/Vite, Java 17/Spring Boot, MySQL and Flyway, with separate controller, service and data access layers.
- **One real engineering decision:** booking and staff inventory use the same room-level database lock before changing availability. That avoids selling the same last room twice. Learn the transaction and availability checks before discussing them in an interview.
- **One product decision:** a guest who has just booked can go straight to **Manage booking**, instead of immediately recovering a reservation they just made.
- **Limits:** Spring/MySQL and browser checks are not a production release. The checkout, invoice and refunds are simulated; external hosting, live operations and recovery readiness are outside this demo.

For a 90-second recording, spend about 15 seconds on the problem, 40 on search → confirmation → management, 25 on the transaction/inventory decision, and 10 on what remains simulated. Explain your own contribution accurately, especially on changes you reviewed rather than wrote.
