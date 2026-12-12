# Next steps

Current state: the library fills itself. A foreground service ticks on a configurable interval
while the app is open, WorkManager covers the closed case, and every source failure is classified
and backed off instead of retried blindly.

1. **Seed real sources.** `SeedSources.pages` currently holds only the owner's Page. Nothing in
   the app asks the user for a link, so how full the library feels depends entirely on this list.
   Add real public Pages and groups; each is validated on first use and cooled off automatically.
2. **Timeline paging.** The scanner reads only the first response per source. "Wide range" is
   currently bounded by what that response contains. Adding bounded cursors is the single biggest
   coverage win.
3. **Cover persistence.** Covers are signed CDN URLs that expire. Cache the first success to
   `files/covers/<seriesId>` and use the remote URL only as a fallback.
4. **Chapter detail from embeds.** `PublicPostMedia` extracts preview images only. The `hasMore`
   overlay is parsed and surfaced but not interpreted.
5. **Battery work.** The foreground service is the honest way to get frequent updates, but it is
   also visible. Consider using the service only while an activity is alive and leaning harder on
   WorkManager otherwise.
6. **Test on a real device.** Startup, notification permission, service restart after a kill, and
   carrier data use all need a phone. Host tests prove none of it.
7. **Licensing and platform terms.** No `LICENSE` file exists. Review content rights, dependency
   licences and accessibility before distribution.
