# Project context for Claude and other LLM coding tools

foojay.io is a static Hugo site, built from this repo and deployed to GitHub
Pages behind Cloudflare. It replaced the WordPress site at **cutover on
2026-09-22**. If you're picking this up fresh, read this before making changes.

`REDIRECTS.md` documents the live Cloudflare redirect rules that carry old
URLs to their Hugo equivalents.

## The goal that outranks the others

**Publishing a post has to stay effortless for the author.** Contributors send
posts as pull requests (see `CONTRIBUTING.md`); most of them write Java, not
Hugo, and they should be able to open a file, write Markdown, and be done.
Every flag, frontmatter key, naming rule or manual step is a tax on that, and a
thing an author can get wrong or forget.

So **validate every change against this**, and prefer, in order:

1. **Derive it.** If the build can work it out from the content, it must —
   don't ask the author. The layout detects code blocks in the rendered page
   instead of reading an `enlighterjs:` flag; sponsor article counts and
   "Topics covered" are computed from `authors:` rather than stored.
2. **Default it.** If it can't be derived, pick the right default and let the
   rare case override.
3. **Ask for it.** Only when the answer genuinely lives in the author's head
   (`title`, `related_posts`, a sponsor's `authors:` list).

A flag that is always set to the same value is not configuration, it's a
chore — delete it. When a knob does have to exist, `validate/Frontmatter.java`
should catch a mistake at PR time rather than letting it fail silently.

## Hard requirement: don't overload comments

A comment earns its place by saying what the code cannot. Keep new ones short:

- **Say WHY, not what** — the code already says what it does.
- **Three or four lines is the ceiling**, and one is usually enough. Only a
  genuinely subtle trap earns more.
- **Say it once.** If something is already explained elsewhere, point at it
  rather than repeating it.
- **No narrating the diff**, and no history of what the code used to do.

This applies to every language here: Go templates, CSS, JS, Java, frontmatter.
Plenty of existing comments are longer than this allows — shorten them when you
touch them, and don't take them as the model for new ones.

## What exists

- **Hugo skeleton**: `hugo.toml`, `themes/foojay/` (layouts +
  `static/css/style.css`), and `template/` (starter files for article, page,
  author, board member, ad and event, plus the category list — see
  `template/README.md`). There is deliberately **no `archetypes/`**: nothing
  runs `hugo new`, and two sets of starter files drifted — the post archetype
  wrote a singular `author:` against author *files* where posts take an
  `authors:` list of author *folders*. Add starter files to `template/`.

- **`scripts/` is grouped by lifetime, not by verb** — `fetch/` (external data,
  runs in CI) and `validate/` (PR-time checks). A script is named for **what it
  produces**, the folder supplying the verb (`fetch/Jugs.java`, not
  `FetchJugs.java`). All run from the repo root — they resolve `content/` and
  `data/` against the working directory. `scripts/README.md` is the index.

  `transfer/`, `cleanup/` and the `shared/` converter they both called were
  deleted at cutover. Where a convention in `docs/agents/` names `HtmlToMarkdown`,
  `Posts.java` or `cleanup/images.py`, that is one of them: they are named
  because they explain the shape of what is in `content/`, not because there is
  a file to open. Read one out of git history if you need it.

- **`content/` came out of a scraper, not a database export.** The deleted
  `transfer/` scripts read the live foojay.io site (no WP admin or DB access)
  and wrote the Markdown in the repo today. When something in `content/` looks
  odd, the answer is usually "this is what the WordPress page rendered".

### Data fetchers, hand-run scripts and generated data

See `scripts/fetch/AGENTS.md`. All fetchers run daily from
`sync-external-content.yml`, commit their result, then dispatch a deploy.
**Never hand-edit a generated file under `data/`.**

### Validators

See `scripts/validate/AGENTS.md` (`Frontmatter.java`, `BuiltSite.java`) and
`tests/e2e/AGENTS.md` (the browser half of the deploy gate).

- **Posts are contributed via PR** (see `CONTRIBUTING.md`); the repo is public.
- **Templates, layouts and JS**: see `themes/foojay/AGENTS.md`.

## Detailed conventions — read the file before touching its area

Each is a set of hard-won rules; the root file stays short so it fits tooling
with a size limit on `AGENTS.md`.

| Working on | Read |
|---|---|
| `content/` files, URLs, aliases, canonicals, code blocks, mermaid, AsciiDoc, JDoodle, tables, headings, galleries, render hooks | `docs/agents/content-storage.md` |
| Images, image budget, accessibility (WCAG) | `docs/agents/accessibility-images.md` |
| Calendar, scheduling posts, series, sponsors, featured authors, JUGs, pedia, board, ads, read counter, analytics | `docs/agents/sections.md` |
| `.github/workflows/`, deploy, branch protection, `main` pushes | `docs/agents/workflows.md` |
| Read-counter Worker, Slack announcements | `docs/agents/operations.md` |
| What is still open | `docs/agents/known-gaps.md` |
