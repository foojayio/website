# Known gaps

Most of what this section used to list closed at or before cutover: the
scrapers are deleted, the fetchers all run daily for real, the theme carries
the live site's own palette, Featured Authors exist, `/java-terms-explained/` holds every
entry, search is live, and the paid banner carousel is built (see the ads
convention below). What is genuinely still open:

1. **Ketch's Google Consent Mode plugin is listed but not configured** on the
   `azul`/`foojay_io` property: the config has `"googletag": {}` — an empty
   object, where `gpc` beside it carries real `purposeMappings`. So Ketch
   records consent on its own side and never calls `gtag('consent','update')`.
   That is why loading GA4 directly flatlined analytics at cutover, and why
   the site is back on the GTM container with no Consent Mode defaults.
   Configuring that plugin is what would make a direct GA4 tag viable again —
   and **a plugin key in the config listing is not evidence it is
   configured**; only a browser can tell you.
2. **Every image has a description, but a model wrote them and no person has
   reviewed them** (2026-11, from the picture; a few from context where the file
   would not open). Podcast transcripts are YouTube's automatic captions.
   `Frontmatter.checkImageAltText` warns rather than fails and prints a per-year
   count; see the accessibility convention for why.
3. **Author-written dead links** inside article bodies, reported by
   `BuiltSite.java` rather than failing it. Three clusters: bare domains with
   no scheme, WordPress artifacts (`_wp_link_placeholder`, `/wp-admin/…`), and
   `/wp-content/uploads/` paths never localised, including two `.mp4`s and a
   PDF simply absent from the build.
4. **Some external image references are unrecoverable** — dead, behind a bot
   wall, mermaid.ink 503s, connection failures, and live CI badges, which are
   deliberate. Each is named with its post in the sweep's report.
5. **`worker/views/wrangler.toml` still has a placeholder `database_id`**, so
   a `wrangler deploy` from this repo would not work. It was deployed by IT.
6. **The two branch-protection deviations** above want a decision: one ruleset
   instead of two, and required approvals at 1 instead of 0.
7. **Hotjar (`hjid` 2547610) and Reo.dev (`b38cec169d83063`)** ran on the
   WordPress site and were deliberately not carried over. Decide separately.

**A lesson worth keeping from a gap that closed**: `/java-terms-explained/` looked complete
because the WordPress index is **paginated and lists only some of them**.
`terminology-sitemap.xml` was the honest count. Check a sitemap, not an index
page, if anything here is ever compared against an archived copy of the old
site.

