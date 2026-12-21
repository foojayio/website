---
title: "more-log4j2-2.2.0 has been released"
date: "2026-12-18"
description: "Reworked throttling and a hardened AsyncHttpAppender: what changes in more-log4j2-2.2.0."
authors:
  - "mlangc"
image: "header.jpg"
categories:
  - "Library"
  - "Observability"
  - "Release Notes"
related_posts: ["effective-java-logging", "send-your-logs-to-loki"]
canonical: "https://mlangc.github.io/java/log4j2/logging/2026/12/05/more-log4j2-2.2.0-released.html"
---

[more-log4j2](https://github.com/mlangc/more-log4j2#more-log4j2) is a small library with additional filters and
appenders for [log4j2](https://logging.apache.org/log4j/2.x/index.html). It can also help with testing since
it implements [log-captor](https://github.com/Hakky54/log-captor) like APIs, however without forcing
[logback](https://logback.qos.ch/index.html) on you.

I have spent quite some time hardening the implementation after doing an extensive review of the entire code-base
with Claude Fable 5.2 and Opus 5.5. Here is what changes with [more-log4j2-2.2.0](https://central.sonatype.com/artifact/com.github.mlangc/more-log4j2/2.2.0):

* [ThrottlingFilter](https://github.com/mlangc/more-log4j2#Throttling-Filter) has been reworked completely:
  * The old implementation contained a deliberately accepted race to max out performance, which would occasionally let
    additional logs through. The new implementation is 100% exact and still significantly more lightweight than the
    [BurstFilter](https://logging.apache.org/log4j/2.x/manual/filters.html#BurstFilter) shipped with log4j2:
    `ThrottlingFilter` never allocates any objects and encodes its state in a single atomic long
    (unless absurd settings make that unfeasible).
    Here is a 
    [JMH comparison](https://github.com/mlangc/more-log4j2/blob/687e099191a9a232edd6e19991da26bfa65cc5c1/core/src/test/java/com/github/mlangc/more/log4j2/filters/ThrottlingVsBurstFilterBenchmark.java#L45-L45)
    of the two, using [JMH Visualizer](https://github.com/mlangc/jmh-visualizer):
    ![Bar chart of ThrottlingVsBurstFilterBenchmark in JMH Visualizer: throttlingFilterTopLevel reaches 93,490,970 ops/s, burstFilterTopLevel 70,418,501 ops/s](throttling-vs-burst-filter-benchmark.png)
* Fixes in the [AsyncHttpAppender](https://github.com/mlangc/more-log4j2#Async-HttpAppender):
  * There is no longer a tiny chance of events being stuck in the internal buffer of the appender under very special
    conditions.
  * `readTimeoutMs` now consistently applies to the whole request on all supported Java versions, instead of only the
    time it takes to receive the response headers. This issue has been addressed in `java.net.http.HttpClient`
    in the scope of [JDK-8208693](https://bugs.openjdk.org/browse/JDK-8208693) with Java 26. The appender adds its own
    deadline for older Java versions.
  * Invalid header values are no longer written to the status log, since they might contain sensitive information.
  * APIs reachable from `AsyncHttpAppender.BatchCompletionEvent` that were previously package private are now public.
  * Response bodies are consumed only up to a limit to avoid issues if logs are pushed to misbehaved servers.

Apart from that, I've worked quite a bit on chasing flaky tests and refactored the code here and there to make it
more readable.
