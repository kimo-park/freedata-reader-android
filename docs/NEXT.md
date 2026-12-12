# Next steps

Current state: the library fills itself. A foreground service ticks on a configurable interval
while the app is open, WorkManager covers the closed case, and every source failure is classified
and backed off instead of retried blindly.

Discovery is rationed: one pass introduces at most 10 new series (adjustable 1..50), and the same
series posted by several pages is one series with per-chapter alternatives. A known series keeps
receiving new chapters even while the batch is full, so "new" and "updates" never compete.

1. **How much "all of Facebook" is actually reachable.** Logged out there is no enumeration
   endpoint, so discovery is bounded by `SeedSources.pages` plus whatever the first response from
   each of those contains. "Pull in 1000+ series automatically" is therefore a *seed-list* problem,
   not a batching one: the batch of 10 makes a large catalogue trickle in, but something still has
   to name the pages. Options, in order of realism: a curated public Page/group list shipped with
   the app, on-device import of a follow-list export the user already has, and per-source search
   pages. None of these requires a login; none of them can literally crawl the network.

2. **Seed real sources.** `SeedSources.pages` currently holds only the owner's Page. Nothing in
   the app asks the user for a link, so how full the library feels depends entirely on this list.
   Add real public Pages and groups; each is validated on first use and cooled off automatically.
3. **Timeline paging.** The scanner reads only the first response per source. "Wide range" is
   currently bounded by what that response contains. Adding bounded cursors is the single biggest
   coverage win.
4. **Cover persistence.** Covers are signed CDN URLs that expire. Cache the first success to
   `files/covers/<seriesId>` and use the remote URL only as a fallback.
5. **Chapter detail from embeds.** `PublicPostMedia` extracts preview images only. The `hasMore`
   overlay is parsed and surfaced but not interpreted.
6. **Battery work.** The foreground service is the honest way to get frequent updates, but it is
   also visible. Consider using the service only while an activity is alive and leaning harder on
   WorkManager otherwise.
7. **Test on a real device.** Startup, notification permission, service restart after a kill, and
   carrier data use all need a phone. Host tests prove none of it.
8. **Licensing and platform terms.** No `LICENSE` file exists. Review content rights, dependency
   licences and accessibility before distribution.
