# Sections and features

- **The calendar has two sources, split on "does it publish a feed?"** JUG
  meetups sync daily into `data/jug-events.json`; a conference has no feed, so
  those are **hand-added, one file per event**, `data/events/<slug>.yaml`.
  `template/event.yaml` is the schema and `Frontmatter.checkEvents` the check.
  Three things: **the generated file is `jug-events.json`, not `events.json`**,
  because Hugo merges `data/events.json` and `data/events/` into one key;
  **one file per event, never a shared list**, so two contributors never touch
  the same bytes; and **nothing has to be deleted**, since the layout drops an
  event the day after it ends. `checkEvents` enforces a **closed key set** —
  data files are not content, so Hugo says nothing about `website:` instead of
  `url:`, and the event just renders with a piece missing.

- **Scheduling a post is a future `date:`, and nothing else.** `buildFuture` is
  false, so a future-dated post is skipped entirely — no page, no entry in any
  list, feed, sitemap or search index. That is already the right semantics, so
  there is no `scheduled:` flag and no `draft:` mechanism; publishing is a
  maintainer moving `draft/<slug>/` into `content/posts/<y>/<m>/<d>/`.

  Four pieces make it work, three because the default breaks something:
  1. **`partials/scheduled-posts.html` reads pending posts OFF DISK** (the home
     widget `coming-soon.html` and `/today/coming-soon/` both render its list), since no
     template can `range` a page that was never built. It is the home page
     aside widget: four directory listings per build, not a walk of every post.
     Titles are **plain text, not links** — the page does not exist yet.
     `.IsHome` is checked in `sidebar.html`, which also bounds the cost.
     The byline is **`byline.html` given slugs instead of a Page** (that input
     exists for this caller), so faces and names here cannot look or resolve
     differently from a card's.
     **`buildFuture = true` is the trap**: it would need a `where .Date "lt"
     now` in every list, term, feed and JSON-LD template plus the Pagefind
     body, and ONE missed spot publishes an embargoed article early, silently.
  2. **`BuiltSite.java` would otherwise BLOCK THE DEPLOY**, since it asserts a
     built page for every source — so scheduling a post would take the site
     down from the moment it merged. `isScheduled()` skips future-dated
     sources, and the count is printed next to the built one.
  3. **`Frontmatter.checkPostDates` enforces two rules.** A post's `date:` must
     MATCH its folder — the folder is the visible half but the `date:` is what
     Hugo publishes off, so a draft moved into October with August still in
     frontmatter goes live immediately, filed eight weeks back where nobody
     sees it, every check green. And a future-dated post carries **no time**.
  4. **`publish-scheduled.yml` is what causes the build.**

  **The publish time is not the author's to choose.** Everything goes out on
  the one daily build, so a scheduled post is dated `YYYY-MM-DD` — midnight
  UTC, giving that build seven hours of slack. Actions cron is best-effort and
  never fires early, so a time cannot make a post publish sooner and can only
  make it LATER: `09:00` is still in the future at the 07:00 build, so the post
  misses its morning and lands at whatever deploy happens next. Hence a hard PR
  failure. **Don't move the cron earlier to make publication "more punctual"** —
  it cannot be, and the slack is what stops a late run publishing on the wrong
  date.

  **The dispatch window starts at the LAST SUCCESSFUL deploy, not 24 hours
  ago**, which is what makes it self-healing: a skipped run still reaches back
  past the post it missed, and a 03:00 human push means the window correctly
  contains nothing. Bounded to 14 days, and it **says out loud** when nothing
  is due, because "nothing was due" and "the scan is broken" are otherwise the
  same green run.

  Two things worth not rediscovering: **a frontmatter reader must stop at the
  closing `---`** (one post has eleven `date:` lines in its body at column 0),
  and **YAML erases the distinction the no-time rule polices**, so the check
  reads the RAW line.

- **A multi-page series is a folder of pages with a `weight`, and nothing
  else.** `partials/series-steps.html` is the single definition; the progress
  bar and the previous/next cards derive everything from it. Both render
  **nothing** when the page has no weight, which is load-bearing: the five
  `install-java/` pages are alternatives, not a sequence, so they correctly get
  no navigation. `checkSeriesWeights` fails the PR on two pages sharing a
  weight, since Hugo's stable sort would silently mis-order them.

- **`/java-quick-start/other-tutorials/` is tiles from a frontmatter list.** It
  deliberately does not copy the board's folder-of-pages mechanism: every entry
  exists to send the reader elsewhere, so a page each would mint a URL, a view
  key and a file to hold four fields.

- **A page must never list its own `url:` in `aliases:`**, and
  `checkSelfAliases` fails the PR. Dozens of pages carried one, and on two it had
  taken the page off the air — Hugo wrote the redirect stub OVER the real page,
  so `/java-quick-start/` served nothing but a refresh pointing at itself. The
  rest happened to win the race, which is exactly why this is a check and
  not a one-time cleanup.

- **`/team/` and `/community-support/` are gone, and both taught the same
  lesson.** `/team/` was the web agency's profile, not foojay's team; its
  aliases moved to `meet-the-team.md` and its view key was remapped.
  `/community-support/` was an alias of `/our-sponsors/` that the scraper had
  followed and stored as a page — and its `url:` collided with the section's
  own `aliases:` entry, **which Hugo does not warn about**, so the stub built
  into no page at all while still appearing in both sitemaps. Check for a `url:`
  collision when a page renders as nothing.

- **WordPress's placeholder title/description are not metadata — replace them
  on sight.** Yoast served one title and one description for any page it had
  nothing for, so 7 pages shared an `<h1>` and 8 shared an `og:description`.
  `.Title` is the page's H1 *and* half its `<title>`, so a placeholder is
  visible twice on every affected page.

- **Sponsor folders can be renamed; the WP URL still has to work.** Each bundle
  records `wpSlug:`, and an `aliases:` entry is emitted when folder and
  `wpSlug` differ. Never hand-edit those two fields.

- **Sponsors ↔ articles is an author list, hand-maintained.** Each sponsor
  bundle carries `authors:`, and `partials/sponsor-posts.html` is the single
  definition — the grid, the counts and "Topics covered" all derive from it, so
  nothing goes stale. Our numbers legitimately differ from WordPress's, because
  author-based attribution is broader; narrow the list if a sponsor should own
  fewer posts.

  **An entry can be date-bounded, because people change employer** — either a
  bare slug or a map with `from:`/`till:`:

  ```yaml
  authors:
    - "tim-kelly"                 # still there: nothing to say
    - slug: "pratik-patel"
      till: "2026-04-01"          # the day they left
  ```

  The bare string stays the default because it is the common case. Four things
  are load-bearing: the
  range is **half-open `[from, till)`**, so the same date is correct for both
  employers with no gap and no double-attribution; **a post counts when it is
  inside the window of AT LEAST ONE author**, so a co-written piece is still
  the sponsor's; **dates go through `time.Format` before comparison**, since
  YAML turns an unquoted date into an object and a quoted one into a string and
  comparing the two silently fails; and the entry key set is **closed**, since
  `until:` for `till:` would be ignored with nothing saying why.

- **Featured Authors are two slugs in `hugo.toml`, and nothing else.** The pick
  rotates monthly and lives in an editor's head — case 3 of the rule.
  Everything on display is derived. **Don't add a `featured: true` frontmatter
  flag**: that is two files to edit per rotation and two to remember to unset,
  which is how an author silently stays featured for ever.

- **Every JUG has a page at `/jugs/<slug>/`, derived; a partner adds a bundle.**
  `content/jug/_content.gotmpl` is a content adapter that makes one page per
  `data/jugs.yaml` entry (slug lowercased, `_` as `-`, via `jug-slug.html`).
  Optional extras live in `content/jug-profiles/<slug>/index.md` with the logo
  beside it (`template/jug.md`, `Frontmatter.checkJugProfiles`); that section is
  `render: never`, like ads, and the layout looks it up by slug. A page with no
  profile is `data-pagefind-ignore`, so 300 thin pages stay out of search.

- **The glossary's folder is `content/pedia/` but its URL is `/java-terms-explained/`**,
  and `/pedia/…` survives as an alias on every entry. Templates reach it through
  `site.GetPage "/pedia"`, never a literal path.

- **A pedia entry is: prose, then optional "More reading on Foojay:", then
  `## See Also`.** The two blocks mean different things — More reading links
  ARTICLES, See Also links other GLOSSARY TERMS. Headings start at `##`. The
  See Also lists are **derived in three tiers** (the entry's own links, then
  entries linking *to* it, then its topical group, only to top a short list up
  to three), capped at six, and root-relative. **A pedia image lives in
  `static/images/pedia/<slug>/`, never hotlinked** — entries are single files,
  not bundles, so there is no folder to co-locate a resource in.

- **The Advisory Board is a folder, not a list.** Each member is a page at
  `/board/<slug>/`, and `partials/board-members.html` is the single definition
  — the grid, the organisation count and the "other members" strip all derive
  from it. Adding a member is one file plus a logo. It stays a landing page
  under `content/pages/` rather than becoming a section, because the page has
  a large WordPress view count under the `pages/board` key and a section would have
  renamed it. Logos carry `logoBackground` for the same reason sponsor logos
  do.

- **Paid home page banners are page bundles under `content/ads/`**, one per
  campaign, so a banner's creative sits next to its copy (`template/ad.md` is
  the schema, `Frontmatter.checkAds` the check). It is a **campaign** model,
  not a sponsor one — one sponsor runs many banners a year, each with its own
  creative and date window — which is why this is not in the sponsor bundles.
  Three settings in `content/ads/_index.md` keep a banner from becoming a page,
  all verified against a real build: **`render: never`** (no URL, no sitemap
  entry, nothing for Pagefind), **`publishResources`** (without it `render:
  never` takes the creative with it and every slide silently loses its
  picture), and **`list: local`**. `expiryDate:` retires a campaign on its own;
  `sponsored: false` is for foojay's own promotions, which carry no "Sponsored
  Content" label.

- **The read counter is ours, first-party, and keyed `<section>/<slug>`.**
  Three reasons, all of which have to hold: **privacy by construction** (the
  Worker receives a slug and stores a slug and an integer — nothing to
  anonymise); **first-party, so the number is true** (a third-party analytics
  domain is blocked for a large share of an audience of Java developers, and
  the count would silently run tens of percent low — the one failure a
  *published* number can't have); and **one number, not two** (WordPress's
  count is the `legacy` column, live views accumulate in `live`, `/all`
  returns the sum, so no template adds them and there is no `legacy_views:`
  field).

  **Counting and displaying are separate.** `views-beacon.html` posts the slug
  with `sendBeacon` and renders nothing unless `[params.views] endpoint` is
  set, so a local build never counts. The number shown is baked into the HTML
  from `data/views.json` — no JavaScript, and it works on cards, which a
  per-page fetch cannot. Up-to-a-day-stale is not a defect in a view count.

  **`partials/views-key.html` is the single definition of what gets counted and
  under which key**, followed by the display, the beacon and the import; drift
  between them shows up as a number that silently stays at zero. The Worker
  validates the key's *shape* rather than an allow-list, so a forgotten
  redeploy can't drop a whole section. **A combined total is
  `views-total.html`**, a build-time sum, so an author's total cannot disagree
  with the cards below it. **Author pages have no WordPress baseline** and
  started at zero — don't go looking for the import that "must have failed".

- **Third-party analytics is the GTM container `GTM-M6ZT5NW`.**
  `partials/analytics.html` (head, as high as possible) and
  `partials/analytics-noscript.html` (straight after `<body>`) are the only
  places the site asks a browser to run someone else's code. Both render
  nothing unless `[params.analytics] gtm` is set, so a fork or a local build
  reports nothing.

  **The GA4 id appears nowhere, and a grep will tell you the site has no
  analytics.** The container fires Universal Analytics tags on `UA-726113-5`,
  which Google resolves **server side** to `G-GS21L12HYK` through its
  UA-to-GA4 connected site tag. Verified in a browser: the hit is
  `/j/collect` with `tid=UA-726113-5` and a `gjid`, which is that bridge.

  **Loading GA4 directly instead is what broke analytics at cutover** — it
  needed Consent Mode defaults, Ketch's `googletag` plugin is present but
  empty on this property, so nothing ever sent the update and every hit went
  out `gcs=G100`. There are **no `gtag('consent', …)` defaults now**, and
  azul.com has none either; gating is Ketch's own, not Consent Mode's.
  Restoring the container fixed it, **confirmed live in GA on 2026-09-23**.

  **The container also injects Ketch**, so `[params.analytics.ketch]` is
  commented out — setting it loads Ketch twice. Worth fixing the other way
  round: azul.com loads Ketch from the page, first thing in `<head>`, ahead of
  its container, and its container carries no Ketch tag (checked). Delete the
  Custom HTML tag in the GTM console, then uncomment.

  **A comment meant to reach view-source must go through `printf | safeHTML`**
  — Go's `html/template` strips HTML comments out of a template.

  **GA4 and `data/views.json` will never agree, and GA4 is always lower. That
  is not a bug in either.** Google's collection domains are on Firefox's
  Enhanced Tracking Protection blocklist, strict by default in private windows,
  and every adblocker does the same — observed live, not assumed. The read
  counter is first-party and indistinguishable from the rest of the site. The
  two count different populations: **don't reconcile them, don't swap the view
  counts for GA4 numbers because GA4 looks more authoritative, and don't treat
  a growing gap as drift.** Also: a consent test in a Firefox private window
  measures ETP, not consent.

