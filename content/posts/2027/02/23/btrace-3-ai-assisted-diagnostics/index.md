---
title: "When an AI Assistant Can Instrument Your JVM"
date: "2027-02-23"
description: "BTrace’s external MCP plugin lets an AI host deploy live probes; that makes probe scope, output handling, and cleanup part of the trust boundary."
authors:
  - "jaroslav-bachorik"
image: "header.jpg"
categories:
  - "AI"
  - "Observability"
  - "Developer Tools"
related_posts:
  - "btrace-3-instrumentation-safety"
  - "btrace-3-rebuilt-with-coding-agents"
  - "btrace-3-interactive-tracing"
  - "btrace-3-classpath-isolation"
---

## "Find out why" is not read-only

Most of what we ask AI assistants to do with a misbehaving JVM is reading. Paste in a thread dump and ask what is blocked. Point it at a flight recording and ask where the time went. The assistant works from evidence that already exists, and the process it describes never learns that anyone was looking.

For the plain question of which method is slow, reading is enough, and you don't need an assistant or BTrace to do it. A continuous profiler and a tracer already hold that answer. The requests worth thinking about begin where their evidence ends, as the first article in this series argued: in values nobody recorded, in events that cost no time, and in code you can't read.

The BTrace repository contains a recorded session built around exactly such a case. A checkout service is sometimes slow, and a large share of its orders end up in manual review, though there is no fraud spike and nothing in the error logs. The service's own source is available and turns out to be correct. Payments and fraud screening come from a vendor SDK that exists only as a JAR. A profiler can show that time is being lost somewhere under the SDK's payment call. It can't show why, and it shows nothing at all about the held orders, because holding an order is fast.

With BTrace's companion plugin installed, you can hand that whole description to an assistant and ask it to find the cause of both problems inside the SDK, without restarting the service. To do that it has to attach to the JVM, write probes, and have BTrace rewrite methods of the live process, as the earlier articles described for a human at a terminal. The request is phrased like a question, but answering it changes a running application.

This article follows that session from the prompt to the cleanup. At each step it asks who decided what, since the worry with an assistant holding this tool is less about what BTrace does and more about who is steering it.

## How the assistant reaches BTrace

An assistant can't run BTrace by wanting to. It needs a tool, and the common way to give it one today is the Model Context Protocol, or MCP. An MCP *server* is a program that advertises a list of named operations with typed inputs. The assistant's *host*, the application you chat in, such as Claude Code or an IDE, starts the server, shows the operations to the model, and carries out the calls the model asks for.

BTrace's MCP server doesn't ship inside BTrace. It lives in a separate repository, [`btraceio/agent-plugins`](https://github.com/btraceio/agent-plugins), as part of a plugin called `btrace-observability`, and it has its own version. (The details here are from the revision that pins BTrace 3.0.0, commit [`50772cb`](https://github.com/btraceio/agent-plugins/commit/50772cbe279caa1f0379e9f09155e3018df915c9).) When the host starts it, it runs as a local Java process on your machine and talks to the host over standard input and output. It opens no network port.

What matters most about this server is how little is in it. It contains no instrumentation engine of its own. It loads the same BTrace client library that the `btrace` command uses and calls the same functions. A probe deployed by the assistant is compiled by the same compiler, checked by the same verifier, and subject to the same operator-set budgets as one you typed yourself. MCP adds a new way to reach BTrace. It adds nothing to what BTrace can do once reached, and takes nothing away.

## One request, four rounds

In the recording, the assistant is Claude Code, and it is allowed to read files and call the BTrace tools and nothing else. It starts by reading, as a person would. The service source tells it that an order goes to manual review when the SDK's fraud screen returns a "hold" verdict, and that checkout calls the SDK's `authorize` to take payment. That gives it two entry points into code it can't see. It calls `list_jvms` to find the process, and then works in rounds, each one a probe deployed, its output read, and the probe removed before the next:

```text
deploy_script(pid, script)
  → read_probe_output(pid, wait_seconds)
  → exit_probe(pid)
```

**Round one measures the two entry points.** The probe prints the duration and verdict of each fraud screening and the duration of each payment authorization. The output confirms the symptoms in numbers: many "hold" verdicts, and authorizations that are occasionally several hundred milliseconds long. (The assistant's very first attempt at this script failed to compile, because it used the package names of BTrace 2.x. The compiler rejected it before anything was sent to the process.)

**Round two maps the unknown code.** The assistant doesn't know the SDK's private methods, so it deploys a probe that prints the name of every method entered anywhere in the vendor's package, reads three seconds of output, and removes it. That reveals two private methods worth a closer look, one behind each entry point.

**Round three times those methods**, and round four asks why. One probe prints the message of every exception of the SDK's own type as it is constructed. Another timestamps each session refresh and each slow authorization along with the thread it ran on.

The two causes fall out of that last round. The fraud screen sends large orders to a deeper scoring step that times out about half the time. The SDK catches its own exception, returns "hold" as if the order were suspicious, and logs nothing. And the payment client refreshes its session every dozen calls while holding a lock, so all four worker threads stall behind one refresh and the slow authorizations arrive in groups. Neither cause is in the service's code, and neither could have been read out of a profile. The session ends with the assistant calling `list_probes` to confirm that nothing is left attached.

It is an impressive session, and it is also a staged one: a synthetic service, planted defects, and a prompt that was rehearsed. What it demonstrates is the loop, in which the assistant forms a hypothesis, writes a probe to test it, and reads the result. It doesn't demonstrate that an assistant will make good choices on a production system, and several choices were made along the way that are worth going back over.

## Who chose the target and the scope

The plugin includes written guidance for the model, packaged as *skills*: prefer an exact method to a wildcard, don't print request bodies or credentials, decide in advance how long to observe, remove the probe afterwards, and attach only to a process the user named, never one picked from the list.

All of that is sound, and all of it is advice. The server doesn't check any of it. Its tools accept a PID and a probe, and a pattern that matches every method in a package is as valid an input as one that matches a single method. Round two of the session was exactly that: every method of every class under the vendor's package, instrumented at once. It was a defensible choice there, kept to three seconds on a demo, and the prompt had asked for narrow probes. Nothing but the model's judgment made it three seconds and not three hours, or the vendor's package and not `java.util`. There is no allowlist of processes or classes and no built-in confirmation step. The tool does lack one thing on purpose: it has no input for requesting trusted mode, the setting that turns the verifier off, so the assistant can't ask for unverified probes. (If the operator started the target's agent in trusted mode, that configuration applies to every client, the assistant included.)

So control at this step is split three ways, and none of the three covers the others. The host application decides whether the model may call the tool at all and whether you are asked first, which is a setting in your assistant and not in BTrace. The server runs with your operating-system identity, so it can attach to whatever you can. And the BTrace agent in the target applies its verifier, its extension policy, and its budgets, which constrain what a probe does and how often, but not whether this process or this method was an appropriate thing to instrument.

## Where the output goes

Round four printed exception messages, and in the demo those contain order numbers. When a human runs a probe, the output goes to a terminal and stops there. When an assistant runs one, the output goes to the model, which usually means it leaves your machine for whoever operates the model, and it becomes part of a conversation transcript.

The server limits how much can flow this way. The buffer holds about 64,000 characters, and when a probe prints more than that between reads, the oldest lines are dropped and the model is told how many. That protects the conversation from a flood. It is a limit on volume only. The server doesn't look for API keys, cookies, SQL parameters, or customer data in what it returns, and it couldn't reliably recognise them if it tried.

The practical rule is the one the skills give the model, and it is worth applying yourself when you review what the assistant proposes. Method names, durations, counts, and exception types are almost always safe to capture. Arguments, return values, SQL text, and sometimes stack traces can carry things you would not paste into a chat window, and capturing them should be a decision somebody made on purpose.

The buffer is also temporary. It lives in the server's memory and a read empties it. If a finding needs to survive the conversation, have the probe send it somewhere durable.

## Whether the probe is really gone

Removal is the step most likely to be assumed and least likely to be checked. `exit_probe` reports success only if the agent confirms within its three-second wait. If no confirmation arrives, the tool reports that the probe may still be running, and the model is expected to follow up.

The harder case is when the assistant's side disappears mid-investigation because the host crashed or the session was closed. The probe was running in the target JVM, which knows nothing of any of this, so it keeps running, now with nobody reading its output. The server has a recovery path for this. A fresh session can call `list_probes` to find probes that lost their client and `stop_detached_probe` to remove them.

That list has limits you should know about. It shows the probe this server is tracking and any that are detached. It doesn't show probes that are still connected to another client, such as a colleague's terminal or a second assistant. An empty list therefore means "nothing of mine, and nothing orphaned", which is less than "this JVM is not instrumented". For the same reason, the server refuses to deploy a second probe to a PID where it is still tracking one, so that it never loses track of its own, but it has no way to coordinate with other clients of the same agent.

## Three layers, three kinds of trust

Stepping back from the session, the division of labour is clear enough. The model reasons about the symptom and decides which tool to call with which arguments. The MCP server turns those calls into local BTrace operations under your identity. The agent in the target JVM enforces what a probe may do. Each layer limits something, and the limits don't overlap much: the agent will stop a probe that loops, but not one aimed at the wrong service, and the host can ask you to confirm a deployment, but can't tell whether the pattern is too broad.

Some questions about this arrangement are still open. Should hosts require confirmation for deployments by default? Should the server accept a policy restricting which processes and class patterns it will touch? Should output be filtered before it reaches the model, and not only limited in size? How should ownership work when several clients share one agent? Until those have answers, the assistant is best treated as a fast and well-read colleague with access to your terminal: useful for turning a symptom into a precise probe, and still in need of someone who reads the probe before it runs.

[Let the AI Probe It](https://jbachorik.github.io/posts/btrace-3-agentic-investigation) on my blog goes through this same session in full, with each probe the assistant wrote and what it printed.

## References

- [BTrace MCP integration guide](https://github.com/btraceio/btrace/blob/v3.0.0/docs/MCPServer.md)
- [BTrace tutorial: let an AI assistant debug your JVM](https://github.com/btraceio/btrace/blob/v3.0.0/docs/tutorials/05-mcp-server.md)
- [Recorded session and its transcript: `demos/06-ai-assistant`](https://github.com/btraceio/btrace/tree/v3.0.0/demos/06-ai-assistant)
- [Companion plugin README](https://github.com/btraceio/agent-plugins/blob/50772cbe279caa1f0379e9f09155e3018df915c9/plugins/btrace-observability/README.md)
- [MCP server tool dispatch at the 3.0.0 companion revision](https://github.com/btraceio/agent-plugins/blob/50772cbe279caa1f0379e9f09155e3018df915c9/plugins/btrace-observability/mcp/src/main/java/io/btrace/mcp/BTraceMcpServer.java)
- [Probe output buffer](https://github.com/btraceio/agent-plugins/blob/50772cbe279caa1f0379e9f09155e3018df915c9/plugins/btrace-observability/mcp/src/main/java/io/btrace/mcp/ProbeOutput.java)
- [Lost-connection recovery test](https://github.com/btraceio/agent-plugins/blob/50772cbe279caa1f0379e9f09155e3018df915c9/plugins/btrace-observability/mcp/src/e2eTest/java/io/btrace/mcp/McpLostConnectionE2ETest.java)
