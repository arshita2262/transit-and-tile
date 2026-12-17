# Transit & Tile - Hotel Booking Portal

[Local project walkthrough](docs/project-walkthrough.md) · [Phase 9 release preparation (no deployment)](docs/phase-9-release-readiness.md)

A full-stack hotel booking application built with Java, Spring Boot, MySQL, React, and Vite. Travellers can search hotels, find live demo availability, reserve as a guest or with an account, manage a stay and save a destination postcard.

## Technology Stack

| Layer | Technology |
|---|---|
| Backend | Java 17, Spring Boot 3.3.6 |
| Backend architecture | Spring MVC, Spring Data JPA, Hibernate |
| Database | MySQL 8 |
| Frontend | React 19, React Router 7 |
| Styling | Bootstrap 5, custom CSS |
| Build tools | Maven, Vite, npm |
| Testing | JUnit 5, Mockito, Spring Boot Test |

## Features

- Search hotels by destination and travel dates.
- View hotel details, amenities, room information, and pricing.
- Compare room categories for the same selected dates and group size, with room stock checked independently.
- Create bookings with customer details.
- Generate a unique booking reference for each reservation.
- Calculate booking prices on the backend.
- Open Manage booking immediately after guest checkout. Recover an earlier guest stay on another device with a code delivered to its booking email. Cancellation requires a fresh guest code.
- Sign in to see an account’s own booking history and edit its name or phone. Existing guest bookings are not claimed by matching email.
- Cancel confirmed reservations at no charge at least 24 hours before the hotel’s check-in time (IST).
- View booking confirmation as a travel-themed postcard.
- Download the booking confirmation postcard as a PNG image.
- Filter account bookings by upcoming/current, past, and cancelled. A past stay is not proof of check-out.
- In a separate staff workspace, manage properties and room categories, upload approved images, and check dated capacity and maintenance blocks. Existing bookings keep their original terms.

## Application Screens

1. Home
2. Search Results
3. Hotel Details
4. Booking Details
5. Booking Confirmation
6. My Bookings

## Prerequisites

Install the following before running the application:

| Software | Required version |
|---|---|
| Java JDK | 17 or later |
| Apache Maven | 3.9 or later |
| MySQL Community Server | 8.0 or later |
| Node.js | 24.x (see `.nvmrc`) |
| npm | 11.x (bundled with Node.js 24) |

```text
TRANSIT_AND_TILE_workspace/
├── backend/
│   ├── pom.xml
│   └── src/
│       ├── main/
│       │   ├── java/com/transitandtile/
│       │   └── resources/
│       │       ├── application.properties
│       │       ├── schema.sql
│       │       └── data.sql
│       └── test/java/com/transitandtile/
├── frontend/
│   ├── package.json
│   ├── vite.config.js
│   └── src/
│       ├── pages/
│       ├── components/
│       ├── services/
│       ├── utils/
│       └── styles/
├── .env.example
├── .gitignore
├── README.md
└── DESIGN.md
```

## Database Setup

1. Start local MySQL. For a first preview, create a new empty schema:

```sql
CREATE DATABASE transit_and_tile_phase1_preview
CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

2. On startup Flyway applies the original schema (V1), accounts and guest access (V2), the catalogue and booking-agreement migrations (V3 and V3.1), and additive staff/audit/dated-inventory migrations (V4 and V4.1). Only the opt-in loopback `local` profile loads the five demo hotels. Jaipur and Goa include a second room category. See [Phase 2 room categories](docs/phase-2-room-categories.md) for the V3 catalogue migration and comparison workflow.
3. **Do not point the new app at your existing booking schema before making and verifying a backup.** Automatic baselining is disabled. For a populated database, follow [the Phase 1 migration procedure](docs/phase-1-accounts.md), first on a copy.

## Environment Variables

The backend reads database connection details from environment variables. Do not commit real database credentials.

Required variables:

| Variable | Description | Default |
|---|---|---|
| `DB_HOST` | MySQL host | localhost |
| `DB_PORT` | MySQL port | 3306 |
| `DB_NAME` | Database name | transit_and_tile_db |
| `DB_USERNAME` | MySQL username | Required |
| `DB_PASSWORD` | MySQL password | Required |

### Windows PowerShell setup

Open PowerShell and set the variables:

```powershell
$env:DB_HOST = "localhost"
$env:DB_PORT = "3306"
$env:DB_NAME = "transit_and_tile_phase1_preview"
$env:SPRING_PROFILES_ACTIVE = "local"
$env:DB_USERNAME = "root"
$env:DB_PASSWORD = "your_mysql_password"
```

Replace the username and password with your local MySQL credentials. These values are for your local terminal session and should not be committed to Git.

## Running the Backend

From the project root:

```powershell
cd backend
mvn spring-boot:run
```

The Spring Boot application starts at:

`http://localhost:8081`

Keep the backend terminal running. For guest verification, run a local test mail sink with SMTP on port 1025 (or set `SMTP_PORT`). Use fictional addresses. A customer can sign in without this sink, but guest recovery will not work without a mail delivery service.

## Running the Frontend

Open a second terminal from the project root:

```powershell
cd frontend
node --version  # Expected: v24.x
npm --version   # Expected: 11.x
npm ci
npm run dev
```

The frontend runs at:

`http://localhost:5173`

The Vite development server proxies API requests to the backend at port 8081. Use `npm ci` for a fresh checkout; use `npm install` only when intentionally updating dependencies or the lockfile.

## Running Tests

### Backend tests

By default, the tests that use storage run with an isolated in-memory H2 database. Run the suite from `backend`:

```powershell
cd backend
mvn clean verify
```

The test suite covers application context loading, controllers, services, repositories, booking integration, availability, and concurrency behaviour.

**Note:** The concurrency tests default to skipped outside the explicit isolated MySQL CI fixture. The local account/guest and migration tests use in-memory H2 unless launched in the disposable CI configuration. H2 does not verify MySQL/InnoDB locking. Do not point the full test suite at a shared or production database.

### Frontend linting

From the frontend directory:

```powershell
npm run lint
```

### Frontend production build

```powershell
npm run build
```

## Continuous Integration

GitHub Actions runs on pushes and pull requests. It verifies the Java 17 backend with a disposable MySQL 8.4 service and runs a clean install, production build, and lint with Node 24. The workflow uses only test-database credentials and does not deploy anything.

For a browser smoke check, use fictional guest details: search with future dates, reserve a stay, download the PNG postcard, and open Manage booking without a separate lookup. In a new tab, verify that Find a booking sends a code to your test mail sink. Enter the code, request and enter a fresh cancellation code, and check inventory after cancelling. Verify account history separately with two fictional accounts.

## Design and Implementation

- The backend exposes REST APIs for hotel search, availability, booking, reservation lookup, and cancellation.
- Spring Data JPA and Hibernate handle database persistence.
- Booking prices are calculated by the backend using the selected room's price and stay duration.
- Availability uses the busiest night of the requested stay. A room can be reserved only when there is capacity on every night.
- Pessimistic database locking is used in the booking flow to protect room inventory during concurrent booking attempts.
- The frontend communicates with the backend through HTTP requests.
- The booking confirmation postcard provides a downloadable visual summary of the reservation.

For the original design and constraints, see `DESIGN.md`. For identity and guest access, see [Phase 1](docs/phase-1-accounts.md). See [Phase 3](docs/phase-3-admin-inventory.md) for the local staff setup, inventory rules and rollout checks.
- [Phase 4 local check and rollout notes](docs/phase-4-stay-operations.md)
- [Phase 5 pricing, quote verification and rollout notes](docs/phase-5-pricing.md)
- [Phase 6 discovery, saved hotels and moderation checks](docs/phase-6-discovery.md)
- [Phase 7 inbox, confirmation documents, reports and rollback checks](docs/phase-7-communications.md)
- [Phase 8 local-only sandbox checkout, refunds and safety checks](docs/phase-8-sandbox-payments.md)

## Assumptions and Limitations

- The application uses fictional sample hotel data for demonstration.
- One room from one category is booked at a time. Physical room assignment and multi-room checkout are not implemented.
- Local customer authentication is available. No payments or public deployment. This application uses fictional demonstration data.
- Historical guest stays remain guests; an account cannot claim them by contact match. Mailbox verification applies to guest stay recovery, not account registration.
- The application is a demonstration project and is not configured as a production hotel reservation platform.
- The postcard's weather information is illustrative and should not be treated as a live weather forecast.

## Future Improvements

- Rehearse migration, recoverability and stronger authentication before a public release.
- Integrate a secure payment gateway.
- Extend staff operations to handle the reservation lifecycle. Consider physical room assignment separately.
- Add hotel and booking administration features.
- Integrate a live weather API.
- Add email notifications for booking confirmation and cancellation.
- Deploy the application with production-grade configuration and monitoring.
