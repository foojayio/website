---
title: "Making the Build Enforce the Rules When an AI Writes Most of Your Java"
date: "2026-12-10"
description: "How a large JavaFX codebase written mostly by Claude Code stays in shape: NullAway, architecture tests, fail-before checks and performance budgets."
authors:
  - "adrian-de-leon"
image: "preview.jpg"
categories:
  - "Java Core"
  - "JavaFX"
  - "AI"
  - "Testing"
related_posts:
  - "reviewing-ai-generated-code"
  - "enforce-java-module-boundaries-with-modulith-rules"
  - "introduction-to-error-prone-how-to-catch-bugs-at-compile-time"
  - "one-yaml-model-for-spring-boot-architecture-ai-coding-bi"
---

[Editora](https://editora-project.dev) is an open-source programmer's editor built on JDK 25, JavaFX 27 and
RichTextFX. It has grown to roughly 700k lines of Java in about six months, and more than 90% of its non-merge
commits are co-authored by [Claude Code](https://claude.com/claude-code).

An agent reads the project's instructions at the start of every session and follows them most of the time, but
sooner or later it skips a rule that exists only in a Markdown file. So the rules that matter in Editora are also
checks in the build, and breaking one turns the build red.

Below are the Java parts of that setup and the code behind them. Nothing here is specific to AI-written code. It
matters more when most of the code arrives faster than anyone can read every line.

## NullAway and JSpecify

Every package in Editora is annotated `@NullMarked` with [JSpecify](https://jspecify.dev/), and
[NullAway](https://github.com/uber/NullAway) runs inside [Error Prone](https://errorprone.info/) at error level:

```java
@NullMarked
package com.editora.editor;

import org.jspecify.annotations.NullMarked;
```

The compiler arguments in the Maven build (trimmed to the NullAway part):

```xml
<arg>-XDcompilePolicy=simple</arg>
<arg>--should-stop=ifError=FLOW</arg>
<arg>-Xplugin:ErrorProne -XepDisableAllWarnings
     -Xep:NullAway:ERROR
     -XepOpt:NullAway:OnlyNullMarked=true
     -XepOpt:NullAway:JSpecifyMode=true
     -XepOpt:NullAway:ExcludedFieldAnnotations=javafx.fxml.FXML</arg>
```

`OnlyNullMarked` leaves a package unchecked until its `package-info.java` says `@NullMarked`, which is how the
codebase was moved over one package at a time. Today every package is marked, a test fails when a new package
isn't, and there are no `@SuppressWarnings("NullAway")` in the main code.

`ExcludedFieldAnnotations=javafx.fxml.FXML` is the JavaFX-specific part: `FXMLLoader` injects `@FXML` fields
after construction, so NullAway shouldn't treat them as uninitialized.

Error Prone's warning-level checks are off, because there were thousands of hits and nearly all of them were
style. The bug-class checks among them are promoted to errors one at a time, once their existing hits are fixed:
non-atomic `volatile` updates, locale-dependent case folding (`StringCaseLocaleUsage`), a collection modified
inside its own enhanced `for` loop, and a couple dozen more.

## Architecture tests

The architecture rules are ordinary JUnit 5 tests tagged `guard`. They read the source tree as text, so they're
fast, need no extra library, and run on every build.

The most important one says the editor core never depends on the UI. It finds every `com.editora.<package>.`
reference under `editor/`, with comments stripped, and checks it against an allowlist (trimmed):

```java
@Tag("guard")
class PackageDependencyTest {

    private static final Path SOURCE_ROOT = Path.of("src/main/java/com/editora");

    /** com.editora.<package>. : the first segment is the top-level package. */
    private static final Pattern REFERENCE =
            Pattern.compile("\\bcom\\.editora\\.([a-z][a-z0-9]*)\\.");

    private static final Pattern COMMENTS =
            Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);

    private static final Set<String> EDITOR_MAY_REFERENCE = Set.of(
            "completion", "config", "i18n", "markdown", "text" /* , ... */);
```

The allowlist doesn't describe an ideal design. It records what the editor depends on today, so a new dependency
can't slip in unnoticed. Adding one means editing this file in the same pull request and saying why.

Scanning text with regular expressions keeps the guard short, at a small cost: the comment pattern doesn't know
about string literals, so a `"/*"` inside a string could hide a reference that follows it. That's rare enough in
practice to accept, and a comment next to the pattern says so. A guard that had to be exact would parse the code
instead.

Another guard keeps tests from sleeping. A `Thread.sleep` in a test is either too short on a slow CI runner
(a flaky test) or too long everywhere (a slow suite), so the rule is to wait for the thing itself:

```java
@Tag("guard")
class NoSleepInTestsTest {

    private static final Pattern SLEEP = Pattern.compile("\\bThread\\s*\\.\\s*sleep\\s*\\("
            + "|\\b(?:TimeUnit\\s*\\.\\s*)?(?:NANOSECONDS|MICROSECONDS|MILLISECONDS|SECONDS|MINUTES|HOURS|DAYS)"
            + "\\s*\\.\\s*sleep\\s*\\("
            + "|\\bpark(?:Nanos|Until)\\s*\\("
            + "|^\\s*import\\s+static\\s+java\\.lang\\.Thread\\s*\\.\\s*(?:sleep|\\*)\\s*;"
            + "|^\\s*import\\s+static\\s+java\\.util\\.concurrent\\.locks\\.LockSupport\\s*\\.\\s*(?:park\\w*|\\*)\\s*;");

    @Test
    void noTestSleeps() throws Exception {
        // Walks src/test/java and fails with file:line for every match.
    }
}
```

The last two alternatives catch a static import. After `import static java.lang.Thread.sleep;`, a bare
`sleep(10)` looks like any method call, so the guard fails on the import line instead. A second test in the same
class feeds it every form it has to catch, and the lines it has to leave alone, such as the `TimeUnit.SECONDS`
imports used for timeouts.

Dozens of these guards cover things like a maximum source file size, every UI string existing in all eight
message catalogs, and Javadoc placement. Most are a few dozen lines, and they're quick to write.

## The fail-before check

Editora's rule is that every bug fix ships with a regression test that fails before the fix and passes after it.
The second half is easy to check. The first half is what an agent (or a person in a hurry) gets wrong: it's easy
to write a test that passes with the fix and would also have passed without it.

So a CI job checks it. For a pull request whose title or branch says it's a fix, `scripts/ci/fail-before.sh`
takes the test classes the change adds or edits, puts them in a scratch worktree on top of the base commit's
code, runs them there, and fails the job if they all pass (simplified):

```bash
# The code before the fix: the base commit's sources, without what the change added.
git worktree add --detach --quiet "$tree" HEAD
cd "$tree"
git checkout --quiet "$base" -- src/main
awk -F'\t' '$1 == "A" && $2 ~ /^src\/main\// { print $2 }' "$work/changes.txt" \
  | xargs -r rm -f --
```

The job had a gap of its own, found recently. A fix to the screenshot scripts came with a test that parses those
scripts, and the job said the test passed on the old code, which was true: it only rolled back `src/main`, so
the "before" tree still had the fixed scripts. The job now rolls back scripts, workflows and the user guide too.

A test that doesn't compile against the old code (because it calls a helper the fix added) is reported as
inconclusive, so a good fix isn't failed for it.

## Performance budgets

Timing tests are noisy on shared CI runners, so the per-pull-request performance gate in Editora measures counts
instead: frames the JavaFX scene had a change to draw per keystroke, bytes the FX thread allocated, live heap per
open tab, buffers and timers still reachable after a tab closes. Those numbers come out the same on a fast laptop
and a busy CI runner.

Each budget is the value measured on `master` when it was set, plus headroom, written down next to the
measurement (trimmed):

```java
@Tag("fx")
class PerfBudgetFxTest {

    /** Frames with a scene change to draw, per paced keystroke in a 2,000-line Java file. */
    static final double TYPING_FRAMES_PER_KEY = 1.25;

    /** Kilobytes the FX thread allocates per paced keystroke, warm JIT. */
    static final double TYPING_FX_ALLOC_KB_PER_KEY = 2_700;

    /** Frames a focused, untouched editor draws in 10 s: the caret blink, nothing else. */
    static final double IDLE_FRAMES_PER_10S = 24;
```

A change that needs a higher budget raises it in the same pull request, with an A/B table against `master`
explaining why. When a change improves a number, its budget is lowered to match. These budgets exist because a review
found that frames per keystroke had nearly doubled and heap per tab had doubled, without anyone noticing.

## The AOT cache

The packaged builds use the AOT cache from [JEP 483](https://openjdk.org/jeps/483). JDK 25's
[JEP 514](https://openjdk.org/jeps/514) makes training a single step: run the app once with
`-XX:AOTCacheOutput` and the JVM records and writes the cache when it exits.

Editora's build does that after `jpackage` has made the app image. A small Java script launches the GUI against
the image's own runtime, so the cached classes match the shipped runtime exactly, renders one frame, and exits
(simplified):

```java
List<String> cmd = List.of(
        java,                                  // the app image's own runtime
        "-Xmx2g", "-Xms64m", "-XX:+UseG1GC",   // mirror the launcher, so the cache matches
        "-Dprism.order=es2,sw",                // no dependency on the build machine's GPU
        "-Deditora.aotTrainExit=true",         // render one frame, then exit
        "-XX:+UnlockDiagnosticVMOptions", "-XX:-AOTAdapterCaching",
        "-XX:AOTCacheOutput=" + aot,           // <app image>/lib/app/editora.aot
        "-m", module);
```

The launcher's options then point at it:

```xml
<javaOption>-XX:+UnlockDiagnosticVMOptions</javaOption>
<javaOption>-XX:-AOTAdapterCaching</javaOption>
<javaOption>-XX:AOTCache=$APPDIR/editora.aot</javaOption>
```

Training is best-effort: if a build machine can't show a window, the build goes on and the app ships without the
cache, which only means a normal, uncached start.

On the machine it was measured on, the first paint dropped from about 1.7 s without the cache to about 1.0 s with
it. The `-AOTAdapterCaching` flag is there because cached adapter code is compiled for the build machine's CPU: a
cache trained on a CI runner with AVX-512 could trip up a desktop without it. Dropping just the adapters kept
the whole startup win.

## Gaps

Classes keep growing. Left alone, an agent adds the next method to whichever class already knows the most. A
source file size cap enforced by a guard test stops the worst of it, and split passes have broken up the largest
classes, but a couple dozen files are still over 3,000 lines.

The checks also don't replace reading the code. Structured reviews of one subsystem at a time (the debugger, the
plugin system, the MCP server, Git) keep finding real bugs. Each fix then gets a regression test, so that bug
can't quietly return.

## Source

Editora is MIT-licensed, with installers for Linux, macOS and Windows that bundle their own runtime. The checks
described here are all in the repository:

- [Editora on GitHub](https://github.com/adriandeleon/Editora): the guard tests are under
  `src/test/java/com/editora/` (`PackageDependencyTest`, `NoSleepInTestsTest`), the performance gate is
  `PerfBudgetFxTest`, and `scripts/ci/fail-before.sh` is the regression-test check.
- [editora-project.dev](https://editora-project.dev) has downloads and the user guide.
- [The announcement post](https://www.adeleon.dev/blog/editora/) covers what the editor itself does.
