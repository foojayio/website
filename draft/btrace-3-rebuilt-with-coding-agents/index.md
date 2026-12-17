---
title: "BTrace 3.0: I rebuilt a 17-year-old JVM tracer with coding agents, then handed it to them"
date: "2026-12-18"
description: "BTrace 3.0 traces a live JVM with one line, and was built mostly with coding agents. How the guardrails worked, and how agents now drive it over MCP."
authors:
  - "jaroslav-bachorik"
image: "hero.png"
categories:
  - "Debugging"
  - "Observability"
  - "JVM"
  - "AI"
related_posts: []
---

You have a production JVM you'd rather not restart, and you want to know which methods in `com.myapp` take longer than 100 ms. With BTrace 3.0 that is one line:

```bash
btrace -n 'com.myapp.**::* @return if duration>100ms { print method, duration }' <pid>
```

BTrace attaches through the Attach API, rewrites the matching methods to call your probe, and prints the answer as requests come in. Press Ctrl-C and the probe is removed and the original bytecode restored.

One caveat. Since JDK 21 the JVM prints a warning when an agent is loaded at runtime, and OpenJDK plans to disallow it by default in a future release. Add `-XX:+EnableDynamicAgentLoading` to your launch scripts now, or start the JVM in BTrace's prepared mode (`-javaagent:btrace.jar=port=0`), and attaching keeps working. If the JVM refuses, BTrace tells you which of the two to set.

BTrace has done this since 2009. Version 3.0, released on December 17, 2026, is the largest release in its history. It's also the first I built mostly with coding agents, and the first that coding agents can drive.

## What is new in 3.0

One-line probes like the one above need no script file. When you need more, a probe is one annotated Java class, and 3.0 drops the import boilerplate and the `BTraceUtils.` prefixes. Probes can read arguments, return values, `this`, fields, exceptions and allocations, and filter on any of them.

BTrace's ASM path is validated up to Java 27 class files. The bundled ASM 9.11.1 already parses Java 28, but the validated ceiling moves only after testing, not with each dependency bump. 3.0 adds a second instrumentation backend on the JDK's own ClassFile API, used on JDK 24+ agents for newer class files. Java 28 early-access builds are instrumented today, with every probe kind and handler parameter supported. On JDK 24+ you can also send every class through it with `-Dbtrace.instr.backend=classfile`.

Probes are deliberately restricted, so anything richer lives in extensions: isolated, permission-gated services that a probe receives with `@Injected`. Eight ship in the box: HdrHistogram metrics, StatsD, OpenTelemetry, contracts, LLM tracing, RAG quality, a GPU bridge and utilities. The `btracex` CLI manages them, and the `io.btrace.fat-agent` Gradle plugin packs extensions and startup probes into a single `-javaagent` jar for immutable images.

Probes are verified before they load: no loops, no new threads, no I/O. 3.0 adds controls for whoever starts the JVM. `-Dio.btrace.probeMaxRate` caps how often a probe's handlers fire, `-Dio.btrace.probeTtl` caps how long it stays installed, and a client attaching later cannot raise either. Prepared mode binds loopback only and requires a token. BTrace's own usage telemetry is off unless you turn it on, and even then it's one startup event with the Java, OS and BTrace versions and no application data.

There's one jar instead of three, DEB and RPM packages, and container images.

And the license changed. 3.x is Apache 2.0; 2.x stays GPLv2 with the Classpath Exception. 3.x is a substantial rewrite, and I am an author of every file in it. Apache 2.0 is friendlier to contributors, and three outside contributions arrived recently, more than in the previous ten years.

## How one person shipped it

I'm BTrace's only maintainer. Until very recently, three or four other people had contributed, most of them a commit or two. Between 2.2.6 and 3.0 there were 583 commits, 251 of them co-authored by Claude, starting in December 2025.

BTrace runs inside other people's JVMs, often in production, and rewrites their bytecode. A bug there doesn't fail a build. It corrupts a stack frame in someone's checkout service. So code that merely looks right isn't good enough, and the agents work under rules written in `AGENTS.md` at the root of the repository:

- **A check must fail before it counts.** A new test or CI gate is run against the unfixed code, or against input it must reject, and the failure must be the expected one. A check that cannot fail reports success whatever the code does.
- **Real processes for real boundaries.** Any change that crosses the client, agent and target-JVM boundary needs an end-to-end test with a real target JVM. Unit tests are not a substitute.
- **Never fail open.** The design principles say so, and each principle names the script or test that enforces it. The one with no check is labelled a judgment call.
- **Attack it on every build.** A QE harness feeds BTrace malformed and absurd CLI and agent arguments on every CI run. It checks five invariants: no crash, no hang, no corrupted target, BTrace still usable afterwards, and a clear message instead of a stack trace. In exploratory mode, agents work as QA engineers: they research new ways to break BTrace, write and validate the cases, and log every idea, kept or rejected, so nothing is tried twice.
- **Two backends, one behaviour.** Parity tests instrument the same probes with ASM and with the ClassFile API and compare the results.

Since 2.2.6 the repository gained about 65,500 lines of tests, 15,800 lines of documentation and 60,100 lines of main code. I wanted more new test lines than product lines, and that's how it came out.

Agents turned out to be very good at volume a sole maintainer can't produce: a second instrumentation backend, a binary protocol with V1 fallback, migration tooling. They don't decide what must never happen. Writing those rules down and turning them into deterministic checks, guardrail scripts and tests that fail the build, was most of my work. No model judges another model's output.

## Letting the agent investigate

The other half of 3.0 turns the same capability outward. BTrace speaks MCP.

The `btrace-observability` plugin, in the [btraceio/agent-plugins repository](https://github.com/btraceio/agent-plugins), installs a local MCP server for Claude Code, Codex or Pi. Its tools list JVMs, deploy a probe, send an event to a probe and remove a probe. The server attaches only to JVMs on its own host, as the same OS user. For a pod or a VM behind a bastion, the runtime-access skill has the agent run BTrace inside the target through `kubectl exec` or SSH, with whatever access you've given it. Eleven skills turn an incident question into a plan: latency, failures, endpoint flow, quick one-liners, runtime access over SSH, Docker or Kubernetes, the probe lifecycle and data safety.

You ask in operational terms: "Why is POST /orders slow in this pod?" The agent says how it reads the question, proposes a probe with an observation window and a stop condition, deploys it, reads the output, summarises what it found and removes the probe.

The agent gets fewer privileges than you:

- The MCP server has no way to switch off the verifier, so the agent's probes are as restricted as yours.
- The operator's rate and lifetime caps apply to the agent's probes, and it cannot raise them.
- The skills default to method names, durations and exception types rather than request bodies, tokens or customer data.

With a JFR analyzer alongside, the work splits cleanly. JFR finds the hotspot in the recording, and BTrace confirms the hypothesis on the live JVM.

## What BTrace is not

It's not a sampling profiler, and it doesn't record everything all the time. It answers a specific question about specific methods. Each probe hit costs time, so a probe on a very hot method costs real CPU; that is what the caps are for.

It works with JFR rather than replacing it. A probe can define its own JFR event types and emit them, as it could before 3.0. The data you traced lands in the same recording as the JVM's own events, and you read it in JDK Mission Control or any other JFR tool.

## Try it

```bash
sdk install btrace
btrace -n 'com.myapp.**::* @return if duration>100ms { print method, duration }' <pid>
```

Or, with no install: `jbang io.btrace:btrace:3.0.0 <pid> ...`

Upgrading from 2.x: rename `org.openjdk.btrace` to `io.btrace` in sources (`scripts/migrate-btrace-script.sh` does it). Compiled 2.x probes load unchanged.

- [BTrace repository](https://github.com/btraceio/btrace)
- [BTrace 3.0.0 release notes](https://github.com/btraceio/btrace/releases/tag/v3.0.0)
- [btrace-observability MCP plugin](https://github.com/btraceio/agent-plugins)
- [Migration guide from 2.x to 3.0](https://github.com/btraceio/btrace/blob/v3.0.0/docs/Migration-2.x-to-3.0.md)

If it breaks, [tell me in the BTrace issue tracker](https://github.com/btraceio/btrace/issues).
