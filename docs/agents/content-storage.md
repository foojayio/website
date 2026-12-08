# Content storage and the shape of content/

- **Idempotency everywhere**: any script touching `content/` must be safe to
  re-run. **And a re-run must not produce a diff that carries no information** —
  a large diff is what the next real change hides behind. Hence: write a data
  file only when its content changed, not when a timestamp moved; and emit a
  key only when the script could ever have filled it (`gitlab:` is omitted
  where empty, but `bluesky: ""` stays, because that genuinely means "we looked
  and there was no icon").

- **URLs are load-bearing.** Every converted post, author and page keeps its
  legacy path via `aliases:` (and an explicit `url:` for pages) — don't
  restructure a URL without adding one. WordPress ran a redirect layer on top:
  **The concrete rules are `aliases:` in `content/`** (chains resolved to their
  final destination, since an alias aimed at another redirect is one search
  engines discard), and **a few regexes are Cloudflare config** in `REDIRECTS.md` —
  `^/blog/(.*)` (foojay's original scheme), `^/almanac/(jdk|java)-…` and
  `^/docs/(.*)`. Some export rules were deliberately skipped because their targets 404 on WordPress too.

  Three post URLs carry an emoji `aliases:` entry written as the literal
  character, because `stripEmoji` removed it from the folder name. **One
  deliberate exception**: heading *fragments*. WP's `#h2-N-slug` anchors are
  gone, so pre-cutover deep links land at the top of the post. Accepted
  knowingly.

- **Every page self-canonicalises, and `canonical:` means "not ours".** `$self`
  is **not** `.Permalink` — on a paginated list that is page 1's URL for *every*
  pager, so `/today/page/2/` and every category pager declared themselves
  duplicates of page 1, asking Google to drop the only crawl path into the
  archive. The only legitimate `canonical:` points at a different page or site:
  the cross-posted articles, and `/download/`.

  **A cross-post canonical rots, and a dead one is worse than none** — it tells
  Google the real version is at a URL that 404s. All of them were re-checked and
  the dead ones removed. **The affected posts are `frozen: true`, and that is
  the fix** — an identical audit a week earlier removed the same ones and a
  re-scrape put every one back. Two traps if it is ever re-run: **a 4xx from a bot wall
  is indistinguishable from a deleted page** (Medium flip-flops 403/410 on the
  same URL, so probe four times and record all four), and **check with two
  clients before believing a failure**, and probe a redirect's TARGET rather
  than the chain.

- **A headerless table is stored with an EMPTY header row**, and
  `render-table.html` omits the `<thead>` when every header cell is blank. GFM
  cannot express a table without a header, and Flexmark handed a headerless
  WordPress table emits a delimiter row with nothing above it — which Goldmark
  does not recognise as a table at all, so **over a hundred tables
  rendered as a wall of literal pipes**. An empty header, **not** promoting the
  first row: only a quarter have a first row that is actually a header, and
  promoting a legend turns a data row into a heading.

- **Headings are stored as ATX (`##`), not setext underlines.** Levels map 1:1
  to the original, and a setext underline heads the **whole paragraph** above
  it, which had three posts rendering prose inside their `<h2>`. Don't
  reintroduce `----` underlines.

- **Code blocks are stored as Markdown fences and rendered as EnlighterJS.**
  `_markup/render-codeblock.html` turns a fence into the
  `<pre class="EnlighterJSRAW">` the vendored initialiser looks for; Hugo's own
  Chroma highlighting is bypassed. Storage and presentation stay separate so
  swapping the highlighter means editing one file, not 1000 posts. The hook
  maps fence tags to the languages in the **vendored** bundle — that list is
  derived by reading the bundle, not from docs, after a hand-written version
  silently rendered hundreds of blocks as `generic`. **There is no `enlighterjs:`
  flag**: detection covers every case, and defaulting it to true would pull
  the whole highlighter bundle onto every page with no code. Don't reintroduce one, and don't put
  raw `<pre class="EnlighterJSRAW">` into `content/`.

  **Check the fence balance after any bulk content pass.** A file ending inside
  an unclosed fence is invisible in the source and Hugo builds it without a
  word — 7 posts were live with everything after their last code sample
  rendered as one grey slab.

- **Mermaid diagrams are a `` ```mermaid `` fence, vendored and lazy.** The hook
  branches on the tag *before* the EnlighterJS path (mermaid is not in
  `$supported`, so it would otherwise render as highlighted source), and
  `baseof.html` loads the library when the RENDERED page contains one — so no
  `mermaid:` flag either. It is the **ESM build** (a small entry plus chunks,
  against a multi-MB UMD single file), which is why `static/vendor/mermaid/` is
  a hundred-odd files; update with `npm pack` and copy the entry plus `dist/chunks/…`,
  **no `.map` files**.

  Four things are load-bearing: `htmlEscape` + `safeHTML` (diagram syntax is
  full of `-->` and `<br/>`); the source is stashed in `data-mermaid-source`
  before rendering, because mermaid replaces the text with an `<svg>` and a
  theme flip needs a re-render; the CSS keys on mermaid's own `data-processed`,
  since the `<pre>` survives and would otherwise keep code-block styling; and
  `suppressErrors: true` with `securityLevel: "strict"`.

- **AsciiDoc is a first-class content format: name the file `index.adoc`.**
  Everything else about a bundle is identical — same frontmatter, same images
  alongside, same PR checks. `template/post.adoc` is the starter file.
  Rendering goes out to the `asciidoctor` binary, which `hugo.toml`'s
  `[security.exec]` must allow (naming one binary REPLACES the default list, so
  all five are repeated there) and whose `GEM_HOME`/`GEM_PATH` are in `osEnv`
  because Hugo hands the child a filtered environment.

  **Hugo's render hooks are a Goldmark feature, so an AsciiDoc article gets
  none of them.** `partials/article-html.html` rewrites asciidoctor's HTML
  afterwards to close that gap, and is called from `baseof.html` too — which is
  not optional, since baseof decides whether to load mermaid by looking for
  markup this partial creates. It does four jobs: code blocks become
  EnlighterJS or mermaid elements (through the same language registry the
  Markdown hook uses, so the two cannot drift); root-relative and absolute
  foojay.io links get the baseURL subpath; **external links get
  `target="_blank"`**, so the two formats agree on what a link to another site
  does (AsciiDoc's own `^` suffix still works and is left alone); and callouts
  become circled digits, because EnlighterJS re-renders a block from its
  `textContent` and would otherwise print the marker's markup literally.

- **A runnable snippet is the `{{< jdoodle >}}` shortcode**, whose `.Inner` is
  the code and whose `files=` names data files kept once in `assets/jdoodle/`.
  `template/post.md` documents it for authors. The loader is derived with
  `.HasShortcode`, so there is no `jdoodle:` flag — same rule as the
  EnlighterJS and mermaid loaders.

  It replaced hand-written HTML embeds that had drifted into four shapes,
  and the shortcode exists because three separate things silently corrupt a
  payload read as `textContent`: **`hugo --minify` collapses a whitespace run
  outside `<pre>`**, which had stripped every leading space from every snippet
  on the site (`keepWhitespace = true` does not fix it — measured — and costs
  +1.9 MB); **a blank line inside the code ended the surrounding CommonMark
  HTML block** and handed the rest to Goldmark; and **`<xmp>` is not a `<pre>`**,
  being RAWTEXT, so `List&lt;Person&gt;` reached the compiler literally. Inner
  text never reaches Goldmark now, leaving only the escaping — `htmlEscape` then
  `safeHTML`, once, exactly as `render-codeblock.html` does.

  **A data file is at `/uploads/<name>` inside the sandbox**, which is the path
  the snippet opens. Two tutorial steps read the same `testdata.csv`,
  which is why it lives in `assets/` rather than being pasted into both.

  **No `data-version-index` and no `clientid` parameter.** The client id is
  foojay's own and identical everywhere, so it is a constant in the shortcode
  rather than a knob set to one value. The version is omitted entirely: the
  plugin reads `dataset.versionIndex` and `JSON.stringify` drops it when
  undefined, so leaving it off means JDoodle's current default — which is what
  a tutorial teaching Java wants, and what the pins it replaced (4 and 6, both
  years stale) had stopped being.

  **Verify a change here by extracting the payload from the BUILT, MINIFIED
  HTML exactly as pym does** — `textContent` of the div, or of its
  `[data-type=script]`/`[data-type=file]` children when `data-has-files` —
  then `javac` and run it. Nothing static can check this: indentation loss, an
  undecoded entity and a truncated snippet all build green and fail only inside
  somebody else's iframe. The conversion was verified that way, every payload
  byte-identical to what the old markup produced.

  The two posts that explain JDoodle keep **raw HTML inside code fences** as
  documentation samples. Those are inert and deliberate; don't convert them.

- **Email addresses are decoded on the way in, never left obfuscated.**
  Cloudflare's Email Address Obfuscation turns every address into a placeholder
  plus an XOR-encoded copy. Two rules: a decode that isn't an address becomes
  text rather than a link (the matcher has false positives like
  `setup-java@v5.5.0`), and an address **inside code** is always plain text, or
  `--docker-email="a@b"` becomes `mailto:a@b`.

- **WordPress's decorative `<hr>`s and `<br>` spacers are dropped, not
  converted** — they carried styling the WP theme supplied. A `<br>` with text
  on its line is a real hard break and stays.

- **Posts are filed by publish date** (`content/posts/<y>/<m>/<d>/<slug>/`),
  purely to keep a directory of thousands of posts browsable. It has no effect on the URL.

- **There is no `tags` taxonomy, deliberately.** WordPress tags its posts but
  never renders them, so the scrapers never saw one and every post landed with
  an empty `tags:` — no term pages, against categories' hundreds. All of it was
  removed. Categories are the taxonomy.

- **Emoji come off post TITLES, never out of bodies.** A title is the card, the
  RSS item, the browser tab and the `og:title`. Bodies are untouched: hundreds of posts
  carry thousands of emoji, among which arrows, `(TM)` and comparison-table check marks
  are load-bearing. The rule is `\p{IsExtended_Pictographic}` plus skin tones,
  keycaps, variation selectors and ZWJ — **not** `\p{IsEmoji}`, which is true
  for ASCII digits and would eat the "5" out of "The 5 Knights".

- **`related_posts` is manual**, chosen by the author — never replace it with
  an automated similarity algorithm. Four entries is the house convention.

- **Galleries are the `{{< gallery >}}` shortcode**, migrated posts included:
  one filename per line, `| caption`, `| |` before differing alt text, plus
  optional `cols=` and `caption=`. The template derives the link to each
  image's full-size original from the thumbnail name. Don't reintroduce
  WordPress block markup.

- **`render-image.html` emits `width`/`height`, and only for rasters** — without
  them every image in a long post shoves the text below it down as it decodes.
  The check is on `.MediaType.SubType`, not `ResourceType`: Hugo reports an SVG
  as an image but `.Width` on one halts the build.

- **`render-link.html` resolves page-bundle resources**, the same way
  `render-image.html` does. Without it a link to a PDF or zip in the author's
  own folder resolved against the SITE ROOT while Hugo published it inside the
  bundle — **over a hundred internal links were dead this way**, unnoticed because
  `![](shot.png)` resolved and `[handout](handout.pdf)` did not.

- **Render hooks must redo the escaping Goldmark would have done.** Two live
  shapes: `render-codeblock.html` needs `htmlEscape .Inner | safeHTML`, or
  html/template escapes a second time and `->` reaches the reader as `-&gt;`
  (about a thousand posts); `render-link.html`/`render-image.html` need `htmlUnescape` on
  `.Destination`/`.Title`, or `?a=1&amp;b=2` becomes a param named `amp;b`
  (about a hundred posts). Check both when editing a hook.

