# Source research

For the owner's public test post, logged-out Open Graph metadata exposed the chapter caption and one 300 × 3500 CDN image. The public Facebook post embed exposed five image records in document order and an additional “+7” overlay. The Kotlin parser found all five, and a separate host request retrieved the five images at widths of 300–400 pixels. The overlay signals more content, but its exact count semantics, complete image order and missing pages have not been verified. Signed media URLs are not stored in source or logs.

The experimental adapter resolves a public post and reads its public embed without a login. Only Facebook CDN HTTPS image URLs are accepted, every redirect is checked, and downloads are byte- and image-dimension-limited. The saved pages are explicitly labeled as an unverified partial preview, not a complete chapter. This is not a private-group integration and may stop working as Facebook changes. Source scanning is limited to visible post links in logged-out HTML; the owner's test Page returned none. Respect content rights and platform terms.

Carrier access, phone behavior, image quality, group access and billing are not established by host tests. Never request passwords, cookies or access tokens in support reports.

A bounded anonymous GraphQL timeline request for the owner's public Page returned a rate-limit error in the host environment. It was not used as a reliable integration and was not repeatedly retried. The automatic scanner currently checks link and structured JSON data exposed in logged-out Page HTML; it cannot conclude that a Page is empty when links are unavailable.
