import { test, expect, expectClean, PAGES } from './fixtures.mjs';

/**
 * The parts of the site that only exist after JavaScript runs. Every one of
 * these fails SILENTLY when it breaks -- the page still returns 200, still has
 * its content, and simply stops doing the thing. That is precisely the class of
 * bug neither BuiltSite.java nor a human skimming a diff will catch.
 */

test('code blocks are highlighted', async ({ page }) => {
  test.skip(!PAGES.code, 'no post in this build has a code block');
  await page.goto(PAGES.code);

  // The stored form is a Markdown fence; render-codeblock.html turns it back
  // into the element the vendored EnlighterJS initialiser looks for, and
  // baseof.html loads the highlighter only when the page has one.
  await expect(page.locator('.prose pre.EnlighterJSRAW').first()).toBeAttached();
  await expect(page.locator('.enlighter, [class*="enlighter"]').first())
    .toBeVisible({ timeout: 10_000 });
  expectClean(page);
});

test('the gallery lightbox opens, steps and closes', async ({ page }) => {
  test.skip(!PAGES.gallery, 'no post in this build has a gallery');
  await page.goto(PAGES.gallery);

  const images = page.locator('.prose .gallery img');
  expect(await images.count(), 'the gallery shortcode should render images').toBeGreaterThan(0);

  // Gallery images are loading="lazy" and below the fold, so until one is
  // scrolled to it has no box at all -- and an element with no box never
  // becomes clickable. Scroll, then wait for the decode, then click: which is
  // also the order a reader does it in.
  const first = images.first();
  await first.evaluate((img) => img.scrollIntoView({ block: 'center' }));
  await expect.poll(() => first.evaluate((img) => img.complete && img.naturalWidth > 0),
    { timeout: 15_000 }).toBe(true);

  await first.click();
  const overlay = page.locator('.lightbox.is-open, .lightbox__img');
  await expect(overlay.first()).toBeVisible({ timeout: 10_000 });

  await page.keyboard.press('Escape');
  await expect(page.locator('.lightbox.is-open')).toHaveCount(0);
  expectClean(page);
});

/**
 * The maps run for real here, and they only can because Leaflet and
 * markercluster are VENDORED (themes/foojay/static/vendor/, see
 * partials/cluster-map.html). While they came from unpkg.com these two tests
 * and the tile exclusion below could do nothing but skip -- nothing in this
 * suite may reach the network (see fixtures.mjs) -- so the assertion that
 * mattered, that grouping 90 JUGs or 422 champions actually produces markers,
 * had never once run.
 *
 * That skip was evidence of a live fault, not a gap in the tests:
 * cluster-map.js guards on `!window.L` and returns, so with the library
 * unreachable the map silently disappeared and the page still rendered clean --
 * no error, no message, a gap where the map was. Only the tiles are third-party
 * now, and a tile that does not load leaves a working map over an empty ground.
 */
for (const kind of ['jugs', 'champions', 'conferences']) {
  test(`the ${kind} map is wired to real points`, async ({ page }) => {
    test.skip(!PAGES[kind], `no ${kind} page`);
    await page.goto(PAGES[kind]);

    const wiring = await page.evaluate(() => ({
      builder: typeof window.foojayClusterMap,
      host: !!document.querySelector('.cluster-map, [id$="-map"], #map'),
      leaflet: typeof window.L,
    }));
    expect(wiring.builder, 'static/js/cluster-map.js should have loaded').toBe('function');
    expect(wiring.host, 'the map needs an element to render into').toBe(true);
    // Same-origin now, so its absence is a broken path in this repo rather
    // than someone else's CDN having a bad afternoon -- fail, never skip.
    expect(wiring.leaflet, 'vendored Leaflet should have loaded').toBe('object');

    // One marker per PLACE, with the item count baked into the badge. Zero
    // markers is what a bad coordinate field or a failed grouping looks like.
    await expect(page.locator('.leaflet-container')).toBeVisible({ timeout: 15_000 });
    await expect
      .poll(() => page.locator('.leaflet-marker-icon').count(), { timeout: 15_000 })
      // Conferences cluster hard in Europe, so far fewer markers than the other two.
      .toBeGreaterThan(kind === 'conferences' ? 1 : 5);
    expectClean(page);
  });
}

test('the champions table is not treated as a gallery', async ({ page }) => {
  test.skip(!PAGES.champions, 'no champions page');
  await page.goto(PAGES.champions);
  await expect(page.locator('.champions-table').first()).toBeVisible();

  // The table sits inside .prose, so all 422 avatars were once picked up as
  // content images -- a 36px face opening full-screen, and a next/prev sequence
  // 422 faces long. With nothing enlargeable on the page the lightbox must not
  // build itself at all.
  await expect(page.locator('.lightbox')).toHaveCount(0);
});

test('map tiles are not treated as content images', async ({ page }) => {
  test.skip(!PAGES.jugs, 'no jugs page');
  await page.goto(PAGES.jugs);
  await expect(page.locator('.leaflet-container')).toBeVisible({ timeout: 15_000 });

  const hijacked = await page.evaluate(() => Array.from(document.querySelectorAll('.leaflet-container img'))
    .filter((img) => getComputedStyle(img).cursor === 'zoom-in').length);
  expect(hijacked, 'a map tile should pan the map, not open a lightbox').toBe(0);
});

test('the sitemap tables sort and filter', async ({ page }) => {
  test.skip(!PAGES.sitemap, 'no sitemap page');
  await page.goto(PAGES.sitemap);

  const table = page.locator('table[data-sortable]').first();
  await expect(table).toBeVisible();

  // The HTML arrives sorted and the script only adds the controls, so without
  // JavaScript there is no dead button -- which means their PRESENCE is the
  // evidence the script ran.
  const sortButton = table.locator('thead button').first();
  await expect(sortButton).toBeVisible({ timeout: 10_000 });

  const firstCell = () => table.locator('tbody tr:visible td').first().innerText();
  const before = await firstCell();
  await sortButton.click();
  await expect.poll(firstCell, { timeout: 10_000 }).not.toBe(before);

  // The filter is bound to a specific table by id, so pair it with the table
  // under test rather than grabbing whichever box happens to be first.
  const tableId = await table.getAttribute('id');
  const filter = page.locator(`input[data-filter-for="${tableId}"]`);
  test.skip(!(await filter.count()), 'this table has no filter box');
  await expect(filter).toBeVisible({ timeout: 10_000 });
  const rows = () => table.locator('tbody tr:visible').count();
  const all = await rows();
  await filter.fill('zzqqxwv');
  await expect.poll(rows, { timeout: 10_000 }).toBe(0);
  await filter.fill('');
  await expect.poll(rows, { timeout: 10_000 }).toBe(all);
  expectClean(page);
});

test('mermaid diagrams render to SVG, and follow the theme', async ({ page }) => {
  // EVERY page with a diagram, because a fence reaches <pre class=mermaid> by
  // two routes -- Goldmark's codeblock hook for Markdown, article-html.html's
  // rewrite for AsciiDoc -- and they have to agree. Skips only if the build
  // genuinely has none.
  const pages = PAGES.mermaidAll ?? [];
  test.skip(!pages.length, 'no published page has a mermaid diagram');
  // One test visits every page, so its budget must grow with each new diagram post.
  test.setTimeout(10_000 + pages.length * 15_000);

  for (const url of pages) {
    await page.goto(url);
    const diagram = page.locator('pre.mermaid').first();
    // A diagram inside a collapsed <details> is hidden until a reader opens it.
    await diagram.evaluate((el) => {
      for (let d = el.closest('details'); d; d = d.parentElement.closest('details')) d.open = true;
    });
    await expect(diagram.locator('svg'), url).toBeVisible({ timeout: 15_000 });
    await expect(diagram, url).toHaveAttribute('data-processed', /.+/);
    // The source is stashed before rendering precisely so a theme flip can
    // re-render; without it a reader switching to dark keeps a white diagram.
    await expect(diagram, url).toHaveAttribute('data-mermaid-source', /.+/);
    expectClean(page);
  }
});

test('the read counter is wired, and counts nothing from here', async ({ page }) => {
  await page.goto(PAGES.code || 'today/');
  await page.waitForLoadState('networkidle');

  // views-beacon.html renders nothing unless [params.views] endpoint is set, so
  // a build without it legitimately sends none.
  const beacons = page.stubbed.filter((url) => /\/api\/views/.test(url));
  test.skip(!beacons.length, 'this build has no view counter configured');

  // Every one of them was answered locally. That it appears in `stubbed` at all
  // is the proof it never reached the network -- and DNS is switched off for
  // anything but localhost besides (see playwright.config.mjs), so a deploy
  // cannot add reads to the numbers printed on the site.
  for (const url of beacons) {
    expect(url.startsWith('http://127.0.0.1:'), `${url} left the runner`).toBe(false);
  }
});

/**
 * THE CALENDAR GRID HAS NO PAST, and the grid is the half of /calendar/ that
 * only exists once JavaScript runs -- so this is the only place that rule can
 * be checked at all. Nothing on the calendar starts before today (the JUG fetch
 * drops a meetup a day after it runs, a data/events/ entry the day after it
 * ends), which is why the month arrows stop at the current month and the
 * current month opens on today's week rather than on the 1st. Both failures are
 * silent in the way this file exists for: the page still returns 200, still
 * lists every event in the agenda, and simply wastes three blank rows or pages
 * backwards for ever.
 */
test('the calendar grid opens on today and will not page into the past', async ({ page }) => {
  test.skip(!PAGES.calendar, 'no calendar page');
  await page.goto(PAGES.calendar);

  // The toolbar is `hidden` in the markup and the script switches it on, so its
  // visibility IS the evidence the grid was built -- there is no dead button to
  // find if the script never ran.
  const toolbar = page.locator('[data-cal-toolbar]');
  await expect(toolbar).toBeVisible({ timeout: 10_000 });
  await expect(page.locator('[data-cal-grid] .cal-table')).toBeVisible();

  // Desktop opens on the grid; a phone-width viewport opens on the agenda and
  // this test would be asserting about a hidden table.
  await expect(page.locator('[data-cal-view="grid"]')).toHaveAttribute('aria-pressed', 'true');

  const label = page.locator('[data-cal-label]');
  const { thisMonth, home } = await page.evaluate(() => {
    const t = new Date();
    const fmt = (d) => d.toLocaleDateString('en-GB', { month: 'long', year: 'numeric' });
    // The grid opens on the NEXT month when today's week holds this one's last day.
    const weekEnd = new Date(t.getFullYear(), t.getMonth(), t.getDate() + 6 - ((t.getDay() + 6) % 7));
    const last = new Date(t.getFullYear(), t.getMonth() + 1, 0);
    return {
      thisMonth: fmt(t),
      home: fmt(new Date(t.getFullYear(), t.getMonth() + (weekEnd >= last ? 1 : 0), 1)),
    };
  });
  await expect(label).toHaveText(home);
  if (home !== thisMonth) {
    await expect(page.locator('[data-cal-prev]')).toBeEnabled();
    await page.locator('[data-cal-prev]').click();
    await expect(label).toHaveText(thisMonth);
  }

  // Today is in the FIRST row. Whole weeks that are over are not rendered; the
  // few days before today in the week it starts on are, because the columns are
  // weekdays and a row cannot begin mid-week -- so they are marked past, and
  // there can never be seven of them.
  await expect(page.locator('.cal-table tbody tr').first().locator('.cal-cell.is-today'))
    .toHaveCount(1);
  expect(await page.locator('.cal-cell.is-past').count(),
    'a whole past week should not be rendered').toBeLessThan(7);

  // Backwards from the current month goes nowhere, and says so rather than
  // absorbing the click.
  const prev = page.locator('[data-cal-prev]');
  const next = page.locator('[data-cal-next]');
  await expect(prev).toBeDisabled();
  await expect(next).toBeEnabled();

  // Forward still works, and once forward the arrow comes back -- a limit, not
  // a dead button.
  await next.click();
  await expect(label).not.toHaveText(thisMonth);
  await expect(prev).toBeEnabled();
  // A future month is drawn IN FULL, from the 1st: the limit is today, not a
  // rule about where a grid starts. Counted as "every cell belonging to the
  // month on show", which is the whole month exactly when none of it was
  // trimmed. (Cells before today can still appear in a NEXT month's grid --
  // page forward on the 30th and the row holding the 1st reaches back into this
  // one -- so an is-past count of zero is not the thing to assert here.)
  const shown = await page.evaluate(() => {
    const [month, year] = document.querySelector('[data-cal-label]').textContent.trim().split(' ');
    const m = new Date(`${month} 1, ${year}`).getMonth();
    return {
      cells: document.querySelectorAll('.cal-cell:not(.is-outside)').length,
      days: new Date(Number(year), m + 1, 0).getDate(),
    };
  });
  expect(shown.cells, 'a future month should be drawn in full').toBe(shown.days);

  await prev.click();
  await expect(label).toHaveText(thisMonth);
  await expect(prev).toBeDisabled();

  expectClean(page);
});
