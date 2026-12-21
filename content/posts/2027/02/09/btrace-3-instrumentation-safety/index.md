---
title: "A Safe Probe Can Still Be Too Expensive"
date: "2027-02-09"
description: "BTrace 3.0 verifies probe code and adds operator-set budgets, but neither mechanism is a sandbox or a CPU-time quota."
authors:
  - "jaroslav-bachorik"
image: "header.jpg"
categories:
  - "Java Core"
  - "Security"
  - "Performance"
related_posts:
  - "btrace-3-interactive-tracing"
  - "btrace-3-ai-assisted-diagnostics"
  - "btrace-3-rebuilt-with-coding-agents"
  - "who-instruments-the-instrumenters"
---

## Legal probe, bad production day

Imagine the most ordinary mistake you can make with a tracing tool. A service is misbehaving, you suspect a method, and you attach a probe that prints one line each time the method returns. The probe is three lines long and does nothing clever. What you didn't check is how often the method runs, and it turns out to be fifty thousand times a second. Each of those calls now formats a string and pushes it down a socket to your terminal.

BTrace has long called itself a safe tracing tool, and this probe is safe by every rule the tool has. It is also the probe most likely to make an incident worse. The rest of this article follows that probe through BTrace 3.0 and asks, at each layer it passes, whether anything there would have stopped it. The answer is different at each layer, and knowing which layer catches what is more useful than the word "safe".

## The verifier asks what the code does

As the earlier articles in this series described, a BTrace probe is a small Java class whose methods, the handlers, are called from inside your application's own methods. Since the handler runs on application threads, a bug in it is a bug in your service. BTrace's first defence is to make most bugs impossible to write. A handler may not contain loops, so it can't spin forever. It may not create objects, catch or throw exceptions, or synchronize on anything, so it can't leak memory, swallow an application error, or deadlock with application code. It may call only BTrace's own utility methods, other methods of the same probe, and a few approved services I'll come to later.

The compiler enforces these rules when it builds the probe, and that would be enough if every probe arrived fresh from the compiler. They don't all arrive that way. A probe can be compiled ahead of time and stored, and a client on another machine can send compiled bytes over the wire. In both cases the agent receives bytecode with no proof of where it came from. So the agent in the target JVM runs its own verifier on the bytecode it is handed and refuses the probe if it fails. Nothing falls back to a less strict mode.

Our noisy probe passes without difficulty. Printing is one of the utilities a probe is allowed to call, and there is no loop in sight. The verifier answers the question "what can this code do?", and the honest answer for our probe is "nothing dangerous". It has no opinion on how many times the code will run, because that depends on the application and not on the probe.

One switch removes this layer entirely. A client can request *trusted mode*, in which probes are not verified and can do anything Java can do. The request only works if the agent was started with trusted mode permitted, so the decision belongs to whoever launched the JVM. If you see `trusted=true` in an agent's arguments, read everything else in this article as not applying to it.

## The budget asks how often and how long

Until 3.0, that was the end of the story, and the noisy probe would have run until someone noticed. The new release adds a second layer that looks at exactly the thing the verifier can't see. The operator of a JVM can now set two limits on probes: a maximum lifetime, `probeTtl`, and a maximum number of handler executions per second, `probeMaxRate`.

```bash
java \
  -Dio.btrace.probeTtl=300 \
  -Dio.btrace.probeMaxRate=1000 \
  -javaagent:/opt/btrace/libs/btrace.jar=port=0,probeMaxRate=500 \
  -jar service.jar
```

In this example the system properties set a ceiling of five minutes and a thousand executions per second, and the agent argument asks for a tighter rate of five hundred. When both are present the smaller value wins. The limits are fixed when the JVM starts, which is the point: someone who attaches later with a client can't raise them.

Inside the agent, a component called the budget governor wakes up about once a second. For each probe it compares how many times the handlers ran since the last check against the allowed rate, and compares the probe's age against the allowed lifetime. When either limit is exceeded, it disconnects the probe from the application, using the same mechanism as a normal exit, and then removes it.

This is the layer that catches our probe, and it is worth being precise about how. At fifty thousand calls a second against a limit of five hundred, the governor notices at its next check and pulls the probe. But by then the probe has already run for up to a second at full speed. The budget works like a fuse. It doesn't prevent the surge, it ends it, and what would have been twenty minutes of damage becomes one second.

The fuse also has blind spots, and they follow from what it counts. It counts executions and never measures them, so a handler that runs only ten times a second but walks a deep stack each time stays under any reasonable rate while costing far more per call than our print. It counts only handlers attached to application code, so a probe that does its work in a timer callback is limited by its lifetime alone. Probes that the operator loads at JVM launch are exempt, on the reasoning that the person who configured the limits also chose those probes. And if neither limit is set, there is no hidden default, and no budget at all.

## Extensions ask what the probe is connected to

Suppose the noisy probe is rewritten the way it should have been. Instead of printing every call, it should count calls and record durations, and send a summary to the monitoring system every few seconds. That immediately runs into the verifier, in a good way: a handler can't open a socket, because it can't create objects or call networking classes.

BTrace 3.0 handles this with *extensions*. An extension is a library, installed next to the agent by the operator, that offers probes a service. The StatsD extension, for example, offers a small interface for sending counters and timings to a StatsD server. A probe that wants it declares a field of that interface type and marks it `@Injected`, and the agent fills the field in when the probe is deployed. The handler then calls methods on the service, which is one of the few kinds of call the verifier permits.

This is a deliberate hole in the wall, and it changes the safety picture. The extension's own code is ordinary Java that the verifier never sees. It can open sockets, start threads, and allocate as much as it likes. The probe is still restricted, but it is now holding a handle to something that isn't.

So the control here is of a third kind, and it starts before the extension ever reaches a target machine. Every extension carries a list of the permissions it needs, such as network access or starting threads, in the manifest of its JAR. The author doesn't simply write that list from memory. Extensions are built with BTrace's Gradle plugin, which scans the implementation's bytecode and the libraries it uses, works out which permissions the code requires, and writes them into the manifest. The author can add to the list. If the author separately states the permissions in the extension's descriptor annotation and that statement asks for something the manifest doesn't carry, the build fails. A properly packaged extension therefore arrives with a declaration that was derived from its code, and an operator can read it with `btracex inspect` before installing anything.

The agent then acts on that declaration. If any of the listed permissions is one BTrace classes as privileged, the extension is blocked until the operator names it in a policy file on the target machine:

```properties
allowExtensions=btrace-statsd
allowPrivileged=false
```

The decision is made once, when the probe is deployed and the agent tries to connect the probe's field to the extension's implementation. If the extension isn't allowed, a probe that requires it fails to deploy. A probe that marked the field as optional still deploys, with a stand-in that throws when called or, if configured that way, does nothing.

What the policy doesn't do is watch the extension afterwards. Allowing `btrace-statsd` doesn't route its network calls through a permission check, and there is no sandbox around it. The declared permissions tell an operator what the code was found to need at build time, and they inform a decision that is all-or-nothing per extension. They are also only as good as the build that produced them. The check happens when the extension is built, and the 3.0.0 agent reads the resulting manifest without scanning the extension's code again when it loads it. An author can switch the build-time scan off and list permissions by hand, so the declaration on an extension from a source you don't know deserves the same scepticism as the extension itself. Allowing an extension means trusting its code the same way you trust any other library on the machine.

## The connection asks who is talking

There is one more layer, and it sits in front of all the others. Everything so far assumed someone had already connected to the agent and submitted a probe. Who gets to do that?

For a JVM that BTrace attaches to on demand, the answer comes from the operating system. Attaching requires being the same user on the same machine, and the agent's port listens only on the loopback interface. No further credential is involved.

BTrace 3.0 also supports a *prepared* mode for production, in which the JVM starts with the agent already loaded and waiting. The agent is then a long-lived listener, so it authenticates. It keeps a token in a file that only the owning user can read, and every new connection must present that token before the agent will read a single command from it. The client finds the file through the JVM's attach mechanism, so the token is never passed on a command line or in a system property where other processes could see it. The endpoint is still loopback-only. Exposing it to the network isn't supported in 3.0.

This check also happens once, per connection. It establishes that the client could read the token file. It doesn't decide which probes that client may deploy.

## What "safe" covers

Looking back at the noisy probe, four separate controls had a chance at it. Authentication decided whether its author could connect. The verifier examined what its code could do and found nothing wrong. The extension policy would have decided what it could be wired to, had it asked for anything. And the budget, if the operator had set one, cut it off within about a second.

Each control answers a single question and is silent on the others, and none of them is a sandbox or a guarantee of low overhead. A low-rate handler can be expensive per call. An allowed extension can do whatever its code does. Trusted mode turns the verifier off. When you describe how BTrace is set up on a system, it helps to name the controls that are actually switched on and say what each one stops, because "we only run safe probes" describes the verifier and leaves out the other three.

For the operator's side of this, setting up prepared mode, checking a target with `btrace doctor` and removing probes cleanly, see [Attaching to a Production JVM Without Sweating](https://jbachorik.github.io/posts/btrace-3-production-attach) on my blog. [BTrace 3.0 Extensions](https://jbachorik.github.io/posts/btrace-3-extensions) explains how the operator grants permissions to extensions.

## References

- [BTrace quick reference: probe restrictions](https://github.com/btraceio/btrace/blob/v3.0.0/docs/QuickReference.md#restrictions)
- [BTrace probe budgets](https://github.com/btraceio/btrace/blob/v3.0.0/docs/GettingStarted.md#probe-budgets)
- [`BudgetGovernor` source](https://github.com/btraceio/btrace/blob/v3.0.0/btrace-agent/src/main/java/io/btrace/agent/BudgetGovernor.java)
- [BTrace startup modes and security boundary](https://github.com/btraceio/btrace/blob/v3.0.0/docs/GettingStarted.md#startup-modes-and-the-30-security-boundary)
- [BTrace permission policy](https://github.com/btraceio/btrace/blob/v3.0.0/docs/PermissionPolicy.md)
- [Extension development guide: metadata and permissions](https://github.com/btraceio/btrace/blob/v3.0.0/docs/BTraceExtensionDevelopmentGuide.md#metadata-and-permissions-auto-generated)
- [StatsD extension service](https://github.com/btraceio/btrace/blob/v3.0.0/btrace-extensions/btrace-statsd/src/main/java/io/btrace/statsd/Statsd.java)
- [Prepared-mode authentication tests](https://github.com/btraceio/btrace/blob/v3.0.0/integration-tests/src/test/java/tests/PreparedModeAuthenticationFunctionalTest.java)
