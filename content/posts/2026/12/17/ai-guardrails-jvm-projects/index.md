---
title: "My AI-guardrails for JVM projects"
date: "2026-12-17"
description: "The linters, nullability checkers, coverage and architecture tools I rely on to keep AI assistants from turning a JVM codebase into a mess."
authors:
  - "nicolas-frankel"
image: "ai-guardrails-jvm-projects.jpg"
categories:
  - "AI"
  - "Java"
canonical: "https://blog.frankel.ch/ai-guardrails-jvm-projects/"
related_posts:
  - "reviewing-ai-generated-code"
  - "comparing-java-formatters-why-open-java-format-is-my-new-favorite"
  - "writing-an-agent-skill"
---

I got a lot of feedback on [reviewing AI-generated code](https://blog.frankel.ch/reviewing-ai-generated-code/). In particular, readers asked what I meant by the guardrails I set to keep AI from going wild. In this post, I'll describe what I do on JVM projects.

Note that all of these guardrails are a good addition to AI-free projects too.

## Conventions and format

I have noticed several times that AI-generated code regularly displays the following issues:

* extra blank lines, especially in the import blocks
* out of order import lines
* usage of fully-qualified class names instead of imports

Developers at my company have been IntelliJ IDEA users for a long time. They have created a configuration file so every developer formats their code the same way, which fixes the above. I used my assistant to create the counterpart Checkstyle configuration file.

> Checkstyle analyzes Java source code against configurable rules for naming, imports, formatting, Javadoc, class design, and more. It helps teams enforce consistent coding standards automatically.
>
> —- [Checkstyle](https://checkstyle.org/)

In short, Checkstyle is a linter. To increase robustness, I set up a [Git pre-commit hook](https://git-scm.com/book/ms/v2/Customizing-Git-Git-Hooks) to run it automatically. Given that I'm stuck with Gradle, I created a task to install the hook. Each developer needs to run the task.

If you're starting a new project, I advise you to leverage a post-checkout hook to automatically install the pre-commit hook. I didn't, because all project developers already had the project checked out.

I recently learned about [Java formatters](https://foojay.io/today/comparing-java-formatters-why-open-java-format-is-my-new-favorite/). Formatters are better than linters, for they directly fix the formatting, instead of just breaking the build. If I had to set up a guardrail again, I'd definitely choose a formatter instead of a linter.

For Kotlin projects, I set up [ktlint](https://ktlint.github.io/ktlint/latest/).

As a closing note, I'd also advise you to keep the linter/formatter defaults, regardless of your personal taste. Once you diverge from the defaults, you'll find plenty of people who disagree with your opinion. That's the reason I migrated the IntelliJ IDEA formatting configuration straight into Checkstyle: it's the organization's defaults.

The only change I allowed was to set ktlint's maximum line length to 120 instead of 80.

## Nullability

`NullPointerException` has been Java's bane since its inception. To help with that, people have added tools over the years. For example, Java 14 added [Helpful NullPointerExceptions](https://www.baeldung.com/java-14-nullpointerexception). However, it doesn't help during development.

I think the [Checker Framework](https://checkerframework.org/) was one of the first initiatives to detect potential `NullPointerException`. While it's still actively maintained, my preference goes to a more modern approach:

* Return `Optional<X>` instead of nullable `X`
* Use JSpecify to annotate attributes, method parameters and return values

I guess that describing `Optional` isn't necessary; I'll focus on JSpecify. For ages, [everyone and their neighbour](https://blog.frankel.ch/null-safety-java-vs-kotlin/) designed an annotation library for nullability.

I think the dust has settled and the ecosystem has crystallized around JSpecify.

> Standard Annotations for Java Static Analysis
>
> **Standard Annotations:**
> JSpecify is releasing the first artifact of tool-independent annotations for powering static analysis checks in your Java code.
>
> **Next Level Static Analysis:**
> JSpecify defines precise semantics, letting analysis tools find more bugs, and more consistently. Library owners won't have to decide which tool to support.
>
> **Community Effort:**
> JSpecify is developed by consensus of members representing a variety of stakeholders in Java static analysis, and we welcome your participation.
>
> —- [JSpecify](https://jspecify.dev/)

JSpecify defines four simple annotations:

![JSpecify annotations package](jspecify-annotations.svg)

`NonNull` and `Nullable` are for method parameters and return values; `NullMarked` and `NullUnmarked` are for types and packages.

I try **very** hard to avoid nulls in my projects. For collections, I favor empty collections. For return values, I use `Optional`. However, sometimes, nullability can't be avoided. My approach is to set `@NullMarked` at the package level and manage exceptions with `@Nullable`.

Annotations are good for documentation, but the post is about guardrails. The next step is to enforce non-nullability at the compiler level. For this, there's Apache NullAway:

> NullAway is a tool to help eliminate `NullPointerExceptions` (NPEs) in your Java code. To use NullAway, first add `@Nullable` annotations in your code wherever a field, method parameter, or return value may be `null`. Given these annotations, NullAway performs a series of type-based, local checks to ensure that any pointer that gets dereferenced in your code cannot be `null`. NullAway is similar to the type-based nullability checking in the Kotlin and Swift languages, and the Checker Framework and Eradicate null checkers for Java.
>
> —- [GitHub](https://github.com/apache/nullaway)

Once NullAway is set up, compilation will fail if the annotations don't match the code, _i.e._, if you pass a nullable value as a non-nullable parameter of a method.

Icing on the cake, NullAway is based on [Error Prone](https://errorprone.info/), which adds rules at compile-time. Of course, you can disable them. For another similar tool, check [SpotBugs](https://spotbugs.readthedocs.io), which supersedes [FindBugs](https://github.com/findbugsproject/findbugs).

All these additional compile-time errors lead the assistant to fix the bugs it has generated.

## Code coverage

The next guardrail is to feed your assistant data about your test coverage. [JaCoCo](https://www.eclemma.org/jacoco/) is **the** tool that instruments tests to compute your project's code coverage. In general, you want to generate HTML reports. For assistants, I believe they have an easier time with XML reports.

Traditional developers will insist on writing tests themselves, especially <abbr title="Test-Driven Development">TDD</abbr> practitioners. Other developers want to leverage AI assistants to write both testing and production code. If you belong to the latter category, you may be worried that the assistant will cheat. I faced the same problem with contractors before: code coverage checks the lines of production code executed during a test, not whether assertions are correct, or even present. I found [Mutation Testing](https://blog.frankel.ch/introduction-to-mutation-testing/) to be the solution to this problem.

> **Mutation testing** (or _mutation analysis_ or _program mutation_) is used to design new software tests and evaluate the quality of existing software tests. Mutation testing involves making small changes to the program being tested. Each changed version is called a _mutant_. A test detects, and therefore rejects, a mutant upon test failure –– failure indicating that the test successfully discerned that the behaviour of the mutant differs from the behaviour of the original code. Rejection is called _killing the mutant_. The value of a test suite is measured by the percentage of mutants that it kills. The test suite can then be improved by adding new tests designed to kill additional mutants.
>
> —- [Wikipedia](https://en.wikipedia.org/wiki/Mutation_testing)

With mutation testing in place comes mutation coverage. Now, the assistant has metrics that it can use to track its progress.

## Packages organization

Over the years, I started to scrupulously follow a couple of rules regarding my projects' package organization:

* No cyclic dependencies.
* Structure packages by feature, not by layer.

    Here's a simple sample of what I was taught to do:

    ```
    controllers
     |_ controllerA
     |_ controllerB
    services
     |_ serviceA
     |_ serviceB
    ```

    Here's what I'm doing now:

    ```
    A
     |_ controllerA
     |_ serviceA
    B
     |_ controllerB
     |_ serviceB
    ```

    The latter approach has two benefits:

      * One can add (or remove) features by removing a package
      * One can reduce the visibility of classes.

    In the above example, services must be `public` in the first approach, but can be made package-private in the second.

* Other inter-package dependencies are _ad hoc_, depending on each project.

Before the rise of AI, I never used any tool to enforce these rules. Documentation and reviews were sufficient. But the conditions have changed. My current tool is ArchUnit.

> ArchUnit is a free, simple and extensible library for checking the architecture of your Java code using any plain Java unit test framework. That is, ArchUnit can check dependencies between packages and classes, layers and slices, check for cyclic dependencies and more. It does so by analyzing given Java bytecode, importing all classes into a Java code structure.
>
> —- [ArchUnit](https://www.archunit.org/)

ArchUnit supports [layered](https://www.archunit.org/userguide/html/000_Index.html#_layered_architecture) and [onion](https://www.archunit.org/userguide/html/000_Index.html#_onion_architecture) architectural patterns.

Once you've defined the rules, you can let the assistant generate code and run the ArchUnit tests. The latter will set its boundaries.

## AI reviewing

I noticed a lot of people are reluctant to use AI to check AI-generated content. The reason seems sound: what an assistant got wrong during generation, it can equally get wrong during review. People in this case make the assumption that it's the same AI agent, as if it's the same developer writing the production and the testing code.

Yet, the comparison doesn't hold. One can use another subagent with a new context. I have two such subagents at my disposal:

* `/challenger` to ask the assistant to send a subagent to... challenge the plan
* `/review-code` to send 3 subagents, each using a different skill:

      * [code-review](https://github.com/mattpocock/skills/blob/main/skills/engineering/code-review/SKILL.md)
      * [ponytail](https://github.com/DietrichGebert/ponytail/blob/main/skills/ponytail/SKILL.md)
      * [code-simplifier](https://github.com/anthropics/claude-plugins-official/blob/main/plugins/code-simplifier/agents/code-simplifier.md)

    It aggregates the findings of each one.

I use the first one against the `PLAN.md`, and the second against the code.

## Summary

| Tool | Java | Kotlin |
| --- | --- | --- |
| Checkstyle | Linter enforcing import and formatting rules |  |
| Formatter (_e.g._, Open Java Format) | Fixes the formatting |  |
| ktlint |  | Kotlin linter/formatter |
| JSpecify | Documents nullability |  |
| NullAway | Compilation errors when nullability hints aren't respected |  |
| Error Prone | Compile-time errors when specific rules are broken |  |
| SpotBugs | Build-time errors when known bug patterns are found |  |
| Checker Framework | Compile-time errors when its own checks fail |  |
| JaCoCo | Code coverage, with XML reports for the assistant | Code coverage, with XML reports for the assistant |
| Mutation testing | Mutation coverage to catch tests without real assertions | Mutation coverage to catch tests without real assertions |
| ArchUnit | Enforces no cyclic dependencies and packages by feature | Enforces no cyclic dependencies and packages by feature |
| AI review | Subagents to challenge the plan and review the code | Subagents to challenge the plan and review the code |

## Conclusion

A codebase rotting with time isn't a new thing. People have written tons of articles over the years to describe this phenomenon. Rot compounds over time, up to the point that you need to rewrite from scratch. Even when some advocate writing everything from scratch at every change, I don't think it's a sound strategy. It's just too expensive. Solutions aren't new either: manual review and guardrailing tools.

What's new in this era is that the rot is near-instant. You send an assistant to implement a feature, and boom, your codebase has become a mess. Given that [manual code review is a bottleneck](https://blog.frankel.ch/reviewing-ai-generated-code/), only guardrails are left. I described mine in the post.

None of the above tools, except the AI review, are brand new. They were all available long before AI's rise. I even used some of them before. Yet, their status changed: from nice-to-have to close to mandatory.

**To go further:**

* [On reviewing AI-generated code](https://blog.frankel.ch/reviewing-ai-generated-code/)
* [Checkstyle](https://checkstyle.org/)
* [Comparing Java Formatters: Why Open Java Format is My New Favorite](https://foojay.io/today/comparing-java-formatters-why-open-java-format-is-my-new-favorite/)
* [ktlint](https://ktlint.github.io/ktlint/latest/)
* [Checker Framework](https://checkerframework.org/)
* [JSpecify](https://jspecify.dev/)
* [NullAway](https://github.com/apache/nullaway)
* [Error Prone](https://errorprone.info/)
* [SpotBugs](https://spotbugs.readthedocs.io/)
* [ArchUnit](https://www.archunit.org/)

<hr>

_Originally published at [A Java Geek](https://blog.frankel.ch/ai-guardrails-jvm-projects/) on December 13<sup>th</sup>, 2026._
