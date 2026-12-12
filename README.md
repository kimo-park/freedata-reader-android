# The Drifters

An Arabic-first Android reader that keeps itself up to date. You never paste a link, pick a
source, or press refresh — the library fills itself.

## How it behaves

Open the app and the library is already there. Behind the scenes a sync loop checks the saved
sources every 20 minutes (configurable), reads whatever public posts it can see, and files each
recognisable chapter under its series with a cover, a description and a numbered chapter list.

If you close the app, WorkManager picks up the same work on a slower cadence. If a source refuses
to answer, it is parked with an appropriate cool-off and retried later — the app is designed to run
for weeks unattended without either giving up or getting banned.

There is deliberately no scan button in the reading flow. The only interactive controls are ways to
*look* at what is already there, plus a settings screen where the sync interval and the batch size
can be changed or switched off. A "Check now" button appears in exactly one place: the empty library
state, for the moment a user looks at a blank screen and wants to know something is happening. It
runs the same engine with the same cool-offs, so it cannot be used to hammer a source.

### One series, several pages

Five pages can post "Solo Leveling" with different chapter counts. That is one series, not five.
A chapter is identified by *(series, chapter number, page)* — not by the post link — so a page
re-uploading a chapter refreshes the stored link instead of adding a duplicate row, while a
*different* page posting the same chapter is kept as an alternative. The chapter list shows one
entry per chapter with the best copy (downloaded pages first) and can expand to the other sources.
Counts and progress count distinct chapters, so a 60-chapter series that three pages each posted
still reads as "60 chapters".

### Rationing discovery

A first pass introduces at most 10 new series (adjustable 1..50 in settings). A series already in
the library keeps receiving new chapters while that batch is full, because "find new series" and
"update what you have" are separate budgets. New series stay; they are never re-imported, only
topped up.

## Surviving walls

Facebook does not want to be scraped, and the app assumes it will be told no in several ways.
Every failure is classified, and the classification decides the retry:

| Wall | Detected by | Response |
| --- | --- | --- |
| Timeout / DNS / reset | `IOException` | exponential backoff from 1 min, capped at 1 h |
| HTTP 429 | status code + `Retry-After` | honour the server's hint (never below 2 min) |
| HTTP 403 / 451 | status code | park for 6 h |
| Login interstitial | redirect into `/login`, `/checkpoint`, or wall HTML | park for 12 h |
| 404 / 410 | status code | treat as removed, not as an error |
| Unparseable page | reached but unexpected shape | backoff, keep trying |
| Never worked at all | 0 successes after 6 failures | park for 24 h |

A rate limit or block on a single post stops that source immediately rather than walking the rest
of the timeline. One broken source never stops the others. A pass never throws into the service.

## Build

Requires JDK 17 and the Android SDK with platform 35.

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

`gradle.properties` is tuned for a small build machine (`-Xmx850m`, one worker). Raise
`org.gradle.jvmargs` if your machine allows it.

## Architecture

| File | Responsibility |
| --- | --- |
| `Store.kt` | SQLite schema (v9), migrations, all reads/writes. |
| `Model.kt` | `Series`, `Chapter`, `SeriesDetail`, `ReaderState`. |
| `Catalog.kt` | Series/chapter keys, Arabic folding, caption parsing. |
| `Scanner.kt` | One bounded pass: sources → links → metadata → chapters. Classifies failures. |
| `SourceHealth.kt` | `Failure` taxonomy, per-source health, `RetryPolicy`. The resilience rules. |
| `SyncEngine.kt` | Decides which sources are due, runs a pass, persists health. |
| `SyncService.kt` | Foreground service: the tick loop while the app is open. |
| `BackgroundSync.kt` | `ReaderApplication` + WorkManager job for when it is closed. |
| `PostInspector.kt` | Network layer: allowlisting, redirect re-validation, typed failures. |
| `PublicPostMedia.kt` | Public embed image extraction and bounded download. |
| `ReaderViewModel.kt` | Library state and user writes. Does not own scanning. |
| `LibraryScreen.kt` | The grid. Search, unread filter, no scan control. |
| `SeriesScreen.kt` | Series detail and chapter list. |
| `SettingsScreen.kt` | Sync interval, on/off, optional extra sources. |
| `ReaderScreen.kt` | Full-screen reader. |

### Data flow

```text
SyncService (tick) ─┐
                    ├─▶ SyncEngine ─▶ Scanner ─▶ PostInspector ─▶ facebook.com
WorkManager (tick) ─┘        │           │
                             │           └─▶ Store.addChapter / enrichSeries
                             └─▶ Store.saveHealth ─▶ RetryPolicy decides next attempt
                                        │
                        LibraryUpdates ─┴─▶ ReaderViewModel ─▶ UI
```

## Tests

`app/src/test/java/com/freedata/reader/`:

- `RetryPolicyTest` — backoff growth and cap, rate-limit hints, login walls, stale sources.
- `SyncEngineTest` — unattended passes: blocked sources skipped, one failure isolated, health persisted.
- `ScannerTest` — discovery via injected fakes; rate limits abort the source.
- `FailureClassificationTest` — login redirects and interstitial HTML are recognised.
- `StoreTest` — idempotent inserts, progress clamping, cascades, numeric ordering.
- `MigrationTest` — every v3–v6 path to v9, including series grouping.
- `CatalogKeysTest` — Arabic folding and caption parsing.
- `PostInspectorTest`, `DiscoveryTest`, `PublicPostMediaTest`, `StartupTest`.

## Limits

Facebook exposes little to logged-out clients, so a source may legitimately yield nothing. The
scanner reads only what the first response contains; timeline paging is not implemented, so
"wide" coverage means "everything visible without scrolling". This is not a private-group
integration, it does not log in, and it may stop working as Facebook changes.

The foreground service is what makes frequent updates possible; Android may still delay or defer
WorkManager passes. No `LICENSE` file exists yet — that must be decided before any distribution.
