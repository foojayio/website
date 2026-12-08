# Accessibility and images

- **The site targets WCAG 2.2 AA, and `/accessibility/` is the public
  statement of where it actually is.** Not a legal deadline — foojay.io is very
  likely outside the European Accessibility Act's scope — but it is an
  Azul-branded property procurement asks about, and a Java-developer audience
  browses with a keyboard. Keep that page's "not there yet" list honest and
  **update it when a gap closes**.

  Seven things are load-bearing, each a measured failure before it was a rule:
  - **`--focus-ring` is its own token, and in light it is NOT `--brand-accent`**
    (2.02:1 on white, so the one cue a keyboard user navigates by was
    invisible). Dark keeps the accent at 8.57. **Never write `outline: none`.**
  - **A link in running text is UNDERLINED** (`.prose a`) — no blue foojay owns
    clears 3:1 against both the body text and the page. Write it as a bare
    `.prose a`, **never a chain of `:not()`s**: each adds its argument's
    specificity and beat every exclusion (every champion avatar kept theirs).
  - **Anything hidden off-screen must leave the TAB ORDER too.** `visibility`
    does it; descendants use **`inherit`, not `visible`**, or they climb back
    out of the fix.
  - **A thing that covers the page is a modal**: focus in, trapped, and
    returned. `nav.js` and `lightbox.js` do it by hand; `/calendar/`'s dialog
    gets it free from native `<dialog>`, which is the better route.
  - **A click handler on a non-focusable element is a mouse-only feature.**
    Where an image is inside a link, bind the LINK.
  - **Anything moving for more than five seconds needs a visible pause**
    (2.2.2). A hover/focus pause is not one — a pause a mouse movement undoes
    is not a pause, hence `stopped` in `promo-carousel.js`.
  - **A sideways-scrolling box needs `tabindex="0"`**, and a table wide enough
    to need one must be in a box at all, or the whole page scrolls sideways.

  **`Frontmatter.checkImageAltText` WARNS, it does not fail** — the one check
  that doesn't. Whether `![](x.png)` is wrong depends on whether the image
  carries meaning, which nothing there can see, and failing would block a
  first-time contributor over a judgement call whose predictable answer is
  `alt="image"` — worse than empty. `pr-check.yml` passes `--changed-since` so
  an author sees their own post, not the imported backlog.

### Images

- **Images have a per-file budget, and the deploy is why.** The built site once
  went **over GitHub Pages' hard 1 GB artifact limit**, and that warning lands
  on a run that otherwise goes **green**. Check the built size before assuming
  there is headroom. An image a PR adds or changes over 2 MB fails the PR check (4 MB for what is already there).

  **JPEG, not WebP, for large PNGs** — Frank's call; q85 saves most of what
  WebP does, either clears the limit, and JPEG is what nearly every other image
  already is. The hard limit is transparency: the files that genuinely use
  alpha stay PNG, which is not the same as *having* an alpha channel (many
  WordPress PNGs are RGBA with every pixel opaque). The `--png-min` floor is
  100 KB, and it is what makes the policy self-selecting — a flame graph was
  measured and DECLINED, because flat line art compresses better as PNG.

  Four lessons from `cleanup/images.py`, all of which cost real damage:
  1. **Finish each bundle before starting the next.** Rewriting references at
     the END let a mid-run commit capture converted files pointing at deleted
     `.gif`s — 4 broken images on the live site.
  2. **Never unlink a source unless the destination is verified on disk.** Two
     disagreeing thresholds lost two GIFs, recovered from git.
  3. **Encode to a temp path and rename.** A killed run left a 0-byte `.webp`
     that the "destination exists" guard then treated as real.
  4. **Do not verify an animation by exact frame count.** libwebp merges
     duplicate frames heavily; the floor is 20%, catching gross truncation only.

  **`rewrite_in_bundle` matches WHOLE FILENAMES.** A plain `str.replace`
  corrupted two posts: one bundle holds both `dummies.png` and
  `image-764x1024-dummies.png`, so converting the first rewrote the suffix of
  the second. **Audit every local image reference after any bulk image pass** —
  a reference to a file that is not there is invisible in a build log.

- **Every image a post references is stored locally, and an external one is
  named `<stem>-<8 hex of its URL>.<ext>`.** Hotlinking spends a stranger's
  bandwidth, leaks each reader's IP, and dies without telling us — many
  hotlinked images were already dead at import. The hash is not decoration:
  bundles reference an external URL whose basename is **already** a file in
  that bundle, so without it `Files.exists` short-circuits and the page
  silently shows a different picture. A foojay-hosted image keeps its bare
  basename.

  Four rules govern anything added by hand now:
  - **Lookup is by STEM, ignoring extension**, which finds a file later
    re-encoded and copes with external URLs that carry no extension.
  - **What came back has to BE an image.** A dead URL rarely 404s cleanly — it
    serves a login wall or placeholder with a 200, and writing that as
    `foo.png` turns a visibly broken image into one that *looks* localised.
  - **WordPress's emoji images are restored to the CHARACTER**, since the alt
    text is the character itself.
  - **A GitHub Actions `badge.svg` stays hotlinked** (5 in `content/`) — it
    reports whether a build passes *now*. That is the whole exclusion list.

  **Shrink BEFORE the file enters the repo**: nothing rewrites git history, so
  a full-size blob downloaded into `content/` is there for ever.

- **A body `<h1>` is the author's heading.** A bare `h1` in the scraper's noise
  selector, meant to drop the repeated title, removed **hundreds of headings
  across over a hundred posts** — and the text under a deleted heading stays, so articles silently
  read as one slab with nothing downstream able to tell. Only an h1 repeating
  the TITLE is removed; the rest are demoted to h2, since `title:` is already
  the page's h1.

