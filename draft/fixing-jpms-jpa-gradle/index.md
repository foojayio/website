---
# ============================================================================
#  New foojay.io article — starter template
# ----------------------------------------------------------------------------
#  HOW TO USE
#   1. Copy this file to  draft/<your-article-slug>/index.md
#      (yes, it gets renamed to index.md — the FOLDER name is the URL slug)
#      Name the folder with the URL slug you want, e.g. draft/my-great-article/.
#      That folder name becomes the URL: /today/my-great-article/  (no `slug`
#      frontmatter needed — the folder name is the slug). A maintainer moves it
#      into content/posts/<year>/<month>/<day>/ when it is published, so you
#      never have to pick that path yourself. See draft/README.md.
#   2. Fill in the frontmatter below, write the article, and drop any images
#      into the SAME folder next to this file.
#   3. See `categories.md` (next to this file) for the list of existing
#      categories. Don't copy it into your own folder — it's just a reference.
#      `README.md` there lists every starter template.
#   4. Optional preview: see "Running the site locally" in the repo README.md
#      (draft/ is not built; `hugo server --buildFuture` works with a future date).
# ============================================================================

# Article title. Rendered as the page H1 — do NOT repeat it as a "# " heading in
# the content (start your sections at "## "). 
# Required.
title: "Fixing JPMS Encapsulation Errors in Gradle JPA Builds Without Touching module-info.java"

# Publish date, as a plain day: YYYY-MM-DD.
#
# LEAVE THIS AS IT IS unless you want your article out on a particular day. A
# maintainer sets it when the article is published, and moves your folder into
# content/posts/<year>/<month>/<day>/ to match, so you never have to pick either.
#
# DON'T ADD A TIME. Foojay is a static site: it only exists after a build, and
# there is one scheduled build a day, at 07:00 UTC. That is when articles go
# out, and a time here cannot make it earlier. It can make it LATER -- a post
# dated 09:00 is still in the future when the 07:00 build runs, so it misses
# that morning and turns up whenever the site next happens to be rebuilt, which
# might be the following day. The PR check rejects a time on a future date for
# exactly that reason.
#
# A date in the FUTURE schedules the article: it is not published and not 
# searchable until that morning. Until then, it appears in
# "Coming soon" on the home page, by title, date and author.
date: "2026-01-01"

# Optional: set when you substantially revise the article later. Shown as
# "Updated <date>" in the header once it is a week or more after `date`.
# updated: "2026-01-02"

# One or two sentences (keep it below 160 characters). 
# Shown on cards/listings and used for SEO and social previews. 
# Required.
description: "Run build-time JPA bytecode enhancement, schema validation, and JPQL linting on modular Java projects without weakening module-info.java."

# Author slug(s): the FOLDER name of your author profile in content/authors/
# (e.g. content/authors/jane-doe/  ->  "jane-doe"). One or more.
# Every post needs at least one author. If you don't have a profile
# yet, copy template/author.md to that folder and include it in the same PR.
# Required.
authors:
  - "yannick-ebongue"

# Preview / hero image. Put the file in THIS folder and reference it by name.
# It is your article's card on the home page and in the article overviews, and
# the picture that shows when your post is shared on social media.
#
# BEST FORMAT: 1600 x 900 (16:9), JPEG, under 300 KB.
#   - 16:9 is exactly the big card on the home page, and it crops cleanly to
#     the smaller cards and the social preview (both 1.91:1). All of those
#     crop from the CENTRE outwards, so keep whatever has to stay readable --
#     text, logos, faces -- away from the edges.
#   - 1600 px wide is for the social preview, which wants at least 1200. The
#     site itself never needs more, so bigger only costs your readers time.
#     Anything over 2 MB fails the pull request check.
#   - JPEG for photos and screenshots. PNG only for hard-edged line art that
#     JPEG makes look fuzzy. Not SVG: social platforms will not render one, so
#     your post would preview with the generic Foojay card instead of your
#     image.
#   - A STILL image: the card and the social preview do not animate. Point this
#     at a still frame and put the animated version in the article body.
#   - A SOLID background, not a transparent one. Cards paint their own colour
#     behind the image and dim it slightly in dark mode, so a transparent logo
#     can disappear.
# You do not write a description for this image -- the site derives one.
# Required.
image: "cover.jpg"

# Categories (see categories.md for the existing list — prefer existing ones). 
# Required.
categories:
  - "Developer Tools"
  - "Gradle"
  - "Jakarta EE"
  - "Java Core"

# Slugs (folder names) of related foojay articles to show at the bottom. 
# They are grouped per 3 on the page, so 3 or 6 is best. But this isn't a hard limit.
# Optional.
related_posts: []

# Advanced / Optional:
# slug: "override-url-slug"   # only to make the URL differ from the folder name
# canonical: "https://example.com/original/"  # only if first published elsewhere
---

Migrating enterprise Java apps to the Java Platform Module System (JPMS) often breaks build-time Jakarta Persistence (JPA) tooling—such as Hibernate bytecode enhancement and schema validation—which rely on deep reflection (`Field.setAccessible(true)`) and standard classpath structures. 

Using a `module-info.java` file typically leads to two main challenges:
1. **Encapsulation Blockades (`InaccessibleObjectException`):** Hibernate fails unless you add open directives to your production `module-info.java`, which weakens your module boundaries.
2. **Global Process Fork Overhead:** Running subprojects in forked JVM processes (`processIsolation`) preserves boundaries but adds startup latency to traditional classpath modules.

This guide explores how **JPersist** resolves these issues by combining hybrid Gradle worker isolation with bytecode-level `ModuleDescriptor` inspection.

## Hybrid Execution Isolation (`JPMSWorkerSupport`)

JPersist dynamically selects worker isolation based on whether a target source set is modular (checked via the presence of `module-info.class` in the compiled classes directory):

* **Non-Modular Projects:** Uses `classLoaderIsolation` in-process to avoid JVM startup overhead.
* **Modular Projects (JPMS):** Uses hermetic `processIsolation`, mapping user classes to `--module-path` while keeping Gradle worker files on the classpath.

## Dynamic `ModuleDescriptor` Inspection & `--add-opens` Injection

Rather than forcing developers to manually declare entity package openings inside `module-info.java`, `JPMSWorkerSupport` parses the compiled `module-info.class` binary using `java.lang.module.ModuleDescriptor` prior to launching the worker JVM. It then dynamically injects scoped `--add-opens` flags exclusively into the forked build-time worker process, keeping production `module-info.java` descriptors clean while granting temporary reflective access to build tools.

## Dual-Layer SPI Resolution (`ModuleLayer` vs. `ClassLoader`)

The SPI resolution layer adapts between modular runtimes (using `ServiceLoader.load(ModuleLayer.boot(), serviceType)`) and legacy classpaths (falling back to `Thread.currentThread().contextClassLoader`).

## Fine-Tuning Provider Behavior Across the Configuration Cache

Custom provider settings such as SQL dialects and naming strategies can be passed via Gradle's `@Input @Optional MapProperty<String, Object>` configuration blocks.

## Try It in Your Gradle Build

All JPersist plugins are Configuration Cache-compliant and published on the Gradle Plugin Portal. Applying the Hibernate aggregate plugin configures `persistence.xml` generation, static metamodel generation, bytecode enhancement, entity model linting, JPQL validation, and GraalVM native-image metadata:

```groovy
plugins {
    id 'io.github.jpersist.hibernate-persistence' version '1.10.0'
}

dependencies {
    jpa platform('org.hibernate.orm:hibernate-platform:6.6.56.Final')
    implementation 'org.hibernate.orm:hibernate-core'
}

// Required for JPMS projects when static metamodel generation is enabled:
// prevents @Generated from requiring `requires static java.compiler;` in module-info.java
tasks.withType(JavaCompile).configureEach {
    options.compilerArgs += ['-AaddGeneratedAnnotation=false']
}
```

> **JPMS Note:** When using static metamodel generation (`jpamodelgen`) in a modular project, Hibernate's annotation processor emits `@Generated` by default. Passing `-AaddGeneratedAnnotation=false` disables that annotation so your `module-info.java` stays completely untouched (alternatively, you can add `requires static java.compiler;` to `module-info.java`).

*(Aggregate plugins for EclipseLink (`io.github.jpersist.eclipse-persistence`) and OpenJPA (`io.github.jpersist.openjpa-persistence`) are also available, alongside standalone Maven Central libraries under `io.github.jpersist.tools`.)*

### Summary & Resources

By pairing hybrid worker isolation with bytecode-level `ModuleDescriptor` inspection, JPersist lets teams adopt JPMS without weakening encapsulation in `module-info.java` or slowing down non-modular subprojects.

* **Documentation & User Guide:** [jpersist.org/plugins/guide/latest](https://jpersist.org/plugins/guide/latest/)
* **GitHub Repository:** [https://github.com/jpersist/persistence](https://github.com/jpersist/persistence)
* **Gradle Plugin Portal:** [plugins.gradle.org/u/jpersist](https://plugins.gradle.org/u/jpersist)
