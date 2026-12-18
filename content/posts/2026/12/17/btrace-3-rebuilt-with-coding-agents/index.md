---
title: "BTrace 3.0: an 18-year-old JVM tracer, rebuilt with coding agents and now driven by them"
date: "2026-12-17"
description: "BTrace 3.0 traces a live JVM with a one-line probe. Most of it was written with coding agents, and agents can now run it over MCP inside limits you set."
authors:
  - "jaroslav-bachorik"
image: "hero.png"
categories:
  - "Debugging"
  - "Observability"
  - "JVM"
  - "AI"
related_posts:
  - "the-148-ms-was-waiting-not-work"
  - "ahead-of-time-method-profiling"
  - "your-java-app-is-full-of-zombies"
---

You have a production JVM you'd rather not restart, and you want to know which methods in `com.myapp` take longer than 100 ms. With BTrace 3.0 that is one line:

```bash
btrace -n 'com.myapp.**::* @return if duration>100ms { print method, duration }' <pid>
```

`com.myapp.**::*` matches every method of every class in `com.myapp` and its subpackages. `@return` runs the probe when a method returns, `if duration>100ms` keeps only the slow calls, and `print method, duration` prints the method and how long it took.

BTrace attaches through the Attach API, rewrites the matching methods to call your probe, and prints the answer as requests come in. Press Ctrl-C and the probe is removed and the original bytecode restored.

BTrace has done this since 2008, when A. Sundararajan wrote the first version at Sun Microsystems. I was at Sun too, and joined the project the minute I saw his first demo. Version 3.0, released on December 17, 2026, is the largest release in its history. Most of 3.0 was written with coding agents. Coding agents can now also run BTrace themselves, inside limits set by whoever starts the JVM.

## What is new in 3.0

One-line probes like the one above need no script file. When you need more, you write a probe as one annotated Java class. 3.0 drops the import boilerplate and the `BTraceUtils.` prefixes that 2.x probes needed. Probes can read arguments, return values, `this`, fields, exceptions and allocations, and filter on any of them.

Probes are verified before they load: no loops, no new threads, no I/O. 3.0 adds limits for the operator, meaning whoever starts the JVM. `-Dio.btrace.probeMaxRate` caps how often a probe's handlers fire and `-Dio.btrace.probeTtl` caps how long a probe stays installed. A client attaching later cannot raise either. In prepared mode, where the JVM is started with `-javaagent:btrace.jar=port=0`, the agent accepts client connections on loopback only and requires an authentication token.

Because probes are restricted this way, anything richer lives in extensions. An extension is an isolated, permission-gated service that a probe receives with `@Injected`. BTrace ships eight: HdrHistogram metrics, StatsD, OpenTelemetry, contracts, LLM tracing, RAG quality, a GPU bridge and utilities. The `btracex` CLI manages them. For immutable images, the `io.btrace.fat-agent` Gradle plugin packs extensions and startup probes into a single `-javaagent` jar.

3.0 adds a second instrumentation backend, built on the JDK's own ClassFile API. When the BTrace agent runs on JDK 24+, it uses the new backend for class files newer than Java 27, so Java 28 early-access builds are instrumented today, with every probe kind and handler parameter supported. The original ASM backend is validated up to Java 27 class files. The bundled ASM 9.11.1 can parse Java 28 class files, but I raise the validated version only after testing it. On JDK 24+ you can also send every class through the new backend with `-Dbtrace.instr.backend=classfile`.

3.0 ships as one jar instead of three, with DEB and RPM packages and container images. BTrace's own usage telemetry is off unless you turn it on, and even then it's one startup event with the Java, OS and BTrace versions and no application data.

The license changed too. 3.x is Apache 2.0; 2.x stays GPLv2 with the Classpath Exception. Apache 2.0 is friendlier to contributors. Since the first 3.0 release candidate, as many outside contributions have arrived as in the ten years before it.

## How one person shipped it

I'm BTrace's only maintainer. In the ten years before 3.0, three or four other people contributed, most of them a commit or two. Between 2.2.6 and 3.0 there were 583 commits. 251 of them were co-authored by Claude, the first in December 2025.

Before agents, changes like a second instrumentation backend, a binary protocol with V1 fallback or the migration tooling were too big for the time I could give BTrace on my own. With agents doing most of the writing, they became possible. My time went into deciding what BTrace must never do, such as quietly skip a probe it couldn't install, or break the application it is attached to, and turning each of those rules into something that fails the build: a guardrail script or a test. These checks are deterministic. None of them relies on one model reviewing another model's output.

BTrace runs inside other people's JVMs, often in production, and rewrites their bytecode, so a bug can break the application it is attached to. The agents work under rules written in `AGENTS.md` at the root of the repository:

- A new test or CI gate must fail before it counts. It is run against the unfixed code, or against input it must reject, and the failure must be the expected one. A check that cannot fail reports success whatever the code does.
- Any change that crosses the client, agent and target-JVM boundary needs an end-to-end test with a real target JVM. Unit tests are not a substitute.
- BTrace must never fail silently. If a probe can't be installed, a class can't be instrumented or an option is ignored, the user is told, never left guessing. This is one of the project's design principles, and each principle names the script or test that enforces it, or says that none does and it is a judgment call.
- A QE harness feeds BTrace malformed and extreme CLI and agent arguments on every CI run. It checks five invariants: no crash, no hang, no corrupted target, BTrace still usable afterwards, and a clear message instead of a stack trace.
- In the harness's exploratory mode, agents work as QA engineers: they research new ways to break BTrace, write and validate the cases, and log every idea, kept or rejected, so nothing is tried twice.
- Parity tests instrument the same probes with ASM and with the ClassFile API and compare the results.

Since 2.2.6 the repository gained about 60,100 lines of main code, 65,500 lines of tests and 15,800 lines of documentation. More new test code than product code was a goal, and it held.

## Letting the agent investigate

3.0 also lets coding agents use BTrace, through the Model Context Protocol (MCP).

You ask in operational terms: "Why is POST /orders slow in this pod?" The agent restates the question as it understood it, proposes a probe with an observation window and a stop condition, deploys it, reads the output, summarises what it found and removes the probe.

The `btrace-observability` plugin, in the [btraceio/agent-plugins repository](https://github.com/btraceio/agent-plugins), makes this work. It installs a local MCP server for Claude Code, Codex or Pi, whose tools list JVMs, deploy a probe, send an event to a probe and remove a probe. Its eleven skills turn an incident question into a plan, covering latency, failures, endpoint flow, quick one-liners, runtime access over SSH, Docker or Kubernetes, the probe lifecycle and data safety.

The server attaches only to JVMs on its own host, as the same OS user. For a pod or a VM behind a bastion, the runtime-access skill has the agent run BTrace inside the target through `kubectl exec` or SSH, with whatever access you've given it.

The agent gets fewer privileges than you:

- The MCP server has no way to switch off the verifier, so the agent's probes are always verified.
- The operator's rate and lifetime caps apply to the agent's probes, and it cannot raise them.
- The skills default to method names, durations and exception types rather than request bodies, tokens or customer data.

## What BTrace is not

It's not a sampling profiler, and it doesn't record everything all the time. It answers a specific question about specific methods. Each probe hit costs time, so a probe on a very hot method costs real CPU; that is what the caps are for.

It works alongside JFR. When the agent also has a JFR analysis tool, it can find the hotspot in a recording with JFR and check the hypothesis on the live JVM with BTrace. A probe can also define its own JFR event types and emit them, as it could before 3.0. The data you traced lands in the same recording as the JVM's own events, and you read it in JDK Mission Control or any other JFR tool.

## Try it

```bash
sdk install btrace
btrace -n 'com.myapp.**::* @return if duration>100ms { print method, duration }' <pid>
```

Or, with no install:

```bash
jbang io.btrace:btrace:3.0.0 <pid> ...
```

Since JDK 21 the JVM prints a warning when an agent is loaded at runtime, and OpenJDK plans to disallow it by default in a future release. Add `-XX:+EnableDynamicAgentLoading` to your launch scripts now, or start the JVM in BTrace's prepared mode (`-javaagent:btrace.jar=port=0`), and attaching keeps working. If the JVM refuses, BTrace tells you which of the two to set.

Upgrading from 2.x: rename `org.openjdk.btrace` to `io.btrace` in sources (`scripts/migrate-btrace-script.sh` does it). Compiled 2.x probes load unchanged.

- [BTrace repository](https://github.com/btraceio/btrace)
- [BTrace 3.0.0 release notes](https://github.com/btraceio/btrace/releases/tag/v3.0.0)
- [btrace-observability MCP plugin](https://github.com/btraceio/agent-plugins)
- [Migration guide from 2.x to 3.0](https://github.com/btraceio/btrace/blob/v3.0.0/docs/Migration-2.x-to-3.0.md)
- [My BTrace 3.0.0 release announcement](https://jbachorik.github.io/posts/btrace-3-0-0-released)

If it breaks, [tell me in the BTrace issue tracker](https://github.com/btraceio/btrace/issues).
