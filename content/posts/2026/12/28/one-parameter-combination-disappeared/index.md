---
title: "One parameter combination disappeared. Maven still passed."
date: "2026-12-28"
description: "A Jackson Avro experiment shows how a passing Maven build can miss a parameterized test case, and how report comparison can identify it."
authors:
  - "adham-said"
image: "green-build-missing-tests.png"
categories:
  - "Testing"
  - "Maven"
  - "Developer Tools"
related_posts:
  - "eliminating-flaky-tests-to-end-world-hunger"
  - "eval-score-to-release-decision-harness-evals"
  - "improving-mavens-dependencyanalyze-or-not"
---

I removed one parameter combination from a Jackson Avro test and ran it again. Maven reported seven tests, zero failures, and `BUILD SUCCESS`. Before I removed the row, the same class had run eight tests.

I had recorded the eight-test run as a baseline. When I compared it with the new run, the output named the missing combination:

```text
[TEST_IDENTITIES_CHANGED] com.fasterxml.jackson.dataformat.avro.interop.annotations.AvroIgnoreTest
  Missing (1):
    - ["Apache to Jackson with Apache schema", "testFieldIgnored()"]
```

I removed that combination deliberately. This was an experiment using a real Jackson test; it wasn't a reproduction of Jackson's original discovery issue.

## Why I tried this test

Jackson had a different [test discovery problem](https://github.com/FasterXML/jackson-dataformats-binary/pull/811): its Avro interoperability tests still used JUnit 4, but the build had no JUnit Vintage engine configured. A pull request converted the tests to JUnit Jupiter. It reported 1,333 interop invocations in a run of 1,501 tests, with 50 skips from existing assumptions.

After reading about the fix, I wanted to see what a report comparison would show if one parameter combination disappeared while the others kept passing.

I used [`AvroIgnoreTest`](https://github.com/FasterXML/jackson-dataformats-binary/blob/153a4334c5092d692ac6f9af2ab7b3e043833ef4/avro/src/test/java/com/fasterxml/jackson/dataformat/avro/interop/annotations/AvroIgnoreTest.java) at Jackson revision [`153a4334`](https://github.com/FasterXML/jackson-dataformats-binary/commit/153a4334c5092d692ac6f9af2ab7b3e043833ef4). Its parameters come from `InteropTestBase`. One row is named `Apache to Jackson with Apache schema`.

I started with all eight combinations, then deleted that row from `getParameters()` and ran the class again:

```text
Before: Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
After:  Tests run: 7, Failures: 0, Errors: 0, Skipped: 0
```

Both Maven runs succeeded. After I restored the row, the comparison passed again. The [reproduction](https://github.com/Exevra/exevra/tree/main/examples/jackson-avro-proof) pins the revision and applies the changes to a disposable clone. These results are for the selected class, not Jackson's historical CI.

A count check would catch this drop from eight to seven. It wouldn't identify the missing row, though. And if another test were added at the same time, the total could stay unchanged.

## What was in the report?

Maven Surefire already writes JUnit XML. In this experiment, the report used indexed names for invocations:

```xml
<testcase name="testFieldIgnored()[1]"
          classname="com.fasterxml.jackson.dataformat.avro.interop.annotations.AvroIgnoreTest"/>
```

I omitted the elapsed-time attribute. The index distinguishes one invocation from another, but it doesn't describe the parameter row. Remove or reorder a row, and the same index may refer to a different combination on the next run.

I enabled JUnit Platform's event-based Open Test Reporting for the experiment. Its event hierarchy retained the class invocation's descriptive name, `Apache to Jackson with Apache schema`, together with the nested method name, `testFieldIgnored()`.

You may not need another report format. Some runners and reporters already provide descriptive, stable names, so check your existing XML first. In this Jackson run, the Surefire testcase name didn't retain the class-level description I needed.

## Comparing the runs

I maintain [Exevra](https://github.com/Exevra/exevra), an open-source tool that compares fresh reports with a reviewed baseline. That's what I used here, though a team could also write its own report comparison.

The experiment adds `junit-platform-reporting` 1.14.3 as a test dependency and enables event-based XML in Surefire. The [reporting patch](https://github.com/Exevra/exevra/blob/main/examples/jackson-avro-proof/enable-reporting.patch) contains the POM changes. For another project, use a reporting dependency compatible with its JUnit Platform version and review its existing Surefire configuration.

The [Exevra configuration](https://github.com/Exevra/exevra/blob/main/examples/jackson-avro-proof/exevra.yml) selects `AvroIgnoreTest`, points to `avro/target/open-test-report/open-test-report.xml`, and sets `identity: enforce` with `identity_details: names`. I selected one class to keep the demonstration small; a real CI check should use the test scope the project intends to protect.

After `exevra record` created the baseline, I removed the row and ran `exevra check`. It reported the count drop and named the missing identity shown above. I could go straight to that row instead of working backward from the count.

Readable identities are opt-in: `identity_details: names` stores them in the baseline. Review test names for sensitive information before committing that file.

## Try it

You need Git, Bash, Python 3, Java 21, Maven, and Exevra 0.7.1 or later. The [standalone executable](https://exevra.github.io/exevra/getting-started/#standalone-executable) runs on supported Linux and macOS systems without a separate Node.js installation. Put `exevra` on your `PATH`, then run:

```sh
git clone https://github.com/Exevra/exevra.git exevra-jackson-proof
cd exevra-jackson-proof
bash examples/jackson-avro-proof/reproduce.sh
```

The script clones the pinned Jackson revision into a temporary directory. It enables the report, records a baseline, removes the row, and then restores it. It checks each result and prints the directory containing the full logs. The first run can take several minutes while Git and Maven download dependencies.

You can also run the experiment against the full Avro module. In one local run, Maven reported 1,501 tests, including 50 skipped. After I removed the row, it reported 1,335, including 43 skipped. Maven succeeded both times; Exevra reported changes, and its check passed after I restored the row. These numbers don't tell us what happened in Jackson's CI or how often the check might produce false alarms.

## Before trusting the comparison

A baseline records what ran. If a combination was already missing when I recorded mine, Exevra couldn't know it belonged there. Before accepting a baseline, review the command, modules, report paths, and expected cases.

Names need review too. A renamed display name can look like one removal and one addition. Duplicate names and indexes can be ambiguous, while different JDKs, profiles, or test shards may intentionally run different cases.

The event report is separate from Surefire's XML. Feeding both reports for the same tests into one comparison can count them twice.

Exevra supports JUnit's event-based Open Test Reporting 0.2 format with Java class sources; it doesn't support the hierarchical format, and parallel forks need separate report paths. The [reproduction notes](https://github.com/Exevra/exevra/tree/main/examples/jackson-avro-proof#scope-and-limitations) cover the setup and its limits.

For a small, stable suite, a minimum count may be enough. Comparing test names can also show you what disappeared, as long as those names are stable.
