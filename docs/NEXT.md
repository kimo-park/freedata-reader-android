# Next steps

Current state: the library, series grouping, cover/description metadata, paged + vertical reading,
progress, and the automatic scanner are implemented and covered by unit/Robolectric tests.

1. **Verify discovery on a real device.** The scanner is bounded and testable through fakes, but
   how much a given Page exposes to a logged-out client is an empirical question. Log per-source
   link counts and keep the unavailable-vs-empty distinction honest.
2. **Paging.** Facebook timelines are infinite; the scanner currently reads only what the first
   response contains. Add bounded "load more" cursors before claiming wide coverage.
3. **Cover persistence.** Covers point at signed CDN URLs that expire. Cache the first successful
   cover to `files/covers/<seriesId>` and keep the remote URL only as a fallback.
4. **Chapter detail from embeds.** `PublicPostMedia` extracts preview images only. Multi-photo
   count, order and quality still need verification; the `hasMore` overlay signal is parsed and
   surfaced but not interpreted.
5. **Bulk operations.** Mark-all-read is per series. Library-wide "read all" and per-source cleanup
   are missing, and there is no cache management screen.
6. **Test on device and plan.** Startup, source reachability, CDN access and carrier charges need a
   real phone; host tests prove nothing about zero-rating.
7. **Licensing and platform terms.** No `LICENSE` file exists yet. Review content rights,
   dependency licenses and accessibility before any distribution.
