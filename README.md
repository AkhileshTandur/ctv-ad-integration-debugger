# Signal — CTV Video Ad Integration Debugger

A runnable Java + vanilla JavaScript application that fetches video ad tags over HTTP, follows VAST wrappers, checks declared media compatibility, previews sequential ad pods, and stores diagnostic reports in PostgreSQL.

## Start on Windows

Prerequisites: JDK 21 or newer, Docker Desktop with the Linux engine running, and PowerShell. Node.js is needed only for tests and regenerating the sample clip.

```powershell
./scripts/start.ps1
```

Open **http://127.0.0.1:8080**. The script downloads Gson 2.13.2 and PostgreSQL JDBC 42.7.15 from Maven Central, starts PostgreSQL, compiles Java, and runs the server. Stop the foreground server with Ctrl+C. Stop the database with `docker compose stop`; the named volume preserves reports.

Default local database: `localhost:15432/ctv`, username `ctv`, password `ctv_local_demo`. Environment overrides: `PORT`, `DB_URL`, `DB_USER`, `DB_PASSWORD`. These credentials are for local development only. The HTTP server and database port bind to loopback.

## Try the workflow

1. Keep the default healthy wrapper scenario and click **Run diagnostics**.
2. Inspect the two HTTP hops, compatible media, and plain-language report.
3. Click **Play compatible pod** to play both generated three-second clips sequentially.
4. Select unsupported codec, excessive resolution, timeout, empty response, circular wrapper, malformed XML, HTTP error, or no ads and run again.
5. Review run history and recurring failures grouped by device and ad unit. Download any report as JSON.
6. Paste a publicly accessible Google Ad Manager VAST tag to inspect its actual response. Expand any GAM macros yourself. Tags can contain sensitive parameters; complete URLs are retained in local reports.

## Tests

Start the application first, then:

```powershell
npm ci
npx playwright install chromium
npm test
```

Tests exercise the real Java HTTP service and PostgreSQL. They create records with ad unit `automated-verification`. Browser tests check two-ad playback, report export, and mobile layout. Results and a dashboard screenshot are saved in `test-results/`.

The 16 seeded mismatch cases intentionally declare incompatible codecs (8) or oversized dimensions (8) for the legacy profile. They test metadata validation; they are not 16 physical-device or binary-decoder tests. Sample media is a generated H.264/AAC color-bar clip, including for fixtures whose metadata deliberately misrepresents it. The suite does not substantiate historical claims about diagnosis time or a prior 14/16 result.

## Architecture

`src/Main.java` contains the HTTP API, secure XML parser, wrapper resolver, compatibility engine, JDBC persistence, and local fixture server. `public/` contains the dashboard and generated video. PostgreSQL stores complete JSONB reports alongside indexed timestamps and device/ad-unit/status fields. No in-memory fallback silently substitutes for database persistence.

| Endpoint | Purpose |
| --- | --- |
| `GET /api/health` | Live database check |
| `GET /api/profiles` | Simulated device capability profiles |
| `POST /api/runs` | Diagnose `{ "tag": "https://…", "device": "legacy", "adUnit": "preroll" }` |
| `GET /api/runs` | Most recent 100 saved reports |
| `GET /api/summary` | All-time counts grouped by device and ad unit |
| `GET /fixtures/{name}` | Deterministic local VAST scenarios |

Profiles are illustrative capability presets, not claims about particular device manufacturers. Compatibility requires an explicit supported codec, MP4 media type, and valid dimensions within the profile. Unknown codec metadata is flagged conservatively. Multiple renditions pass an ad when at least one rendition is compatible. Browser playback chooses one compatible rendition per sequence and reports actual browser errors separately from the persisted metadata report.

## Scope and limits

- Supports linear VAST inline ads, wrappers, redirects, and basic ad-pod sequence order. Not a complete IAB conformance validator or production ad SDK; VPAID, SIMID, VMAP, verification, fallback rules, and tracking event delivery are outside this demo.
- Requests use a two-second timeout, a maximum wrapper depth of eight, and at most 32 hops. Responses above 2 MB are rejected after download. HTTP errors, invalid XML, no ads, missing media, cycles, and incompatible media produce actionable issues.
- XML DTDs and external entities are disabled. Private IP destinations are blocked except the built-in fixtures. This local tool is not hardened against DNS rebinding or hostile resource-exhaustion attacks. Do not expose it publicly without authentication, network egress controls, streaming response limits, and concurrency quotas.
- No actual GAM account integration is required; this service replays supplied HTTP tags. Live ads depend on account configuration, geography, consent, inventory, and tag parameters. No impression or tracking URLs are fired by the debugger.
- Diagnosis duration measures execution time only. No claim of a measured 20-minute-to-one-minute human workflow improvement is made.

## Recreate the demo video

```powershell
node scripts/generate-video.js
```

## Project layout

```text
src/Main.java              Java backend
public/                   Browser UI and sample MP4
compose.yaml              PostgreSQL with persistent volume
scripts/start.ps1         Download dependencies, compile, and run
scripts/generate-video.js Reproducible sample-video generator
tests/debugger.spec.js     API and browser integration tests
playwright.config.js      Test configuration
```

This repository is ready for GitHub, but no remote repository is created or published automatically.
