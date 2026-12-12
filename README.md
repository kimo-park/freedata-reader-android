# The Drifters

An Arabic-first Android reader that builds its own library from public Facebook Pages and groups.

Point it at a handful of public sources and it discovers posts, reads their public metadata, and
files each recognisable chapter under its series with a cover, a description and a numbered
chapter list. Long-press-free: the whole thing runs from one screen.

## What works

- **Automatic discovery.** `Scanner` walks every saved source, collects post links from logged-out
  HTML, `<a href>` markup and embedded JSON payloads, then reads each post's public metadata.
  Captions in a clear `Title : 12` / `Title - Chapter 12` shape become chapters.
- **A real library.** Series are rows, not a string on a chapter. Each has a cover (falling back to
  a deterministic coloured tile), a description taken from the Page's own metadata, and progress.
- **Reading.** Paged and vertical modes, tap-the-thirds paging, a seek slider, and per-chapter
  resume that survives reordering and rotation.
- **Honest states.** A source that cannot be reached is reported as unavailable, never as empty.
  Auto-guessed matches stay badged as unverified, and a preview download is labelled partial.

## Build

Requires JDK 17 and the Android SDK with platform 35.

```bash
./gradlew :app:assembleDebug      # build
./gradlew :app:testDebugUnitTest  # unit + Robolectric tests
```

`gradle.properties` is tuned for a small build machine (`-Xmx850m`, one worker). Raise
`org.gradle.jvmargs` if your machine allows it — the build is noticeably faster with more heap.

## Architecture

| File | Responsibility |
| --- | --- |
| `Store.kt` | SQLite schema (v8) and every read/write. Single connection, migrations, cascade deletes. |
| `Model.kt` | `Series`, `Chapter`, `SeriesDetail`, `ReaderState`. |
| `Catalog.kt` | Series/chapter keys, Arabic folding, caption parsing. The grouping rules live here. |
| `Scanner.kt` | Wide discovery loop: sources → links → metadata → chapters. Bounded and cancellable. |
| `PostInspector.kt` | Network layer. URL allowlisting, redirect re-validation, byte caps, OG/JSON-LD parse. |
| `PublicPostMedia.kt` | Public embed image extraction and bounded download. |
| `ReaderViewModel.kt` | Owns the store and all I/O. UI state is a single `UiState` flow. |
| `LibraryScreen.kt` | Grid/list library with search and unread filter. |
| `SeriesScreen.kt` | Series detail: cover, description, chapter alternatives, read management. |
| `DiscoverScreen.kt` | Sources, auto-scan control, add-a-page-by-name. |
| `ReaderScreen.kt` | Full-screen reader. |
| `Theme.kt`, `Components.kt` | Material 3 palette and shared cover/row/badge composables. |

### Data flow

```text
MainActivity ─▶ ReaderViewModel ─▶ Store (Dispatchers.IO)
                     │                    ▲
                     ├─▶ Scanner ─────────┘
                     └─▶ PostInspector ──▶ facebook.com (allowlisted)
```

All SQLite and network work happens off the main thread. Nothing is written from composition.

## Tests

`app/src/test/java/com/freedata/reader/`:

- `CatalogKeysTest` — Arabic folding and conservative caption parsing.
- `StoreTest` — idempotent chapter insert, progress clamping, cascades, ordering.
- `ScannerTest` — discovery through injected fakes; no network.
- `MigrationTest` — real v6 → v8 upgrade, including series grouping.
- `PostInspectorTest`, `DiscoveryTest`, `PublicPostMediaTest` — URL policy and parsing.
- `StartupTest` — the activity launches and the FileProvider is configured securely.

## Limits

Facebook exposes little to logged-out clients. Discovery only sees what the public HTML and
embedded payloads contain, so a Page may legitimately yield zero links. This is not a private-group
integration, it does not log in, and it may stop working as Facebook changes. Carrier zero-rating is
not verified. Only add content you have the right to read.

No `LICENSE` file exists yet — that must be decided before any distribution.
