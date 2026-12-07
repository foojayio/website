///usr/bin/env jbang "$0" "$@" ; exit $?
//DEPS org.yaml:snakeyaml:2.2
// 21, NOT 17: checkTitleEmoji's TITLE_EMOJI uses \p{IsExtended_Pictographic},
// and Java's Unicode emoji properties (that one and the \p{IsEmoji} the comment
// there rejects) only arrived in JDK 21. On 17 the pattern does not fail where it
// is used -- it throws PatternSyntaxException from the static initialiser, so the
// WHOLE check dies before running a single rule. jbang honours this line, so a 17
// here provisions exactly the JDK that cannot compile the pattern; that is what
// red-flagged PR #59, on a script that had been passing locally on 26 all along.
// Verified both ways: `jbang --java 17` reproduces the crash, `--java 21` passes.
//JAVA 21+

import org.yaml.snakeyaml.Yaml;

import javax.imageio.ImageIO;

import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Lightweight PR-time content check, run by .github/workflows/pr-check.yml.
 * GitHub Pages has no built-in preview deploys, so this is the fast-feedback
 * substitute: catches missing required frontmatter fields and dangling
 * related_posts references before merge, without needing a rendered preview.
 *
 * Usage: jbang scripts/validate/Frontmatter.java
 * Exits non-zero (failing the PR check) if any problems are found.
 */
public class Frontmatter {

    /** A clean URL slug: lowercase letters/digits, separated by single dashes or
     *  underscores. Flags emoji, spaces, uppercase, etc. */
    static final Pattern SLUG_FMT = Pattern.compile("[a-z0-9]+(?:[-_][a-z0-9]+)*");

    public static void main(String[] args) throws IOException {
        List<String> problems = new ArrayList<>();

        // Posts are leaf bundles: content/posts/<y>/<m>/<d>/<slug>/index.md. The URL
        // slug is the bundle FOLDER name (permalink :slugorcontentbasename), so
        // that's what we key on -- for duplicate detection (two posts with the same
        // slug collide on /today/<slug>/), for a clean-slug check, and to verify any
        // `slug:` frontmatter matches the folder.
        Path postsDir = Path.of("content/posts");
        Map<String, List<Path>> slugDirs = new TreeMap<>();
        if (Files.isDirectory(postsDir)) {
            List<Path> indexes;
            try (Stream<Path> files = Files.walk(postsDir)) {
                indexes = files.filter(Frontmatter::isIndexFile).toList();
            }
            for (Path idx : indexes) {
                String slug = idx.getParent().getFileName().toString();
                slugDirs.computeIfAbsent(slug, k -> new ArrayList<>()).add(idx);
                if (!SLUG_FMT.matcher(slug).matches()) {
                    problems.add(idx + ": folder name '" + slug + "' is not a clean URL slug"
                            + " (lowercase letters, digits, dashes and underscores only)");
                }
                Map<String, Object> fm = readFrontmatter(idx);
                Object s = fm == null ? null : fm.get("slug");
                if (s != null && !s.toString().isBlank() && !s.toString().equals(slug)) {
                    problems.add(idx + ": frontmatter slug '" + s + "' does not match folder name '" + slug + "'");
                }
            }
        }
        slugDirs.forEach((slug, paths) -> {
            if (paths.size() > 1) problems.add("duplicate post slug '" + slug + "' in: " + paths);
        });
        Set<String> postSlugs = slugDirs.keySet();

        Set<String> authorSlugs = authorSlugs();

        problems.addAll(checkDir(Path.of("content/posts"), List.of("title", "description", "authors")));
        problems.addAll(checkDir(Path.of("content/authors"), List.of("title")));
        problems.addAll(checkDir(Path.of("content/pages"), List.of("title", "url")));
        problems.addAll(checkDir(Path.of("content/sponsors"), List.of("title", "tier")));
        problems.addAll(checkTitleEmoji(postsDir));
        problems.addAll(checkRelatedPosts(postsDir, postSlugs));

        // Resolved up here, not with the warnings below, because checkDrafts
        // needs it too -- see the scoping note in its javadoc.
        Set<Path> touched = changedFiles(args);
        problems.addAll(checkDrafts(Path.of("draft"), postSlugs, authorSlugs, touched));
        problems.addAll(checkSponsorAuthors(Path.of("content/sponsors"), authorSlugs));
        problems.addAll(checkBoardMembers(Path.of("content/pages/board")));
        problems.addAll(checkSeriesWeights(Path.of("content/pages")));
        problems.addAll(checkSelfAliases(Path.of("content")));
        problems.addAll(checkPostDates(postsDir));
        problems.addAll(checkFeaturedAuthors(Path.of("data/featured-authors.yaml"), authorSlugs));
        problems.addAll(checkEvents(Path.of("data/events")));
        problems.addAll(checkAds(Path.of("content/ads")));
        problems.addAll(checkJugProfiles(Path.of("content/jug-profiles"), Path.of("data/jugs.yaml"), authorSlugs));
        problems.addAll(checkImageWeight(Path.of("content"), touched));
        problems.addAll(checkHeroImageStill(Path.of("content")));
        problems.addAll(checkHeroWeight(Path.of("content/posts")));
        problems.addAll(checkBundleWeight(Path.of("content/posts")));
        problems.addAll(checkRawHtml(Path.of("content")));
        problems.addAll(checkRawHtml(Path.of("draft")));

        // WARNINGS, which never fail the check -- see reportWarnings below for
        // why image descriptions are on this side of the line and everything
        // above it is not.
        List<String> embeds = new ArrayList<>();
        embeds.addAll(checkEmbeds(Path.of("content"), touched));
        embeds.addAll(checkEmbeds(Path.of("draft"), touched));
        reportWarnings(embeds, touched, "embed warning(s)",
                "An <iframe> gives another site a frame of foojay.io, so it is worth a glance at the"
                        + " host even when it is routine. Video and slide embeds from a host we already"
                        + " use are normal; anything else deserves a question in review.");

        List<String> warnings = new ArrayList<>();
        warnings.addAll(checkImageAltText(Path.of("content"), touched));
        warnings.addAll(checkImageAltText(Path.of("draft"), touched));
        reportWarnings(warnings, touched, "accessibility warning(s)",
                "An image with no description is skipped by a screen reader, so a reader"
                        + " who cannot see it is told nothing at all. Add one where the image carries"
                        + " meaning; leave it empty where the image is decoration and the text beside it"
                        + " already says everything. See /accessibility/ for the standard the site aims at.");
        reportAltTextBacklog(Path.of("content"));

        if (problems.isEmpty()) {
            System.out.println("Frontmatter check passed.");
            return;
        }

        System.err.println(problems.size() + " problem(s) found:");
        for (String p : problems) System.err.println(" - " + p);
        for (String p : problems) annotate("error", p);
        System.exit(1);
    }

    /* ---------------------------------------------------------------------
       Warnings
       ---------------------------------------------------------------------

       A WARNING IS A DIFFERENT CLAIM FROM A PROBLEM, and the difference is
       whether a machine can be sure. Everything in `problems` above is
       decidable: a required field is present or it is not, a related_posts slug
       resolves or it does not, two pages claim the same weight or they do not.
       A missing image description is not: `![](chart.png)` is WRONG for a chart
       and RIGHT for a divider, and nothing here can tell those apart by looking
       at the file.

       Failing on it would therefore do the one thing this repo's contribution
       goal cannot afford -- block a first-time author's pull request over a
       judgement call the check cannot make -- and the predictable response is a
       description typed to get the build green ("image", "screenshot"), which is
       worse for a screen-reader user than nothing at all, because a bad alt
       cannot be skipped the way an empty one can.

       So it reports, and a human decides. */
    /* Each KIND of warning is reported separately, with its own cap and its own
       explanation. They shared one list at first, and the embed warnings were
       invisible: an unscoped run prints 25 lines, ~951 image warnings sort
       ahead of them, and a security-relevant line that never reaches the
       terminal is not a warning. Whichever list is longer must not be able to
       bury the other. */
    static void reportWarnings(List<String> warnings, Set<Path> touched, String label, String footer) {
        if (warnings.isEmpty()) return;

        // Unscoped runs see the whole archive (~3000 images imported from
        // WordPress with no description), which is a backlog and not this PR's
        // doing -- so it is summarised rather than printed. A scoped run prints
        // everything it found, because all of it is the author's own work.
        int shown = touched != null ? warnings.size() : Math.min(warnings.size(), 25);

        System.out.println();
        System.out.println(warnings.size() + " " + label + " -- these do NOT fail the check:");
        for (int i = 0; i < shown; i++) System.out.println(" ~ " + warnings.get(i));
        for (String w : warnings) annotate("warning", w);
        if (shown < warnings.size()) {
            System.out.println(" ~ ... and " + (warnings.size() - shown) + " more across the archive."
                    + " Run with --changed-since <ref> to see only what this branch touched.");
        }
        System.out.println("   " + footer);
        System.out.println();
    }

    /**
     * The markdown files this branch actually touches, or null when the run is
     * not scoped -- in which case every check below looks at everything.
     *
     * `--changed-since <ref>` is what .github/workflows/pr-check.yml passes, so
     * a contributor's warnings are about their own post and not about 2000
     * imported ones. Deliberately soft: a repo with no git, a ref that does not
     * exist on a shallow clone, or git missing entirely all fall back to the
     * unscoped run rather than failing -- a warning system that can break the
     * check it is attached to has the priority backwards.
     */
    static Set<Path> changedFiles(String[] args) {
        String ref = null;
        for (int i = 0; i < args.length - 1; i++) {
            if (args[i].equals("--changed-since")) ref = args[i + 1];
        }
        if (ref == null) return null;
        try {
            Process git = new ProcessBuilder("git", "diff", "--name-only", ref + "...HEAD")
                    .redirectErrorStream(false).start();
            Set<Path> out = new HashSet<>();
            try (Scanner sc = new Scanner(git.getInputStream())) {
                while (sc.hasNextLine()) {
                    String line = sc.nextLine().trim();
                    if (!line.isEmpty()) out.add(Path.of(line));
                }
            }
            if (!git.waitFor(30, java.util.concurrent.TimeUnit.SECONDS) || git.exitValue() != 0) {
                System.out.println("(could not diff against '" + ref + "'; checking the whole tree)");
                return null;
            }
            return out;
        } catch (Exception e) {
            System.out.println("(git unavailable; checking the whole tree)");
            return null;
        }
    }

    static List<String> checkDir(Path dir, List<String> requiredFields) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(dir)) return problems;

        try (Stream<Path> files = Files.walk(dir)) {
            for (Path file : files.filter(Frontmatter::isContentFile).toList()) {
                // Skip only the SECTION's own _index.md, not every _index.md in the
                // tree. Author and sponsor profiles are branch bundles now
                // (content/authors/<slug>/_index.md -- .Paginate refuses a page kind),
                // so a blanket skip on the filename silently stopped checking all 344
                // author profiles and all 7 sponsors for their required fields.
                if (file.equals(dir.resolve("_index.md"))) continue;
                if (isPageResource(file)) continue;
                Map<String, Object> fm = readFrontmatter(file);
                if (fm == null) {
                    problems.add(file + ": no frontmatter block found");
                    continue;
                }
                problems.addAll(checkRequired(file, fm, requiredFields));
            }
        }
        return problems;
    }

    /**
     * A .md file that is a page RESOURCE rather than a page: it sits in a leaf
     * bundle next to that bundle's index.md. Hugo hands those to the layout
     * through .Resources and never publishes a URL for them, so they carry no
     * frontmatter and none of the rules below apply.
     *
     * Written as "is there an index.md beside it" rather than as a list of
     * filenames, so the next one costs nothing. Today it is the podcast
     * transcripts (scripts/fetch/PodcastTranscripts.java, 99 of them), which
     * without this were 99 failures reading "no frontmatter block found" --
     * a check failing on a file that is not the kind of thing it checks.
     */
    static boolean isPageResource(Path file) {
        if (isAnyIndexFile(file)) return false;
        Path parent = file.getParent();
        if (parent == null) return false;
        // Either shape of bundle: a transcript sitting beside an AsciiDoc
        // article is as much a page resource as one beside a Markdown article.
        return Files.exists(parent.resolve("index.md"))
                || Files.exists(parent.resolve("index.adoc"));
    }

    /**
     * The required-field rule itself, split out so the draft check below applies
     * exactly the same one -- a draft becomes a post by being moved, so anything
     * the two disagree about is a rule that only bites AFTER the contributor has
     * gone.
     *
     * An empty list counts as missing: `authors: []` and `categories: []` are
     * what a half-filled template looks like, and both render as silently
     * missing rather than as an error.
     */
    static List<String> checkRequired(Path file, Map<String, Object> fm, List<String> requiredFields) {
        List<String> problems = new ArrayList<>();
        for (String field : requiredFields) {
            Object v = fm.get(field);
            boolean empty = v == null
                    || (v instanceof String s && s.isBlank())
                    || (v instanceof List<?> l && l.isEmpty());
            if (empty) problems.add(file + ": missing/empty required field '" + field + "'");
        }
        return problems;
    }

    /**
     * Leftover template text. `template/post.md` ships these exact strings, so
     * a copy that still carries one is a template the author started from and
     * did not finish -- worth naming as such rather than reporting the field as
     * present, which it technically is.
     */
    static final Map<String, String> PLACEHOLDERS = Map.of(
            "title", "Your Article Title Here",
            "description", "A short, one- or two-sentence summary of the article.",
            "authors", "your-author-slug");

    /**
     * A contributor's submission, which lands in draft/<slug>/index.md.
     *
     * This is the one place the PR check was blind, and the worst place to be
     * blind: `draft/` sits OUTSIDE `content/` on purpose (drafts must not
     * publish themselves), which means the `hugo --gc --minify` step in
     * pr-check.yml never reads a draft at all -- so before this, a submission
     * could be missing every required field, name an author who doesn't exist
     * and collide with a published URL, and the PR would go green. The one PR
     * most likely to be wrong is a first-time contributor's, and it was the
     * only one nothing checked.
     *
     * The rules are deliberately the SAME ones a published post is held to
     * (checkRequired, SLUG_FMT, the `slug:`-matches-folder rule, TITLE_EMOJI,
     * related_posts), because publishing is nothing more than a maintainer
     * moving the folder into content/posts/<y>/<m>/<d>/ -- a rule that applies
     * only after the move is one that fails when the author is no longer around
     * to fix it. Required fields are the four `template/post.md` marks
     * "Required", all of which hold across every one of the published posts.
     *
     * Two checks go beyond what content/posts gets, because both are silent
     * failures a contributor cannot see and a maintainer would have to know to
     * look for: an `authors:` slug with no author bundle (the post renders, but
     * it never appears on the author's profile and the byline links nowhere),
     * and a hero `image:` naming a file that isn't in the folder (a remote URL
     * is left alone -- 76 published posts legitimately use one).
     *
     * SCOPED TO WHAT THE BRANCH TOUCHES, and this is the one hard check that
     * is. Every other check here guards content/, which PUBLISHES -- a broken
     * page there is broken on the site, so whose PR introduced it is beside
     * the point. draft/ is a staging area that Hugo never reads, and a
     * submission legitimately sits in it half-finished: an article waiting on
     * its author's profile, a profile waiting on its article. Checking every
     * draft on every PR made one unfinished submission fail everybody else's
     * unrelated work, which is a check that costs more than it catches.
     *
     * A draft is still held to every rule the moment its own PR touches it --
     * which is the PR that can fix it, and the last one before a maintainer
     * moves the folder into content/posts/. An unscoped run (no
     * `--changed-since`, i.e. any local run) still checks all of them.
     */
    static List<String> checkDrafts(Path draftDir, Set<String> postSlugs, Set<String> authorSlugs,
            Set<Path> touched) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(draftDir)) return problems;

        // A submission is a FOLDER, because the folder name is the URL slug and
        // the images sit next to the index.md. Copying template/post.md straight
        // to draft/my-article.md is the obvious near-miss, and it would other-
        // wise be skipped by every check below rather than reported.
        try (Stream<Path> loose = Files.list(draftDir)) {
            for (Path file : loose.filter(Files::isRegularFile).sorted().toList()) {
                String name = file.getFileName().toString();
                if (!name.endsWith(".md") || name.equals("README.md")) continue;
                if (untouched(touched, file)) continue;
                problems.add(file + ": a submission is a folder, not a loose file"
                        + " -- move it to draft/" + stripExt(name) + "/index.md"
                        + " (the folder name becomes the URL slug)");
            }
        }

        List<Path> bundles;
        try (Stream<Path> dirs = Files.list(draftDir)) {
            bundles = dirs.filter(Files::isDirectory).sorted().toList();
        }

        Set<String> draftSlugs = new TreeSet<>();
        for (Path dir : bundles) draftSlugs.add(dir.getFileName().toString());
        Set<String> knownSlugs = new TreeSet<>(postSlugs);
        knownSlugs.addAll(draftSlugs);

        int skipped = 0;
        for (Path dir : bundles) {
            if (untouched(touched, dir)) { skipped++; continue; }
            String slug = dir.getFileName().toString();
            // Resolved in one expression rather than reassigned: `index` is
            // captured by the PLACEHOLDERS lambda below, which needs it
            // effectively final.
            Path markdown = dir.resolve("index.md");
            Path index = Files.isRegularFile(markdown) ? markdown : dir.resolve("index.adoc");
            if (!Files.isRegularFile(index)) {
                problems.add(dir + ": no index.md or index.adoc (the article itself"
                        + " goes in draft/" + slug + "/index.md -- or index.adoc if you"
                        + " write AsciiDoc -- with images alongside it)");
                continue;
            }
            if (!SLUG_FMT.matcher(slug).matches()) {
                problems.add(index + ": folder name '" + slug + "' is not a clean URL slug"
                        + " (lowercase letters, digits, dashes and underscores only)");
            }
            // The folder name is the URL, so a draft sharing a slug with a
            // published post collides on /today/<slug>/ the moment it is moved.
            if (postSlugs.contains(slug)) {
                problems.add(index + ": slug '" + slug + "' is already used by a published post"
                        + " -- both would claim /today/" + slug + "/");
            }

            Map<String, Object> fm = readFrontmatter(index);
            if (fm == null) {
                problems.add(index + ": no frontmatter block found"
                        + " (start from template/post.md)");
                continue;
            }

            problems.addAll(checkRequired(index, fm,
                    List.of("title", "description", "authors", "image", "categories")));

            Object declared = fm.get("slug");
            if (declared != null && !declared.toString().isBlank()
                    && !declared.toString().equals(slug)) {
                problems.add(index + ": frontmatter slug '" + declared
                        + "' does not match folder name '" + slug + "'");
            }

            if (fm.get("title") instanceof String title) {
                Matcher m = TITLE_EMOJI.matcher(title);
                if (m.find()) {
                    problems.add(index + ": title contains emoji (" + m.group()
                            + ") -- titles are used as cards, RSS items and link previews;"
                            + " put it in the body instead: \"" + title + "\"");
                }
            }

            PLACEHOLDERS.forEach((field, placeholder) -> {
                Object v = fm.get(field);
                boolean unchanged = v instanceof List<?> list
                        ? list.stream().anyMatch(e -> placeholder.equals(String.valueOf(e)))
                        : placeholder.equals(String.valueOf(v));
                if (unchanged) {
                    problems.add(index + ": '" + field + "' still holds the template placeholder"
                            + " (\"" + placeholder + "\")");
                }
            });

            if (fm.get("authors") instanceof List<?> list) {
                for (Object author : list) {
                    if (author == null) continue;
                    String a = author.toString();
                    if (a.equals(PLACEHOLDERS.get("authors")) || authorSlugs.contains(a)) continue;
                    problems.add(index + ": authors references unknown author slug '" + a
                            + "' -- add content/authors/" + a + "/_index.md"
                            + " in this same PR (start from template/author.md)");
                }
            }

            if (fm.get("related_posts") instanceof List<?> list) {
                for (Object related : list) {
                    if (related != null && !knownSlugs.contains(related.toString())) {
                        problems.add(index + ": related_posts references unknown slug '" + related + "'");
                    }
                }
            }

            // A bare filename means the file next to index.md; a URL is somebody
            // else's server and not ours to verify.
            if (fm.get("image") instanceof String image && !image.isBlank()
                    && !image.startsWith("http") && !image.startsWith("/")
                    && !Files.isRegularFile(dir.resolve(image))) {
                problems.add(index + ": image '" + image + "' is not in the folder"
                        + " (put it next to index.md and reference it by filename)");
            }
        }

        // Said out loud, so a skip is never silent: a maintainer reading a
        // green PR can see that another draft was left alone rather than
        // passed.
        if (skipped > 0) {
            System.out.println("(skipped " + skipped + " draft" + (skipped == 1 ? "" : "s")
                    + " this branch does not touch; they are checked by the PR that does)");
        }
        return problems;
    }

    /**
     * True when a scoped run should leave this draft alone: nothing the branch
     * changed is at or under `path`. Always false on an unscoped run, which
     * checks everything.
     *
     * Prefix matching on the FOLDER, not equality on index.md, because a PR
     * that only adds an image to a draft is still a PR about that draft.
     */
    static boolean untouched(Set<Path> touched, Path path) {
        if (touched == null) return false;
        Path dir = path.normalize();
        return touched.stream().noneMatch(f -> f.normalize().startsWith(dir));
    }

    /**
     * A post title carrying an emoji.
     *
     * `Posts.stripEmoji` takes these off everything it scrapes, but a
     * contributor writes their own frontmatter by hand and the scraper never
     * sees that title -- so without this a decorated headline sails straight
     * into the repo. It fails at PR time rather than silently, because a title
     * is the card in every grid, the RSS item, the browser tab and the
     * `og:title` a link preview renders, and it is exactly the kind of thing
     * nobody notices is wrong until it is on the home page.
     *
     * Same rule as the converter, and deliberately so -- Extended_Pictographic
     * plus the modifiers, NOT \p{IsEmoji}, which is true for ASCII digits, `#`
     * and `*` and would reject "The 5 Knights" and every `#release` hashtag.
     * Only TITLES: an emoji in the body is the author's writing, and in a table
     * or a legend it carries meaning.
     */
    static final Pattern TITLE_EMOJI = Pattern.compile(
            "[\\p{IsExtended_Pictographic}\\x{1F3FB}-\\x{1F3FF}\\x{FE0F}\\x{20E3}\\x{200D}]");

    static List<String> checkTitleEmoji(Path postsDir) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(postsDir)) return problems;

        try (Stream<Path> files = Files.walk(postsDir)) {
            for (Path file : files.filter(Frontmatter::isContentFile).toList()) {
                // Posts are LEAF bundles (index.md), so any _index.md under
                // content/posts/ is a section index and never an article.
                if (file.getFileName().toString().equals("_index.md")) continue;
                Map<String, Object> fm = readFrontmatter(file);
                if (fm == null) continue;
                if (!(fm.get("title") instanceof String title)) continue;
                Matcher m = TITLE_EMOJI.matcher(title);
                if (m.find()) {
                    problems.add(file + ": title contains emoji (" + m.group()
                            + ") -- titles are used as cards, RSS items and link previews;"
                            + " put it in the body instead: \"" + title + "\"");
                }
            }
        }
        return problems;
    }

    @SuppressWarnings("unchecked")
    static List<String> checkRelatedPosts(Path postsDir, Set<String> postSlugs) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(postsDir)) return problems;

        try (Stream<Path> files = Files.walk(postsDir)) {
            for (Path file : files.filter(Frontmatter::isContentFile).toList()) {
                // Posts are LEAF bundles (index.md), so any _index.md under
                // content/posts/ is a section index and never an article.
                if (file.getFileName().toString().equals("_index.md")) continue;
                Map<String, Object> fm = readFrontmatter(file);
                if (fm == null) continue;
                Object related = fm.get("related_posts");
                if (related instanceof List<?> list) {
                    for (Object slug : list) {
                        if (slug != null && !postSlugs.contains(slug.toString())) {
                            problems.add(file + ": related_posts references unknown slug '" + slug + "'");
                        }
                    }
                }
            }
        }
        return problems;
    }

    /**
     * Every author slug that exists, i.e. every content/authors/<slug>/_index.md
     * bundle folder name -- which is what posts reference in `authors:` and what
     * :slugorcontentbasename resolves to.
     *
     * `_index.md`, not `index.md`: an author profile is a BRANCH bundle so that
     * .Paginate will accept it (see content/authors/_index.md). The section's own
     * _index.md is excluded, or "authors" itself would count as an author slug.
     */
    static Set<String> authorSlugs() throws IOException {
        Path dir = Path.of("content/authors");
        if (!Files.isDirectory(dir)) return Set.of();
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(p -> p.getFileName().toString().equals("_index.md"))
                    .filter(p -> !p.equals(dir.resolve("_index.md")))
                    .map(p -> p.getParent().getFileName().toString())
                    .collect(java.util.stream.Collectors.toSet());
        }
    }

    /**
     * A sponsor's `authors:` list IS its article list: the profile template
     * (themes/foojay/layouts/sponsor/section.html) shows every post written by
     * those slugs. A typo therefore doesn't error, it just silently drops
     * articles off the sponsor's page -- which is exactly the class of mistake
     * a PR check should catch, same reasoning as the related_posts check above.
     *
     * An EMPTY list is fine and not reported: a newly added sponsor legitimately
     * has no authors on foojay.io yet, and the page renders an explanatory
     * empty state for that case.
     */
    static List<String> checkSponsorAuthors(Path sponsorsDir, Set<String> authorSlugs) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(sponsorsDir)) return problems;

        try (Stream<Path> files = Files.walk(sponsorsDir)) {
            // Sponsor bundles are branch bundles (_index.md), same reason as authors.
            for (Path file : files.filter(p -> p.getFileName().toString().equals("_index.md"))
                    .filter(p -> !p.equals(sponsorsDir.resolve("_index.md"))).toList()) {
                Map<String, Object> fm = readFrontmatter(file);
                if (fm == null) continue;
                if (fm.get("authors") instanceof List<?> list) {
                    for (Object entry : list) {
                        if (entry == null) continue;
                        problems.addAll(checkSponsorAuthorEntry(file, entry, authorSlugs));
                    }
                }
            }
        }
        return problems;
    }

    /** Keys allowed on a dated `authors:` entry. Closed on purpose -- see below. */
    static final Set<String> SPONSOR_AUTHOR_KEYS = Set.of("slug", "from", "till");
    static final Pattern ISO_DAY = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    /**
     * One entry of a sponsor's `authors:` list, which is either a bare slug or a
     * map carrying an attribution window:
     *
     *   authors:
     *     - "tim-kelly"
     *     - slug: "pratik-patel"
     *       till: "2026-04-01"
     *
     * The window exists because people change employer (see
     * partials/sponsor-authors.html): `[from, till)` is half-open, so `till` is
     * the day they left and their later articles stop being the sponsor's.
     *
     * Every rule here is a SILENT failure otherwise, which is the bar for adding
     * a check at all:
     *
     *   - a misspelled key (`until:` for `till:`, `since:` for `from:`) is simply
     *     ignored by the template, so the departed author's new posts keep
     *     appearing and nothing says why. Hence a CLOSED key set, the same
     *     reasoning as checkEvents.
     *   - a map with no `slug` matches no author at all, silently dropping every
     *     article that person wrote.
     *   - a date Hugo's time.Format can't read halts the build with a template
     *     error rather than a content error, which points at the wrong file.
     *   - from >= till is an empty window: the author is listed on the page and
     *     contributes nothing, which reads as a bug in the site.
     */
    static List<String> checkSponsorAuthorEntry(Path file, Object entry, Set<String> authorSlugs) {
        List<String> problems = new ArrayList<>();

        if (!(entry instanceof Map<?, ?> map)) {
            String slug = entry.toString();
            if (!authorSlugs.contains(slug)) {
                problems.add(file + ": authors references unknown author slug '" + slug
                        + "' (expected a folder name under content/authors/)");
            }
            return problems;
        }

        for (Object key : map.keySet()) {
            if (!SPONSOR_AUTHOR_KEYS.contains(String.valueOf(key))) {
                problems.add(file + ": authors entry has unknown key '" + key
                        + "' -- allowed: " + new java.util.TreeSet<>(SPONSOR_AUTHOR_KEYS));
            }
        }

        Object slugValue = map.get("slug");
        if (slugValue == null || slugValue.toString().isBlank()) {
            problems.add(file + ": authors entry " + map + " has no 'slug'"
                    + " (a dated entry is `- slug: \"name\"` plus from:/till:)");
            return problems;
        }
        String slug = slugValue.toString();
        if (!authorSlugs.contains(slug)) {
            problems.add(file + ": authors references unknown author slug '" + slug
                    + "' (expected a folder name under content/authors/)");
        }

        String from = sponsorAuthorDay(file, map.get("from"), "from", slug, problems);
        String till = sponsorAuthorDay(file, map.get("till"), "till", slug, problems);
        if (from != null && till != null && from.compareTo(till) >= 0) {
            problems.add(file + ": authors entry '" + slug + "' has from: " + from
                    + " on or after till: " + till + " -- an empty window, so the author"
                    + " would be listed with none of their articles"
                    + " (the range is half-open: till is the first day NOT attributed)");
        }
        return problems;
    }

    /**
     * A `from:`/`till:` value as an ISO yyyy-MM-dd string, or null when absent or
     * unusable. YAML turns an unquoted 2026-04-01 into a Date and a quoted one
     * into a String, and both are accepted -- the templates normalise via
     * time.Format either way.
     */
    static String sponsorAuthorDay(Path file, Object value, String key, String slug, List<String> problems) {
        if (value == null) return null;
        if (value instanceof java.util.Date d) {
            return new java.text.SimpleDateFormat("yyyy-MM-dd").format(d);
        }
        String text = value.toString().trim();
        if (ISO_DAY.matcher(text).matches()) return text;
        problems.add(file + ": authors entry '" + slug + "' has " + key + ": '" + text
                + "' -- expected a yyyy-MM-dd date");
        return null;
    }

    /**
     * An advisory board member is a page under content/pages/board/ carrying
     * `type: "board"` -- that type is how partials/board-members.html finds the
     * members, and how layouts/board/single.html gets used instead of the plain
     * page template. Miss it and the member simply doesn't appear on /board/,
     * the same silent-drop failure the two checks above exist for.
     *
     * `logo` is required for the same reason it is on a sponsor: the tile falls
     * back to an initial, which looks like a design choice rather than a
     * mistake, so nothing about the page says the logo was forgotten.
     */
    /**
     * A hero `image:` must be a STILL image.
     *
     * Not a format rule -- 41 posts use .webp, 5 .avif and one .svg as their hero
     * and all are fine. The constraint is animation, because of where a hero
     * actually goes: the card in every grid, `og:image` in the link preview, and
     * the `image` in the BlogPosting JSON-LD. None of those animate. A social
     * preview shows frame one, a grid of animating cards is unreadable, and the
     * file is downloaded in full for a thumbnail -- three 52 MB animated GIFs were
     * heroes, which is where the 1 GB artifact problem came from.
     *
     * The animation is not lost: it belongs in the BODY, where it plays. 17 of the
     * 20 posts that tripped this already referenced the same file in their body.
     *
     * Detection is per container, and deliberately FAILS OPEN -- a format we can't
     * inspect is passed rather than guessed at:
     *   GIF   more than one image in the stream (ImageIO; the JDK reads GIF).
     *   WebP  an ANIM chunk in the RIFF container. Java has no WebP reader at all,
     *         so this is read from the bytes.
     *   AVIF  an `avis` brand in ftyp, i.e. an image sequence.
     */
    static List<String> checkHeroImageStill(Path contentDir) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(contentDir)) return problems;

        try (Stream<Path> files = Files.walk(contentDir)) {
            for (Path md : files.filter(Frontmatter::isAnyIndexFile).toList()) {
                Map<String, Object> fm = readFrontmatter(md);
                if (fm == null) continue;
                if (!(fm.get("image") instanceof String hero) || hero.isBlank()) continue;
                if (hero.contains("://") || hero.startsWith("/")) continue; // remote or site-absolute
                Path img = md.getParent().resolve(hero);
                if (!Files.isRegularFile(img)) continue; // checkDrafts/authors cover missing files
                String why = animationKind(img);
                if (why == null) continue;
                problems.add(md + ": hero image '" + hero + "' is " + why
                        + " -- a hero is used as the card thumbnail, og:image and JSON-LD image,"
                        + " none of which animate. Point `image:` at a still frame"
                        + " (.claude/skills/foojay-schedule-posts-single/resize_images.py writes one as <name>-poster.png) and keep the"
                        + " animation in the body.");
            }
        }
        return problems;
    }

    /** A description of how this file is animated, or null when it is a still. */
    static String animationKind(Path file) {
        String name = file.getFileName().toString().toLowerCase();
        try {
            if (name.endsWith(".gif")) {
                try (javax.imageio.stream.ImageInputStream in =
                             javax.imageio.ImageIO.createImageInputStream(file.toFile())) {
                    var readers = javax.imageio.ImageIO.getImageReaders(in);
                    if (!readers.hasNext()) return null;
                    var reader = readers.next();
                    try {
                        reader.setInput(in);
                        int n = reader.getNumImages(true);
                        return n > 1 ? "an animated GIF (" + n + " frames)" : null;
                    } finally {
                        reader.dispose();
                    }
                }
            }
            if (name.endsWith(".webp") || name.endsWith(".avif")) {
                byte[] head = new byte[4096];
                int read;
                try (var in = Files.newInputStream(file)) {
                    read = in.readNBytes(head, 0, head.length);
                }
                String marker = name.endsWith(".webp") ? "ANIM" : "avis";
                String text = new String(head, 0, Math.max(read, 0), java.nio.charset.StandardCharsets.ISO_8859_1);
                if (text.contains(marker)) {
                    return name.endsWith(".webp") ? "an animated WebP" : "an animated AVIF";
                }
            }
        } catch (Exception e) {
            return null; // unreadable: not this check's job to fail the build
        }
        return null;
    }

    /**
     * The biggest a single bundle image may be: 2 MB for an image a branch adds
     * or changes, 4 MB for everything already in content/.
     *
     * The backlog is why there are two. After .claude/skills/foojay-schedule-posts-single/resize_images.py the
     * largest legitimate asset is a 3.8 MB GIF and 29 files are over 2 MB, so
     * one low ceiling over the whole tree would fail every PR on someone else's
     * screen recording. The 4 MB ceiling still catches the egregious (the files
     * that put the artifact over GitHub Pages' 1 GB were 52, 26, 10 and 6.4 MB).
     */
    static final long MAX_IMAGE_BYTES = 4_000_000L;
    static final long MAX_NEW_IMAGE_BYTES = 2_000_000L;
    static final Set<String> IMAGE_EXTS = Set.of(".png", ".jpg", ".jpeg", ".gif", ".webp", ".avif", ".svg");

    /**
     * Fails the PR on an image too large to ship.
     *
     * This is the check that stops the whole problem coming back. The deploy
     * artifact reached 1.26 GB against GitHub Pages' hard 1 GB limit, and the
     * warning for that ("Deployment might fail") appears on a run that otherwise
     * goes GREEN -- so the site sails past the limit invisibly until a deploy
     * finally fails, at which point the cause is 2000 posts old. Three bundles
     * each carried the same 52 MB animated GIF.
     *
     * A contributor cannot see any of that from their own PR: one image looks
     * harmless. So the budget is enforced per file, at PR time, where it is
     * actionable and where the fix is obvious.
     *
     * Deliberately a per-FILE budget and not a total-size one: a total would fail
     * whichever PR happened to cross the line, blaming an author whose own images
     * were fine.
     */
    static List<String> checkImageWeight(Path contentDir, Set<Path> touched) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(contentDir)) return problems;

        try (Stream<Path> files = Files.walk(contentDir)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String name = file.getFileName().toString().toLowerCase();
                int dot = name.lastIndexOf('.');
                if (dot < 0 || !IMAGE_EXTS.contains(name.substring(dot))) continue;
                long size = Files.size(file);
                boolean changed = touched != null && touched.contains(file.normalize());
                long budget = changed ? MAX_NEW_IMAGE_BYTES : MAX_IMAGE_BYTES;
                if (size <= budget) continue;
                problems.add(String.format(
                        "%s: image is %.1f MB, over the %.0f MB budget -- resize or compress it"
                        + " (an animated GIF should be an animated WebP; `python3 .claude/skills/foojay-schedule-posts-single/resize_images.py"
                        + " --path %s` does both)",
                        file, size / 1e6, budget / 1e6, file.getParent()));
            }
        }
        return problems;
    }

    /**
     * The biggest a post's HERO may be, and the biggest a whole BUNDLE may be.
     *
     * MAX_IMAGE_BYTES above catches one egregious file. These two catch the shape
     * the site actually drifts in, which is neither: a hero that is nobody's
     * emergency at 1.3 MB, and a bundle of forty holiday photos each of which
     * passes the per-file budget on its own. Both were live findings, not
     * hypotheticals -- an import brought in a 1.34 MB PNG hero that
     * .claude/skills/foojay-schedule-posts-single/resize_images.py took to 0.18 MB, and the month a trip report landed added
     * 33 MB where an average month adds 9.4.
     *
     * A HERO IS THE ONE IMAGE THAT IS ALWAYS FETCHED. It is the card thumbnail in
     * every grid the post appears in, the og:image a link preview downloads, and
     * the LCP element on the article page -- so it is paid for by readers who
     * never scroll. 800 KB rather than something tighter because a 1600px photo
     * legitimately weighs 400-600 KB at a quality worth having, and squeezing the
     * most visible image on the page is a bad trade for a megabyte. Measured: no
     * hero on the site exceeds it today except the four this check exempts.
     *
     * A TRANSPARENT PNG IS EXEMPT, because nothing can be done about it
     * automatically: JPEG has no alpha, so .claude/skills/foojay-schedule-posts-single/resize_images.py correctly refuses to
     * convert one, and failing a PR over a fix that does not exist is how a gate
     * gets switched off. All four heroes over the limit are exactly that. (They
     * are a content problem of their own -- template/post.md asks for a solid
     * background, since a card paints its own colour behind the image -- but that
     * is a judgement for a human, not a build failure.) Anything ImageIO cannot
     * read -- WebP, AVIF, which Java has no decoder for -- fails OPEN and is
     * skipped, the same posture as checkHeroImageStill.
     *
     * The bundle budget is 15 MB against a worst case of 13.0 MB today, and that
     * gap is deliberate: the four heaviest bundles are screen-recording posts
     * whose GIFs genuinely refuse to shrink (WebP cannot beat them by 10%), so a
     * tighter number would fail four posts nobody can fix. It still catches a
     * bundle twice as heavy as anything here.
     */
    static final long MAX_HERO_BYTES = 800_000L;
    static final long MAX_BUNDLE_BYTES = 15_000_000L;

    static List<String> checkHeroWeight(Path postsDir) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(postsDir)) return problems;

        try (Stream<Path> files = Files.walk(postsDir)) {
            for (Path index : files.filter(Frontmatter::isIndexFile).sorted().toList()) {
                String hero = frontmatterLine(index, "image");
                if (hero == null || hero.isBlank() || hero.startsWith("http")) continue;
                Path file = index.getParent().resolve(hero);
                if (!Files.isRegularFile(file)) continue;   // checkDrafts owns "missing"
                long size = Files.size(file);
                if (size <= MAX_HERO_BYTES) continue;
                if (hasTransparency(file)) continue;
                problems.add(String.format(
                        "%s: hero image '%s' is %.0f KB, over the %.0f KB budget -- a hero is the card"
                        + " thumbnail, the og:image and the LCP element, so every reader pays for it."
                        + " `python3 .claude/skills/foojay-schedule-posts-single/resize_images.py --path %s` re-encodes it",
                        index, hero, size / 1024.0, MAX_HERO_BYTES / 1024.0, index.getParent()));
            }
        }
        return problems;
    }

    static List<String> checkBundleWeight(Path postsDir) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(postsDir)) return problems;

        try (Stream<Path> files = Files.walk(postsDir)) {
            for (Path index : files.filter(Frontmatter::isIndexFile).sorted().toList()) {
                Path dir = index.getParent();
                long total = 0;
                try (Stream<Path> inBundle = Files.list(dir)) {
                    for (Path f : inBundle.filter(Files::isRegularFile).toList()) {
                        String n = f.getFileName().toString().toLowerCase();
                        int dot = n.lastIndexOf('.');
                        if (dot >= 0 && IMAGE_EXTS.contains(n.substring(dot))) total += Files.size(f);
                    }
                }
                if (total <= MAX_BUNDLE_BYTES) continue;
                problems.add(String.format(
                        "%s: the images in this post total %.1f MB, over the %.0f MB budget --"
                        + " no single file is the problem, the count is."
                        + " `python3 .claude/skills/foojay-schedule-posts-single/resize_images.py --path %s` resizes and re-encodes them",
                        index, total / 1e6, MAX_BUNDLE_BYTES / 1e6, dir));
            }
        }
        return problems;
    }

    /**
     * Whether an image really uses its alpha channel, or false when that cannot
     * be established -- no decoder (WebP, AVIF), or an unreadable file.
     *
     * "Has an alpha channel" is NOT the question: a great many of these WordPress
     * PNGs are RGBA with every pixel opaque, which converts to JPEG perfectly
     * well. So this reads the channel's actual minimum, which is what
     * .claude/skills/foojay-schedule-posts-single/resize_images.py's has_real_transparency does -- the two have to agree, or
     * this check would demand a conversion that script refuses to perform.
     */
    static boolean hasTransparency(Path file) {
        try (var in = Files.newInputStream(file)) {
            BufferedImage img = ImageIO.read(in);
            if (img == null || !img.getColorModel().hasAlpha()) return false;
            Raster alpha = img.getAlphaRaster();
            if (alpha == null) return false;
            for (int y = 0; y < alpha.getHeight(); y++) {
                for (int x = 0; x < alpha.getWidth(); x++) {
                    if (alpha.getSample(x, y, 0) < 255) return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false;   // cannot inspect -> not our call to make
        }
    }

    static List<String> checkBoardMembers(Path boardDir) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(boardDir)) return problems;

        try (Stream<Path> files = Files.walk(boardDir)) {
            for (Path file : files.filter(Frontmatter::isContentFile).toList()) {
                Map<String, Object> fm = readFrontmatter(file);
                if (fm == null) continue;
                if (!"board".equals(String.valueOf(fm.get("type")))) {
                    problems.add(file + ": board members need `type: \"board\"` to be listed on /board/");
                }
                Object logo = fm.get("logo");
                if (logo == null || logo.toString().isBlank()) {
                    problems.add(file + ": missing/empty required field 'logo'");
                }
            }
        }
        return problems;
    }

    /**
     * data/featured-authors.yaml is the Featured Authors rotation: a
     * newest-first history of monthly picks, each an `authors` list of slugs
     * the /today/author/ spotlight band and the home page sidebar widget
     * resolve through the author index (entry 0 is "current" -- see the
     * comment in the file). An unknown slug is skipped by the template rather
     * than rendered as a dead entry, so the only symptom of a typo is a
     * featured author quietly not appearing -- the same silent-drop failure
     * the sponsor `authors:` check above exists for.
     *
     * The key set is closed for the same reason EVENT_KEYS is: this is data,
     * not content, so Hugo says nothing about a misspelled field.
     */
    /**
     * Two steps of one series claiming the same position.
     *
     * A folder of pages that carry a `weight` IS a series
     * (partials/series-steps.html): the progress bar, the step count and the
     * prev/next cards all come from sorting on it. A duplicate doesn't fail the
     * build -- Hugo's sort is stable, so it silently picks one -- it just makes
     * "Step 7 of 11" point at the wrong page and lets prev/next skip a step.
     * That is precisely the kind of wrong-but-quiet the PR check exists for.
     *
     * Weights are only compared WITHIN a folder, because that is the unit a
     * series is scoped to: the Java Quick Start steps are a sequence, while the
     * install-java pages next door are alternatives and carry no weight at all.
     */
    static List<String> checkSeriesWeights(Path pagesDir) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(pagesDir)) return problems;

        Map<Path, Map<Integer, List<Path>>> byDir = new LinkedHashMap<>();
        try (Stream<Path> files = Files.walk(pagesDir)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".md")).sorted().toList()) {
                if (file.getFileName().toString().equals("_index.md")) continue;
                Map<String, Object> fm = readFrontmatter(file);
                if (fm == null || !(fm.get("weight") instanceof Integer weight)) continue;
                byDir.computeIfAbsent(file.getParent(), d -> new LinkedHashMap<>())
                        .computeIfAbsent(weight, w -> new ArrayList<>())
                        .add(file);
            }
        }
        for (Map.Entry<Path, Map<Integer, List<Path>>> dir : byDir.entrySet()) {
            for (Map.Entry<Integer, List<Path>> e : dir.getValue().entrySet()) {
                if (e.getValue().size() > 1) {
                    problems.add(dir.getKey() + ": weight " + e.getKey()
                            + " is claimed by more than one page, so the series order is ambiguous: "
                            + e.getValue());
                }
            }
        }
        return problems;
    }

    /**
     * A page whose `aliases:` list contains its OWN `url:` -- an alias that
     * redirects a URL to itself.
     *
     * 29 pages carried one, inherited from the WordPress scrape, and on two of
     * them it took the page off the air: Hugo wrote the alias stub over the
     * real page, so /java-quick-start/ and /java-quick-start/quick-start-tutorial/
     * each served nothing but a `<meta http-equiv="refresh">` pointing at
     * themselves -- an infinite redirect in the browser, and the Quick Start
     * hub is where the home page's "Getting started with Java" band sends a
     * beginner. The other 27 happened to lose the race and rendered fine,
     * which is exactly why this is a check and not a one-time cleanup: the
     * same line is harmless in one page and fatal in the next, and nothing in
     * the build says which.
     *
     * A self-alias can never do anything useful -- the URL already serves the
     * page -- so the rule is simply that it must not exist.
     */
    static List<String> checkSelfAliases(Path contentDir) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(contentDir)) return problems;

        try (Stream<Path> files = Files.walk(contentDir)) {
            for (Path file : files.filter(Frontmatter::isContentFile).sorted().toList()) {
                if (isPageResource(file)) continue;
                Map<String, Object> fm = readFrontmatter(file);
                if (fm == null || !(fm.get("url") instanceof String url)) continue;
                if (!(fm.get("aliases") instanceof List<?> aliases)) continue;
                for (Object alias : aliases) {
                    if (alias instanceof String a && trimSlashes(a).equals(trimSlashes(url))) {
                        problems.add(file + ": aliases lists the page's own url '" + a
                                + "' -- Hugo can write that redirect stub OVER the page itself,"
                                + " leaving the URL serving an infinite refresh loop. Delete the line.");
                    }
                }
            }
        }
        return problems;
    }

    /** Leading and trailing slashes off, so "/x/" and "x" compare equal. */
    private static String trimSlashes(String s) {
        return s.replaceAll("^/+", "").replaceAll("/+$", "");
    }

    static final Set<String> FEATURED_AUTHOR_KEYS = Set.of("month", "authors", "announcement");
    static final Pattern FEATURED_MONTH_FMT = Pattern.compile("\\d{4}-\\d{2}");

    static List<String> checkFeaturedAuthors(Path dataFile, Set<String> authorSlugs) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isRegularFile(dataFile)) return problems;

        Object loaded = new Yaml().load(Files.readString(dataFile));
        if (!(loaded instanceof List)) {
            problems.add(dataFile + ": not a YAML list (one entry per rotation, newest first)");
            return problems;
        }

        for (Object item : (List<?>) loaded) {
            if (!(item instanceof Map)) {
                problems.add(dataFile + ": entry is not a YAML mapping: " + item);
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> entry = (Map<String, Object>) item;

            for (String key : entry.keySet()) {
                if (!FEATURED_AUTHOR_KEYS.contains(key)) {
                    problems.add(dataFile + ": unknown field '" + key + "' -- nothing reads it."
                            + " Known fields: " + new TreeSet<>(FEATURED_AUTHOR_KEYS));
                }
            }

            problems.addAll(checkRequired(dataFile, entry, List.of("month", "authors")));

            if (entry.get("month") instanceof String month && !FEATURED_MONTH_FMT.matcher(month).matches()) {
                problems.add(dataFile + ": month '" + month + "' should be YYYY-MM");
            }

            if (entry.get("authors") instanceof List<?> authors) {
                for (Object slug : authors) {
                    if (slug instanceof String s && !authorSlugs.contains(s)) {
                        problems.add(dataFile + ": authors references unknown author slug '" + s
                                + "' (expected a folder name under content/authors/)");
                    }
                }
            }
        }
        return problems;
    }

    /**
     * A hand-added calendar entry: data/events/<slug>.yaml, one file per
     * conference / community day / online event, opened as a pull request.
     * See template/event.yaml for the field-by-field version a contributor
     * reads.
     *
     * These need checking harder than most content does, for two reasons.
     * They are DATA, so Hugo will not complain about them the way it does
     * about a page -- a misspelled key is simply a key nothing reads, and the
     * event renders with a piece silently missing. And they are the one thing
     * on the site a first-time contributor is likely to send without ever
     * having built it locally: it is six lines of YAML, so of course they
     * won't.
     *
     * Hence the closed key set below. It is the check that earns its keep:
     * `website:` instead of `url:`, `dates:` instead of `start:`, `location:`
     * instead of `city:` are all things a reasonable person types, and every
     * one of them fails without a symptom. The schema is ours, so we can
     * afford to say exactly what belongs in it.
     *
     * What is NOT checked, deliberately: whether the event is in the past.
     * The layout drops an event the day after it ends, so an old file is
     * harmless -- failing the build over one would mean the calendar rots
     * into a chore, which is the opposite of the point.
     */
    static final Set<String> EVENT_KEYS = Set.of(
            "name", "type", "url", "start", "end", "venue", "city", "country", "online");

    static final Set<String> JUG_PROFILE_KEYS = Set.of(
            "tagline", "partner", "partnerSince", "logo", "logoBackground", "organizers", "links");

    static final Set<String> AD_KEYS = Set.of(
            "title", "description", "link", "cta", "image", "background", "sponsored",
            "secondaryCta", "secondaryLink", "publishDate", "expiryDate", "sponsor");

    /**
     * A banner folder is `<yyyy>-<mm>-<campaign>`. The month is not decoration
     * and not a duplicate of publishDate: an expired banner is dropped from the
     * Hugo build entirely, so by the time anyone reads /ad-stats/ the folder
     * name is the only thing about a finished campaign that is guaranteed to
     * still be in reach -- it is what the counter keys on, what sorts the
     * report chronologically, and what a row falls back to when the bundle has
     * been deleted rather than left to expire.
     */
    static final Pattern AD_FOLDER = Pattern.compile("(\\d{4})-(\\d{2})-[a-z0-9][a-z0-9-]*");

    /**
     * `sponsor:` names a profile under content/sponsors/, or is "foojay" for the
     * house promotions that carry `sponsored: false` (the eBook, a call for
     * articles). Checked against the directory rather than taken on trust,
     * because the only thing a typo here breaks is the per-sponsor total on
     * /ad-stats/ -- a page nobody looks at until a sponsor asks for numbers,
     * which is the worst moment to discover that "code-rabbit" and "coderabbit"
     * have been two advertisers all year.
     */
    static final String HOUSE_SPONSOR = "foojay";

    static final Pattern HEX_COLOUR = Pattern.compile("#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})");

    /**
     * The home page banners in content/ads/. These are the only pages on the site
     * with money attached, and every way one goes wrong is silent: a banner is
     * never rendered as a page of its own, so nothing 404s and nothing errors --
     * the slide simply comes out missing its picture, its label or its link, on the
     * most-visited page of the site, and the advertiser is the one who notices.
     */
    static List<String> checkAds(Path adsDir) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(adsDir)) return problems;

        List<Path> dirs;
        try (Stream<Path> s = Files.list(adsDir)) {
            dirs = s.filter(Files::isDirectory).sorted().toList();
        }

        for (Path dir : dirs) {
            String slug = dir.getFileName().toString();
            Path index = dir.resolve("index.md");

            // A banner is a LEAF bundle: the creative has to sit next to the copy,
            // which is the whole reason these live in content/ instead of data/.
            // An _index.md would make it a branch bundle -- a section, whose child
            // pages would each claim a URL.
            if (!Files.isRegularFile(index)) {
                problems.add(dir + ": no index.md (a banner is a page bundle:"
                        + " content/ads/<slug>/index.md -- start from template/ad.md)");
                continue;
            }
            if (!SLUG_FMT.matcher(slug).matches()) {
                problems.add(dir + ": folder name '" + slug + "' is not a clean slug"
                        + " (lowercase letters, digits and dashes only,"
                        + " e.g. 2026-09-coderabbit-ai-code-review)");
            }

            Matcher folder = AD_FOLDER.matcher(slug);
            boolean dated = folder.matches();
            if (!dated) {
                problems.add(dir + ": folder name '" + slug + "' has no <yyyy>-<mm>- prefix"
                        + " -- a banner is filed by the month it runs"
                        + " (e.g. 2026-09-" + slug + "), because that prefix is what"
                        + " orders /ad-stats/ and what identifies a campaign there"
                        + " after the bundle itself has expired out of the build");
            }

            Map<String, Object> fm = readFrontmatter(index);
            if (fm == null) {
                problems.add(index + ": no frontmatter block found (start from template/ad.md)");
                continue;
            }

            for (String key : fm.keySet()) {
                if (AD_KEYS.contains(key)) continue;
                // `url:` is the one worth naming, because it is what a data file
                // would have called this and it does not merely go unread: `url` is
                // Hugo's OWN frontmatter key, so it would set the banner's page URL
                // -- publishing the ad as a page at whatever path it names -- while
                // the button it was meant to point at silently loses its target.
                if (key.equals("url")) {
                    problems.add(index + ": 'url' is Hugo's own frontmatter key and would give"
                            + " this banner a page URL of its own -- the click target is 'link'");
                    continue;
                }
                problems.add(index + ": unknown field '" + key + "' -- nothing reads it."
                        + " Known fields: " + new TreeSet<>(AD_KEYS));
            }

            problems.addAll(checkRequired(index, fm, List.of("title", "link", "cta", "image", "background")));

            // Same shape as checkPostDates' folder rule, and the same failure it
            // prevents: two places say when this runs, so they must not be able
            // to disagree. Hugo schedules off publishDate, the report orders off
            // the folder -- a banner filed under 2026-09- that publishes in
            // November would sort into the wrong quarter of a sponsor's report
            // with nothing else noticing. Only the MONTH is compared: the folder
            // has no day in it, deliberately.
            if (dated && fm.get("publishDate") != null) {
                String raw = frontmatterLine(index, "publishDate");
                String month = raw == null ? "" : raw.substring(0, Math.min(7, raw.length()));
                String folderMonth = folder.group(1) + "-" + folder.group(2);
                if (!month.isEmpty() && !month.equals(folderMonth)) {
                    problems.add(index + ": publishDate " + raw + " is not in the month its"
                            + " folder names (" + folderMonth + "). Hugo publishes off"
                            + " publishDate and /ad-stats/ sorts off the folder, so these two"
                            + " must agree -- rename the folder to " + month + "-... or fix"
                            + " the date.");
                }
            }

            if (fm.get("sponsor") instanceof String sponsor && !sponsor.isBlank()
                    && !sponsor.equals(HOUSE_SPONSOR)
                    && !Files.isDirectory(Path.of("content/sponsors", sponsor))) {
                problems.add(index + ": sponsor '" + sponsor + "' has no profile at"
                        + " content/sponsors/" + sponsor + " -- use the folder name of the"
                        + " sponsor's own page, or \"" + HOUSE_SPONSOR + "\" for a house"
                        + " promotion that is not a paid placement");
            }

            if (fm.get("link") instanceof String link && !link.isBlank() && !link.startsWith("http")) {
                problems.add(index + ": link '" + link + "' should be the advertiser's"
                        + " full https:// address");
            }

            // The optional second button needs both halves: the template keys off
            // secondaryCta, so a link with no label renders NOTHING -- the button
            // silently does not exist -- while a label with no link renders a
            // button pointing at the page it is already on.
            boolean hasCta = fm.get("secondaryCta") instanceof String c && !c.isBlank();
            boolean hasLink = fm.get("secondaryLink") instanceof String l && !l.isBlank();
            if (hasCta != hasLink) {
                problems.add(index + ": secondaryCta and secondaryLink go together --"
                        + " '" + (hasCta ? "secondaryLink" : "secondaryCta") + "' is missing,"
                        + " so the second button would render "
                        + (hasCta ? "with nowhere to go" : "not at all"));
            }
            // An internal destination must be root-relative so relURL can apply the
            // baseURL subpath. A bare "sustainability/..." resolves against
            // whatever directory the page happens to be served from.
            if (hasLink && fm.get("secondaryLink") instanceof String sl
                    && !sl.startsWith("http") && !sl.startsWith("/")) {
                problems.add(index + ": secondaryLink '" + sl + "' must start with '/'"
                        + " (an internal path) or 'https://' (an external URL)");
            }

            // The creative is a bundle resource, so a name that does not match a
            // file in this folder resolves to nothing at all: .Resources.GetMatch
            // returns no resource and resource-url.html falls through to treating
            // it as a path under the site root, which 404s.
            if (fm.get("image") instanceof String img && !img.isBlank()
                    && !img.startsWith("http") && !Files.isRegularFile(dir.resolve(img))) {
                problems.add(index + ": image '" + img + "' is not a file in " + dir
                        + " -- the creative belongs in the bundle, not hotlinked from the"
                        + " advertiser's own host");
            }

            // The text colour is derived from this, so an unparseable value does not
            // just lose the background -- it takes the contrast decision with it.
            if (fm.get("background") instanceof String bg && !bg.isBlank()
                    && !HEX_COLOUR.matcher(bg.trim()).matches()) {
                problems.add(index + ": background '" + bg + "' is not a hex colour"
                        + " (#RGB or #RRGGBB)");
            }

            if (fm.get("sponsored") != null && !(fm.get("sponsored") instanceof Boolean)) {
                problems.add(index + ": sponsored must be true or false, not '"
                        + fm.get("sponsored") + "'");
            }

            // publishDate/expiryDate are Hugo's own scheduling: a banner outside its
            // window is dropped from the build. Hugo fails the build outright on an
            // unparseable one, so this is only here to say which file and why.
            LocalDate from = eventDate(index, "publishDate", fm.get("publishDate"), problems);
            LocalDate till = eventDate(index, "expiryDate", fm.get("expiryDate"), problems);
            if (from != null && till != null && !till.isAfter(from)) {
                problems.add(index + ": expiryDate (" + till + ") is not after publishDate ("
                        + from + ") -- the banner would never run");
            }
        }
        return problems;
    }

    /** A profile folder must name a real JUG (slug rule mirrors partials/jug-slug.html). */
    static List<String> checkJugProfiles(Path dir, Path jugsFile, Set<String> authorSlugs) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(dir) || !Files.isRegularFile(jugsFile)) return problems;

        Set<String> jugSlugs = new TreeSet<>();
        for (String line : Files.readAllLines(jugsFile)) {
            if (line.startsWith("- slug: ")) {
                jugSlugs.add(line.substring(8).trim().toLowerCase().replace('_', '-'));
            }
        }

        List<Path> dirs;
        try (Stream<Path> s = Files.list(dir)) {
            dirs = s.filter(Files::isDirectory).sorted().toList();
        }
        for (Path d : dirs) {
            String slug = d.getFileName().toString();
            Path index = d.resolve("index.md");
            if (!Files.isRegularFile(index)) {
                problems.add(d + ": no index.md (content/jug-profiles/<slug>/index.md -- start from template/jug.md)");
                continue;
            }
            if (!jugSlugs.contains(slug)) {
                problems.add(d + ": '" + slug + "' matches no JUG in data/jugs.yaml -- use its slug lowercased,"
                        + " with '_' as '-' (e.g. almatyjug)");
            }
            Map<String, Object> fm = readFrontmatter(index);
            if (fm == null) {
                problems.add(index + ": no frontmatter block found (start from template/jug.md)");
                continue;
            }
            for (String key : fm.keySet()) {
                if (!JUG_PROFILE_KEYS.contains(key)) {
                    problems.add(index + ": unknown field '" + key + "' -- nothing reads it."
                            + " Known fields: " + new TreeSet<>(JUG_PROFILE_KEYS));
                }
            }
            if (fm.get("logo") instanceof String logo && !logo.isBlank() && !Files.isRegularFile(d.resolve(logo))) {
                problems.add(index + ": logo '" + logo + "' is not a file in " + d);
            }
            if (fm.get("organizers") instanceof List<?> orgs) {
                for (Object o : orgs) {
                    if (!authorSlugs.contains(String.valueOf(o))) {
                        problems.add(index + ": organizer '" + o + "' has no author folder in content/authors/");
                    }
                }
            }
        }
        return problems;
    }

    static List<String> checkEvents(Path eventsDir) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(eventsDir)) return problems;

        List<Path> files;
        try (Stream<Path> s = Files.list(eventsDir)) {
            files = s.filter(Files::isRegularFile).sorted().toList();
        }

        for (Path file : files) {
            String filename = file.getFileName().toString();
            // Hugo reads data/ as data: anything it cannot unmarshal fails the
            // BUILD, with a message about "format" that says nothing about what
            // to do. Catch it here, where we can.
            if (!filename.endsWith(".yaml") && !filename.endsWith(".yml")) {
                problems.add(file + ": only .yaml files belong in data/events/"
                        + " (Hugo reads every file in data/ as data and fails the build on"
                        + " anything else) -- put notes in template/event.yaml or CONTRIBUTING.md");
                continue;
            }

            String slug = stripExt(filename);
            if (!SLUG_FMT.matcher(slug).matches()) {
                problems.add(file + ": file name '" + slug + "' is not a clean slug"
                        + " (lowercase letters, digits and dashes only, e.g. devoxx-belgium-2026)");
            }

            Object loaded = new Yaml().load(Files.readString(file));
            if (!(loaded instanceof Map)) {
                problems.add(file + ": not a YAML mapping (start from template/event.yaml)");
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> e = (Map<String, Object>) loaded;

            for (String key : e.keySet()) {
                if (!EVENT_KEYS.contains(key)) {
                    problems.add(file + ": unknown field '" + key + "' -- nothing reads it."
                            + " Known fields: " + new TreeSet<>(EVENT_KEYS));
                }
            }

            problems.addAll(checkRequired(file, e, List.of("name", "url", "start")));

            // An online event has no city; anything else without one cannot be
            // found, and the country is what the "N countries" count is built
            // from.
            if (!Boolean.TRUE.equals(e.get("online"))) {
                problems.addAll(checkRequired(file, e, List.of("city", "country")));
            }

            if (e.get("url") instanceof String url && !url.isBlank() && !url.startsWith("http")) {
                problems.add(file + ": url '" + url + "' should be the event's full https:// address");
            }

            LocalDate start = eventDate(file, "start", e.get("start"), problems);
            LocalDate end = e.get("end") == null ? start : eventDate(file, "end", e.get("end"), problems);
            if (start != null && end != null) {
                if (end.isBefore(start)) {
                    problems.add(file + ": end (" + end + ") is before start (" + start + ")");
                } else if (start.plusDays(31).isBefore(end)) {
                    // A month-long conference is a mistyped year, and it would
                    // otherwise draw a band across every cell of the calendar.
                    problems.add(file + ": start (" + start + ") to end (" + end + ") is longer than"
                            + " 31 days -- check the year");
                }
            }

            // A TIME OF DAY ON A MULTI-DAY EVENT SILENTLY EATS DAYS, which is the
            // one way this file can be wrong and still look right in review.
            // calendar-events.html derives the number of days as
            // (end.Unix - start.Unix) / 86400 in INTEGER arithmetic, so an
            // 11:00 start against a date-only end leaves 13 hours short of a
            // whole day and the division floors: a two-day conference draws one
            // cell and the last day disappears off the grid. Nothing errors, and
            // the agenda still reads "8-9 September", so the entry looks correct
            // everywhere except the month view.
            //
            // The template invites exactly this mistake -- it says to add a time
            // when the event is an online session, which a two-day online
            // conference is. IntelliJ IDEA Conf 2026 (11:00-17:00 CEST across
            // 8-9 September) is the entry that found it.
            //
            // A time is still right for a SINGLE-day event: that is the only case
            // where the layout renders the clock at all.
            boolean startHasTime = String.valueOf(e.get("start")).trim().length() > 10;
            if (startHasTime && start != null && end != null && end.isAfter(start)) {
                problems.add(file + ": start carries a time of day AND the event runs to " + end
                        + ". The month grid counts whole days between start and end, so a partial"
                        + " first day rounds the span down and the last day vanishes."
                        + " Use a date-only start (\"" + start + "\") for a multi-day event"
                        + " -- the clock is only rendered for single-day ones anyway.");
            }
        }
        return problems;
    }

    /**
     * A date from an event file. SnakeYAML turns an unquoted `2026-10-05` into
     * a Date and a quoted one into a String, and a contributor writes whichever
     * looks right to them, so both have to work -- as does a full timestamp
     * (`2026-10-05T19:00:00+02:00`), which is how an entry says the time of day
     * matters.
     */
    static LocalDate eventDate(Path file, String field, Object value, List<String> problems) {
        if (value == null) return null;
        if (value instanceof Date d) return d.toInstant().atZone(ZoneOffset.UTC).toLocalDate();
        String s = value.toString().trim();
        try {
            return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
        } catch (DateTimeParseException ex) {
            problems.add(file + ": " + field + " '" + s + "' is not a date --"
                    + " write YYYY-MM-DD, or YYYY-MM-DDTHH:MM:SS+HH:MM when the time matters");
            return null;
        }
    }

    /* ---------------------------------------------------------------- alt text --

       An image with no description is invisible to a screen reader, and 1.1.1
       is the most-reported failure in any accessibility audit -- but see
       reportWarnings above for why this reports rather than fails.

       Three shapes, because content/ writes images three ways and all three
       default to an empty description when the author says nothing:

         ![](chart.png)                     a plain Markdown image
         {{< img src="chart.png" >}}        the formatted-image shortcode, whose
                                            template emits alt="{{ .Get "alt" }}"
         {{< gallery >}}chart.png{{< /gallery >}}
                                            a gallery line, whose alt is its
                                            caption (the text after the first |)

       WHAT IS DELIBERATELY NOT FLAGGED: a hero `image:` in frontmatter. The
       templates derive its alt from the post title, so there is nothing for an
       author to write and nothing to warn about.

       Fenced code is skipped. Several posts document Markdown itself, and one
       of them has ![](...) inside a fence as its subject matter -- a warning
       there is a warning about a code sample, which is noise of exactly the
       kind that teaches people to ignore the report.
    */
    static final Pattern MD_IMAGE_NO_ALT = Pattern.compile("!\\[\\s*\\]\\(");
    static final Pattern IMG_SHORTCODE = Pattern.compile("\\{\\{<\\s*img\\s[^>]*>\\s*\\}\\}");
    static final Pattern IMG_SHORTCODE_ALT = Pattern.compile("\\balt\\s*=\\s*\"([^\"]*)\"");

    static List<String> checkImageAltText(Path dir, Set<Path> touched) throws IOException {
        List<String> warnings = new ArrayList<>();
        if (!Files.isDirectory(dir)) return warnings;

        try (Stream<Path> files = Files.walk(dir)) {
            for (Path file : files.filter(Frontmatter::isContentFile).sorted().toList()) {
                if (touched != null && !touched.contains(file.normalize())) continue;
                if (isPageResource(file)) continue;
                List<Integer> lines = imagesWithoutAlt(Files.readString(file),
                        file.toString().endsWith(".adoc"));
                if (lines.isEmpty()) continue;
                String where = lines.size() > 6
                        ? lines.subList(0, 6) + " and " + (lines.size() - 6) + " more"
                        : lines.toString();
                warnings.add(file + ": " + lines.size() + " image"
                        + (lines.size() == 1 ? "" : "s") + " with no description, on line"
                        + (lines.size() == 1 ? " " : "s ") + where.replace("[", "").replace("]", ""));
            }
        }
        return warnings;
    }

    static final Pattern POST_YEAR = Pattern.compile("content/posts/(\\d{4})/");

    /** Undescribed images per post year over the whole archive, whatever the scope, so the trend is visible in every run. */
    static void reportAltTextBacklog(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return;
        Map<String, Integer> byYear = new TreeMap<>();
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path file : files.filter(Frontmatter::isContentFile).toList()) {
                if (isPageResource(file)) continue;
                int n = imagesWithoutAlt(Files.readString(file), file.toString().endsWith(".adoc")).size();
                if (n == 0) continue;
                Matcher y = POST_YEAR.matcher(file.toString().replace('\\', '/'));
                byYear.merge(y.find() ? y.group(1) : "other", n, Integer::sum);
            }
        }
        int total = byYear.values().stream().mapToInt(Integer::intValue).sum();
        System.out.println("Images with no description, whole archive: " + total
                + (byYear.isEmpty() ? "" : " (" + byYear.entrySet().stream()
                        .map(e -> e.getKey() + ": " + e.getValue()).collect(java.util.stream.Collectors.joining(", ")) + ")"));
        String summary = System.getenv("GITHUB_STEP_SUMMARY");
        if (summary == null || summary.isBlank()) return;
        StringBuilder md = new StringBuilder("### Images with no description\n\n| Year | Images |\n|---|---|\n");
        byYear.forEach((k, v) -> md.append("| ").append(k).append(" | ").append(v).append(" |\n"));
        md.append("| **Total** | **").append(total).append("** |\n");
        Files.writeString(Path.of(summary), md.toString(), java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.APPEND);
    }

    /** `image::file.png[alt]` and the inline `image:file.png[alt]`. */
    static final Pattern ADOC_IMAGE = Pattern.compile("image::?[^\\[\\]\\s]+\\[([^\\]]*)\\]");

    /** Line numbers (1-based) of images carrying no description, body only. */
    static List<Integer> imagesWithoutAlt(String content) {
        return imagesWithoutAlt(content, false);
    }

    /**
     * As above, for either format. AsciiDoc writes an image as
     * `image::file.png[alt]` (block) or `image:file.png[alt]` (inline), where
     * the FIRST positional attribute is the alt text -- so `[]` and
     * `[,width=600]` are both undescribed.
     *
     * Worth having rather than leaving AsciiDoc out: /accessibility/ states a
     * standard for the whole site, and a check that quietly stops applying to
     * half the articles is a standard that quietly stops being true.
     */
    static List<Integer> imagesWithoutAlt(String content, boolean asciidoc) {
        List<Integer> lines = new ArrayList<>();
        String[] all = content.split("\\n", -1);

        boolean inFrontmatter = all.length > 0 && all[0].trim().equals("---");
        boolean inFence = false;
        boolean inGallery = false;
        String adocFence = null;

        for (int i = 0; i < all.length; i++) {
            String line = all[i];
            String trimmed = line.trim();

            if (inFrontmatter) {
                if (i > 0 && trimmed.equals("---")) inFrontmatter = false;
                continue;
            }
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) { inFence = !inFence; continue; }
            if (inFence) continue;

            // AsciiDoc's own delimited blocks, closed on an exact match the way
            // inertStripped does it -- an article ABOUT AsciiDoc shows an
            // `image::` macro inside a listing block, and that is an example,
            // not an undescribed image.
            if (asciidoc) {
                if (trimmed.matches("(-{4,}|\\.{4,})") && line.equals(trimmed)) {
                    if (adocFence == null) adocFence = trimmed;
                    else if (adocFence.equals(trimmed)) adocFence = null;
                    continue;
                }
                if (adocFence != null) continue;
            }

            // A gallery's items are one per line between the tags, and an item's
            // alt text is the caption after the first `|` (or the third field
            // when the two differ), so a bare filename means no description.
            if (trimmed.matches("\\{\\{<\\s*gallery.*?/?>\\s*\\}\\}")) {
                inGallery = !trimmed.endsWith("/>}}") && !trimmed.contains("{{< /gallery");
                continue;
            }
            if (trimmed.startsWith("{{< /gallery") || trimmed.startsWith("{{</gallery")) { inGallery = false; continue; }
            if (inGallery) {
                if (trimmed.isEmpty()) continue;
                String[] parts = trimmed.split("\\|", -1);
                boolean described = (parts.length > 1 && !parts[1].isBlank())
                        || (parts.length > 2 && !parts[2].isBlank());
                if (!described) lines.add(i + 1);
                continue;
            }

            if (MD_IMAGE_NO_ALT.matcher(line).find()) lines.add(i + 1);

            if (asciidoc) {
                Matcher adocImg = ADOC_IMAGE.matcher(line);
                while (adocImg.find()) {
                    // The first positional attribute, i.e. up to the first comma.
                    String attrs = adocImg.group(1);
                    String alt = attrs.split(",", -1)[0].trim();
                    if (alt.isBlank()) lines.add(i + 1);
                }
            }

            Matcher shortcode = IMG_SHORTCODE.matcher(line);
            while (shortcode.find()) {
                Matcher alt = IMG_SHORTCODE_ALT.matcher(shortcode.group());
                if (!alt.find() || alt.group(1).isBlank()) lines.add(i + 1);
            }
        }
        return lines;
    }

    /* ---------------------------------------------------------------------
       Post dates and scheduling
       ---------------------------------------------------------------------

       Scheduling a post is giving it a future `date:`. Hugo's `buildFuture` is
       false, so it is not built at all until that day -- no page, and no entry
       in any list, feed, sitemap or search index -- and the home page's "Coming
       soon" band reads it off disk in the meantime (partials/coming-soon.html).
       There is no `scheduled:` flag, and nothing to unset once it is out.

       TWO RULES, AND THE FIRST ONE IS WHY PUBLISHING A DRAFT WORKS AT ALL.

       1. A post's `date:` must match the <yyyy>/<mm>/<dd>/ folder it sits in.
          Publishing is a maintainer moving draft/<slug>/ into
          content/posts/<y>/<m>/<d>/, and the folder is the visible, obvious
          half of that -- but it is the `date:` Hugo actually publishes off. Move
          a draft into October and leave August in its frontmatter and the post
          does not get scheduled at all: it goes live at the next deploy, filed
          eight weeks back in the archive where nobody will see it, and every
          check passes. The folder is also how coming-soon.html finds pending
          posts cheaply (it only opens the day folders from today onwards), so a
          mismatched post is missing from "Coming soon" as well.

          Verified to hold across all 2163 posts in content/ before being
          required, the same way the required-field list was.

       2. A SCHEDULED post carries no time. The publish time is not the author's
          to choose: the site is static and only exists after a GitHub Actions
          run, so everything goes out on the one daily build
          (.github/workflows/publish-scheduled.yml, 07:00 UTC). A date-only post
          is midnight UTC, which gives that build seven hours of slack -- and it
          needs them, because Actions cron is best-effort and routinely late.

          So a time is not merely redundant, it silently MOVES the post:
          `date: "2026-09-05T09:00:00+00:00"` is still in the future when the
          07:00 build runs, so the article does not appear that morning and
          lands at whatever unrelated deploy happens next, possibly the
          following day. Nothing would report that; the post simply is not
          there. Hence a failure rather than a warning.

          Only FUTURE-dated posts are checked, because the imported archive
          carries a full WordPress timestamp on every one of its 2163 posts and
          those are history, not a schedule. A rule that cannot hold for what is
          already in the tree is one somebody switches off.

       Both quoted and unquoted dates are accepted. `date: "2026-09-05"` matches
       the archive and is what template/post.md shows, but a bare
       `date: 2026-09-05` is the same instant to Hugo and reads the same to a
       contributor, so rejecting it would be a rule with no failure behind it. */

    /**
     * A page bundle's own content file: `index.md` OR `index.adoc`.
     *
     * AsciiDoc articles are built exactly like Markdown ones -- same bundle
     * shape, same frontmatter, same folder rules -- so every check in this file
     * has to see them. Before this existed each check filtered on the literal
     * "index.md", which meant a .adoc post was not merely unchecked in one
     * place: it had NO required fields, NO date/folder agreement, NO clean-slug
     * rule and NO hero-weight limit, and nothing said so. A contributor writing
     * AsciiDoc would have had a quieter, laxer path through review than one
     * writing Markdown, which is the opposite of what adding a second format
     * should mean.
     *
     * Frontmatter is read the same way for both: readFrontmatter() and
     * frontmatterLine() key on the `---` fences, and an AsciiDoc page in Hugo
     * carries the identical YAML block.
     */
    static boolean isIndexFile(Path p) {
        String n = p.getFileName().toString();
        return n.equals("index.md") || n.equals("index.adoc");
    }

    /**
     * Any content file Hugo will build a page from: Markdown or AsciiDoc.
     * Used by the checks that walk a whole tree rather than a bundle.
     */
    static boolean isContentFile(Path p) {
        String n = p.toString();
        return n.endsWith(".md") || n.endsWith(".adoc");
    }

    /** As isIndexFile, plus the `_index.md`/`_index.adoc` a branch bundle uses. */
    static boolean isAnyIndexFile(Path p) {
        String n = p.getFileName().toString();
        return isIndexFile(p) || n.equals("_index.md") || n.equals("_index.adoc");
    }

    static final Pattern DATE_ONLY = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    static List<String> checkPostDates(Path postsDir) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(postsDir)) return problems;
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        try (Stream<Path> files = Files.walk(postsDir)) {
            for (Path file : files.filter(Frontmatter::isIndexFile).sorted().toList()) {
                String raw = frontmatterLine(file, "date");
                if (raw == null) continue;

                LocalDate date;
                try {
                    date = LocalDate.parse(raw.substring(0, Math.min(10, raw.length())));
                } catch (DateTimeParseException | IndexOutOfBoundsException e) {
                    problems.add(file + ": date '" + raw + "' is not a date Hugo can read"
                            + " -- a post is dated YYYY-MM-DD");
                    continue;
                }

                // content/posts/undated/ has no day folder to agree with, and is
                // the one place a post legitimately has none.
                String folder = folderDate(postsDir, file);
                if (folder != null && !folder.equals(date.toString())) {
                    problems.add(file + ": date " + date + " does not match its folder (" + folder + ")."
                            + " Hugo publishes off the DATE, so this post goes out on " + date
                            + ", not on " + folder + ". Set the date to \"" + folder + "\" to schedule it,"
                            + " or move the bundle to content/posts/" + date.toString().replace('-', '/') + "/.");
                }

                // Which posts rule 2 applies to is decided on the DAY, so a post
                // going out this morning is never half-checked: it is either in
                // the future (scheduled, and the rule binds) or it is not.
                // Comparing instants would make the answer depend on what time
                // of day the check happened to run.
                if (date.isAfter(today) && !DATE_ONLY.matcher(raw).matches()) {
                    problems.add(file + ": scheduled post carries a time (date: " + raw + ")."
                            + " Write the day only -- date: \"" + date + "\" -- because every post"
                            + " publishes at the one daily build (07:00 UTC) and a time later than"
                            + " that silently holds the post back past its own date.");
                }
            }
        }
        return problems;
    }

    /** `content/posts/2026/09/05/<slug>/index.md` -> "2026-09-05", else null. */
    static String folderDate(Path postsDir, Path index) {
        Path rel = postsDir.relativize(index);              // <y>/<m>/<d>/<slug>/index.md
        if (rel.getNameCount() != 5) return null;
        String date = rel.getName(0) + "-" + rel.getName(1) + "-" + rel.getName(2);
        if (!DATE_ONLY.matcher(date).matches()) return null;
        try {
            return LocalDate.parse(date).toString();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * A frontmatter value as it is WRITTEN, quotes stripped -- where
     * readFrontmatter gives it as YAML understood it.
     *
     * Needed because SnakeYAML erases the distinction this check exists to
     * police: unquoted `2026-09-05` and unquoted `2026-09-05T09:00:00+00:00`
     * both arrive as a java.util.Date, so the parsed value cannot say whether
     * the author wrote a time. It also stops at the closing `---`, which is not
     * defensive tidiness -- content/posts/2025/10/01/jc-ai-newsletter-6/index.md
     * has eleven `date:` lines in its BODY at column 0.
     */
    static String frontmatterLine(Path file, String key) throws IOException {
        List<String> lines = Files.readAllLines(file);
        if (lines.isEmpty() || !lines.get(0).startsWith("---")) return null;
        for (int i = 1; i < lines.size(); i++) {
            if (lines.get(i).startsWith("---")) break;
            if (!lines.get(i).startsWith(key + ":")) continue;
            String v = lines.get(i).substring(key.length() + 1).trim();
            if (v.length() >= 2 && ((v.startsWith("\"") && v.endsWith("\""))
                    || (v.startsWith("'") && v.endsWith("'")))) {
                v = v.substring(1, v.length() - 1).trim();
            }
            return v.isBlank() ? null : v;
        }
        return null;
    }

    static Map<String, Object> readFrontmatter(Path file) throws IOException {
        String content = Files.readString(file);
        if (!content.startsWith("---")) return null;
        int end = content.indexOf("\n---", 3);
        if (end < 0) return null;
        String yamlBlock = content.substring(3, end).trim();
        Yaml yaml = new Yaml();
        Object loaded = yaml.load(yamlBlock);
        return loaded instanceof Map ? (Map<String, Object>) loaded : null;
    }

    static String stripExt(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot > 0 ? filename.substring(0, dot) : filename;
    }

    /* ---------------------------------------------------------------------
       Raw HTML that can execute
       ---------------------------------------------------------------------

       hugo.toml sets `[markup.goldmark.renderer] unsafe = true`, which is what
       lets 2000 imported WordPress posts keep their tables, their <details>
       blocks and their video embeds. It also means raw HTML in a markdown body
       reaches the page as MARKUP -- so a merged pull request could carry a
       <script>, and the site has no server-side layer left to catch it.

       That is the honest shape of the security model after the WordPress
       migration: nothing can be exploited remotely, and the remaining path onto
       the live site is a maintainer merging something. This check makes PR
       review a control with teeth rather than a matter of someone noticing.

       THE LIST IS EVIDENCE, NOT IMAGINATION. Every pattern below was counted
       across all 2153 published posts, outside code blocks, before being made a
       failure -- the same standard checkRequired's fields were held to. All of
       them are zero:

         <script>          0   (the single textual hit is an escaped \<script\>
                                in prose about a JSF issue -- literal text)
         on*= handlers     0
         <form>            0
         <base>            0
         <meta refresh>    0
         <object>/<embed>  0   (5 hits, all inside a ```xml fence in a post
                                about migrating Java applets)
         javascript: url   0   (1 hit, inside a ```java fence in a post about
                                CVE-2022-33980 -- a string in a code sample)

       So this fails the check rather than warning. Nothing in the archive has to
       be fixed to turn it on, and a new occurrence is by construction something
       nobody has written here in five years of publishing.

       <iframe> is deliberately NOT here: there are 32 across 24 posts (Vimeo,
       Speaker Deck, Apple Podcasts, a Kindle preview), so it is a normal thing
       for an author to write and failing on it would block ordinary work. It is
       a warning instead -- see checkEmbeds.

       CODE IS EXCLUDED, AND THAT IS NOT A LOOPHOLE. A fenced block reaches the
       reader through render-codeblock.html's `htmlEscape .Inner | safeHTML`, and
       an inline span is escaped by Goldmark, so <script> inside either renders
       as visible text and cannot execute. Excluding them is therefore exactly
       correct rather than a gap: the check asks "does this become markup?", and
       in a code block the answer is no. This is also why a post whose SUBJECT is
       XSS can still be published -- it just has to fence its samples, which is
       what CONTRIBUTING.md already asks for.

       Indented code blocks are deliberately NOT excluded. Every legitimate hit
       in the archive is in a fence, so excluding them buys nothing -- and it
       would cost something real, because four spaces inside a list item is a
       paragraph continuation rather than a code block, so treating any indented
       line as inert would hand back the exact hole this closes.

       It runs over content/ AND draft/, unscoped by --changed-since. A security
       check that only looks at a diff is one a re-scrape can walk around:
       transfer/Posts.java rebuilds post bodies from the live WordPress site, so
       the archive is not a fixed quantity until the scrapers are deleted at
       cutover. It costs ~2 seconds over 2200 files. */
    record HtmlRule(String label, Pattern pattern, String why) {}

    static final List<HtmlRule> EXECUTABLE_HTML = List.of(
            new HtmlRule("<script>", Pattern.compile("<script\\b", Pattern.CASE_INSENSITIVE),
                    "runs arbitrary JavaScript on foojay.io"),
            new HtmlRule("inline event handler",
                    Pattern.compile("<[a-z][^>]{0,300}?\\son(?:click|error|load|mouseover|mouseenter|focus|blur|submit|change|toggle|animationend)\\s*=",
                            Pattern.CASE_INSENSITIVE),
                    "runs arbitrary JavaScript on foojay.io"),
            new HtmlRule("javascript: URL",
                    Pattern.compile("(?:\\]\\(|(?:href|src|action)\\s*=\\s*[\"']?)\\s*javascript:", Pattern.CASE_INSENSITIVE),
                    "runs arbitrary JavaScript when the reader clicks"),
            new HtmlRule("<form>", Pattern.compile("<form\\b", Pattern.CASE_INSENSITIVE),
                    "collects reader input under foojay.io's name"),
            new HtmlRule("<base>", Pattern.compile("<base\\b", Pattern.CASE_INSENSITIVE),
                    "silently repoints every relative link and image on the page"),
            new HtmlRule("<meta http-equiv=refresh>",
                    Pattern.compile("<meta[^>]{0,200}?http-equiv\\s*=\\s*[\"']?\\s*refresh", Pattern.CASE_INSENSITIVE),
                    "redirects the reader off the page"),
            new HtmlRule("<object>/<embed>", Pattern.compile("<(?:object|embed)\\b", Pattern.CASE_INSENSITIVE),
                    "loads and runs a third-party plugin object"));

    static List<String> checkRawHtml(Path dir) throws IOException {
        List<String> problems = new ArrayList<>();
        if (!Files.isDirectory(dir)) return problems;
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path file : files.filter(Frontmatter::isContentFile).toList()) {
                String[] lines = inertStripped(Files.readString(file),
                        file.toString().endsWith(".adoc")).split("\n", -1);
                for (int i = 0; i < lines.length; i++) {
                    for (HtmlRule rule : EXECUTABLE_HTML) {
                        if (rule.pattern().matcher(lines[i]).find()) {
                            problems.add(file + ":" + (i + 1) + ": raw " + rule.label()
                                    + " in article text -- " + rule.why()
                                    + ". If this is a code SAMPLE, put it in a "
                                    + (file.toString().endsWith(".adoc") ? "---- listing block" : "``` fenced block")
                                    + " (it will render as text and this check will pass).");
                        }
                    }
                }
            }
        }
        return problems;
    }

    /* <iframe> is real and ordinary here -- 32 of them across 24 posts. But it
       is also the one embed shape that can host a full page from somewhere else,
       so a reviewer should look at the host rather than scroll past it. Reported
       with that host extracted, so the whole judgement is on one line.

       Scoped to --changed-since like the alt-text warnings: the 24 existing ones
       are a fact about the archive, not about anyone's pull request. */
    static final Pattern IFRAME = Pattern.compile("<iframe\\b[^>]{0,600}?src\\s*=\\s*[\"']([^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE);

    static List<String> checkEmbeds(Path dir, Set<Path> touched) throws IOException {
        List<String> warnings = new ArrayList<>();
        if (!Files.isDirectory(dir)) return warnings;
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path file : files.filter(Frontmatter::isContentFile).toList()) {
                if (touched != null && !touched.contains(file.normalize())) continue;
                String[] lines = inertStripped(Files.readString(file),
                        file.toString().endsWith(".adoc")).split("\n", -1);
                for (int i = 0; i < lines.length; i++) {
                    Matcher m = IFRAME.matcher(lines[i]);
                    while (m.find()) {
                        String src = m.group(1);
                        String host = src.replaceFirst("^https?://", "").replaceFirst("^//", "")
                                .replaceFirst("[/?#].*$", "");
                        warnings.add(file + ":" + (i + 1) + ": <iframe> embedding "
                                + (host.isBlank() ? src : host)
                                + " -- confirm the host is one we mean to give a frame of foojay.io.");
                    }
                }
            }
        }
        return warnings;
    }

    /* Everything that CANNOT become markup, blanked so the scanners above see
       only what actually reaches the page as HTML. Lines are preserved (blanked
       rather than removed) so a reported line number still points at the file.

       Four things, each for its own reason:
         - FRONTMATTER, because Go's html/template escapes every value it renders
           into a tag -- a `description:` holding a <script> becomes text in the
           meta tag, not a script. It is not a vector, and scanning it would fail
           a post for quoting one.
         - FENCED CODE, which render-codeblock.html escapes (see above).
         - INLINE CODE SPANS, which Goldmark escapes.
         - BACKSLASH ESCAPES, because \<script\> is markdown for the literal
           characters. This is not hypothetical -- it is the only <script> string
           in the whole archive.

       AND, IN AN ASCIIDOC FILE, ITS DELIMITED BLOCKS. `----` (listing) and
       `....` (literal) are asciidoctor's fenced code, and it escapes their
       contents exactly as render-codeblock.html does -- but they are not
       backticks, so without this an .adoc article whose Java sample contains
       `<script>` or an onclick= attribute would be reported as executable HTML
       and the pull request would fail on a code example. A false positive on a
       security gate is worse than it sounds: it trains the next person to
       argue with the gate.

       `++++` (passthrough) is deliberately NOT stripped. That block is the one
       place AsciiDoc emits raw, unescaped HTML, which makes it the exact thing
       these rules exist to look at. */
    static String inertStripped(String markdown) {
        return inertStripped(markdown, false);
    }

    static String inertStripped(String markdown, boolean asciidoc) {
        String[] lines = markdown.split("\n", -1);
        StringBuilder out = new StringBuilder();
        boolean inFrontmatter = lines.length > 0 && lines[0].trim().equals("---");
        String fence = null;          // the open fence's run of ` or ~, if any
        int fenceIndent = 0;
        String adocFence = null;      // the open `----`/`....` delimiter, if any

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.stripLeading();
            int indent = line.length() - trimmed.length();

            if (inFrontmatter) {
                if (i > 0 && trimmed.equals("---")) inFrontmatter = false;
                out.append('\n');
                continue;
            }
            if (asciidoc) {
                // A delimiter line is the run and nothing else. Four or more,
                // which is what keeps `---` (frontmatter) and a `...` ellipsis
                // out of it.
                boolean delim = trimmed.matches("(-{4,}|\\.{4,})") && line.equals(trimmed);
                if (delim) {
                    // EXACT match to close, which is asciidoctor's own rule and
                    // is what lets a block be nested inside a longer one -- the
                    // shape an article explaining AsciiDoc necessarily uses to
                    // show a `----` block inside a `------` one. Closing on any
                    // delimiter would end the outer block at the inner one and
                    // hand the rest of the example to the scanners as prose.
                    if (adocFence == null) adocFence = trimmed;
                    else if (adocFence.equals(trimmed)) adocFence = null;
                    out.append('\n');
                    continue;
                }
                if (adocFence != null) {
                    out.append('\n');
                    continue;
                }
            }
            Matcher f = Pattern.compile("^(`{3,}|~{3,})").matcher(trimmed);
            if (f.find() && indent <= 3 + fenceIndent) {
                String run = f.group(1);
                if (fence == null) {
                    // An opening fence may carry an info string; a closing one may not.
                    fence = run.substring(0, 1).repeat(run.length());
                    fenceIndent = indent;
                    out.append('\n');
                    continue;
                }
                if (run.charAt(0) == fence.charAt(0) && run.length() >= fence.length()
                        && trimmed.substring(run.length()).isBlank()) {
                    fence = null;
                    fenceIndent = 0;
                    out.append('\n');
                    continue;
                }
            }
            if (fence != null) {            // inside a fenced block
                out.append('\n');
                continue;
            }
            // Backslash-escaped punctuation is literal text, then inline spans.
            String cleaned = line.replaceAll("\\\\[<>&\"'\\\\]", " ")
                                 .replaceAll("`[^`]*`", " ");
            out.append(cleaned).append('\n');
        }
        return out.toString();
    }


    /* ---------------------------------------------------------------------
       GitHub annotations
       ---------------------------------------------------------------------

       Printing to stdout puts every finding inside a collapsed step of a
       workflow log, which is three clicks from the pull request and scrolls
       past. That is the same failure the embed warnings had when they shared a
       truncated list -- a finding nobody reaches is not a finding -- one level
       further out.

       A `::warning file=,line=::` workflow command instead renders as an
       ANNOTATION: GitHub attaches it to that file and line and shows it inline
       in the Files changed tab, exactly where a reviewer is already looking,
       and again on the run summary.

       IT IS NOT A PULL REQUEST COMMENT, AND DELIBERATELY SO. Posting a comment
       needs `pull-requests: write`, and pr-check.yml runs on `pull_request` with
       no permissions block -- so a pull request from a FORK carries a read-only
       token and the comment call would fail. Forks are how first-time authors
       submit (CONTRIBUTING.md tells them to), so comments would break for
       exactly the contributors this is meant to help. Annotations come from the
       log stream, need no token and no permission, and work identically for a
       fork. Nothing has to be granted for this to work.

       Derived, not configured: GITHUB_ACTIONS is set by the runner, so a local
       run prints the human-readable lines it always did and CI additionally
       emits the commands. There is no flag to pass and none to forget.

       Note GitHub displays a limited number of annotations per type per step
       (10 at the time of writing), which is another reason --changed-since
       scoping matters: a scoped run has a handful, an unscoped one has 951.
       The plain-text list above stays complete either way. */
    static final boolean ON_GITHUB = System.getenv("GITHUB_ACTIONS") != null;
    static final Pattern FILE_LINE = Pattern.compile("^([^\\s:][^:]*\\.(?:md|toml|yaml|yml|json))(?::(\\d+))?:\\s*(.*)$",
            Pattern.DOTALL);

    /** Emits one `::kind file=,line=::` command, deriving the file and line from
     *  the message's own `path:line:` prefix -- which every check already writes,
     *  so no check had to change to gain an annotation. A message that does not
     *  start with one is still emitted, just without a file attached. */
    static void annotate(String kind, String message) {
        if (!ON_GITHUB) return;
        Matcher m = FILE_LINE.matcher(message);
        // A newline would terminate the workflow command early; %0A is its escape.
        if (m.matches()) {
            System.out.println("::" + kind + " file=" + m.group(1)
                    + (m.group(2) != null ? ",line=" + m.group(2) : "")
                    + "::" + m.group(3).replace("\n", "%0A"));
        } else {
            System.out.println("::" + kind + "::" + message.replace("\n", "%0A"));
        }
    }

}
