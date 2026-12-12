# Source research

The owner supplied a public chapter post. A logged-out host request followed its share URL to a public Facebook post. Its Open Graph description identified a chapter and exposed one Facebook CDN JPEG (300 × 3500). The JPEG was retrieved by the host. This does not establish that it is the complete chapter, that all images can be enumerated in order, that a phone can retrieve it, or that carrier access is free. The user's share link and short-lived signed media URLs are intentionally not stored here.

The same post was also checked using the actual JVM `PostInspector`; caption and the presence of an allowed CDN image were correctly identified. This was a host test, not an Android or restricted-carrier test.

The `PostInspector` is a narrow experiment: requests only HTTPS Facebook post destinations, validates each redirect, limits HTML bytes and extracts preview metadata. It never downloads the preview or treats it as a complete chapter. Its allowed domains are not evidence of carrier zero-rating; missing allowed Facebook login/CDN domains can cause failures. The user can save up to 100 Facebook source URLs locally, but these are not yet crawled as Page or group feeds. No private group scraping, Facebook session or Meta login is implemented. URL inspection cannot prevent DNS-level threats, carrier billing, or future changes in Facebook responses. Fetching publicly accessible data may also be subject to platform terms.

The local chapter viewer references up to 200 user-selected device images. A SQLite database saves their URI order, not image contents. Provider access and persisted permissions depend on the document provider. This is a single local chapter, not a library or downloader. Removing an entry does not delete the original file.

Next research should compare public multi-photo post traversal and expiring media URLs using authorized test content, and assess supported Meta API permissions. Signed media links are sensitive and must not be logged or published. Do not request passwords, cookies or access tokens in reports.
