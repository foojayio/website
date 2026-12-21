---
title: "The JVM Didn’t Record What You Need"
date: "2027-01-12"
description: "BTrace 3.0 asks what live instrumentation can do when the diagnostic question arrives after startup—and after the incident begins."
authors:
  - "jaroslav-bachorik"
image: "header.jpg"
categories:
  - "Java Core"
  - "Observability"
related_posts:
  - "btrace-3-rebuilt-with-coding-agents"
  - "the-148-ms-was-waiting-not-work"
  - "ahead-of-time-method-profiling"
  - "btrace-3-interactive-tracing"
---

## Which requests, which code, and then nothing

A service starts responding slowly in the middle of the afternoon, though not for everyone. Most order submissions finish in the usual fifty milliseconds and a few take half a second. This is a well-instrumented service, so there are good tools to turn to, and they get you most of the way.

The distributed tracer goes first, because it kept the slow requests. You open a handful and they agree with each other. The database span is fast, the calls to other services are fast, and the time is spent in the service's own code, in a stretch of the trace where there are no child spans at all. Then you compare the tags on the slow requests against the fast ones. Different customers, different regions, the same endpoint and the same release. Whatever sets the slow requests apart, it isn't something anyone attached to the span.

The continuous profiler goes second, and it explains the stretch with no spans. Narrowed to the slow requests, it shows the time going to one internal method. Now you know which requests and which code, and that is where both tools run out. The tracer records what happens at the boundaries somebody instrumented, with the tags somebody chose. The profiler records stack traces. Neither holds the values that were passed to an ordinary method in the middle of the request, and those values are almost certainly the answer, because a method that is slow for one call in ten is rarely slow at random. Something about those calls is different, such as an unusually large collection, a key that misses a cache, or an input that takes a fallback path nobody has looked at in years.

The usual way to find out is to add a span tag or a log statement, build, deploy, and wait for the problem to come back. That can take most of an hour, and the restart may clear whatever state made the service slow in the first place. None of the tools failed here. They kept what they were configured to keep. The trouble is that the question arrived after the configuration was fixed, and the JVM can't hand back argument values it was never asked to keep.

BTrace exists for this gap. A. Sundararajan wrote it at Sun in 2008, with DTrace as the model: you describe where in a running program you want to look and what you want reported, and the tool splices that observation into the program while it runs. On the JVM this is possible because a Java agent, a small library loaded into a running process, is allowed to rewrite the bytecode of methods that are already loaded. BTrace attaches such an agent to your process and hands it a *probe*: a short piece of code that names a place in the application, such as the return of a method, and a *handler* to run each time execution reaches that place. The agent rewrites the matching methods so that they call the handler. If the JVM permits attaching, none of this needs a restart.

## One question, one probe

In BTrace 3.0 the smallest probe fits on a command line. The BTrace repository ships a small order-service demo, [`OrderServiceApp`](https://github.com/btraceio/btrace/blob/v3.0.0/demos/01-oneliner/OrderServiceApp.java), which I'll use throughout the series, and in it the method that is slow on some calls is named `chargeCard`. (In a real system a card charge would be an outbound call with its own span. The demo's version only sleeps, so read it as a stand-in for any in-process method the tracer can't see into.) Asked of that method, the missing question looks like this:

```bash
btrace -n 'OrderService::chargeCard @return if duration>200ms { print args, duration }' <PID>
```

It reads left to right. Find the method `chargeCard` on the class `OrderService`. Each time it returns, check whether the call took longer than 200 milliseconds, and if it did, print the arguments it was called with and how long it took. The fast calls, which are most of them, produce no output at all.

What comes back is a list of the slow calls and nothing else, each with its inputs next to its duration. If the slow path is triggered by something in the arguments, this is where it shows: the same key on every line, or sizes that are all above some threshold. Often the session ends there, with the name of the tag that should have been on the span all along, and adding it becomes an ordinary change for the next release. If the arguments have nothing in common, you have learned that too, and can stop looking at the inputs and start looking at shared state.

The demo can't show you a pattern. Its slow calls are picked by a random number generator, so the order IDs it prints have no pattern to find. It is a synthetic program for trying the commands, and nothing it prints should be read as a benchmark.

The lines that appear describe calls happening now, and that is the whole trade. A probe changes what the process records from this moment on. The slow requests the tracer kept are still missing their arguments, and nothing can add them now. If the problem is still happening, though, you will have its arguments in less time than the build would have taken.

When you exit the client, the probe is removed and the method goes back to what it was. You can also detach and leave the probe running, which matters when the thing you are waiting for happens once an hour.

## Why "safe" needs a footnote

A probe's handler runs inside your application, on the application's own threads, in the middle of the method you pointed it at. A tool that lets you inject code there needs an answer to the obvious worry, and BTrace's answer has been the same from the start: probes are written in a restricted form of Java. A handler can't loop, create objects, take locks, or call anything outside BTrace's own utility methods. A verifier checks this before the probe is allowed to run. An ordinary probe can read the arguments and the return value of the method it watches, but it can't replace them. (Reading them is a responsibility of its own. Arguments in a real service can be card numbers or session tokens, and a probe will print whatever it is pointed at.) That is what the 2.2.6 README means by calling BTrace a "safe, dynamic tracing tool".

The restrictions limit what a probe can do to your application. They don't limit how often it does it. If you point a handler that prints a line at a method called fifty thousand times a second, the handler is perfectly legal and the service will still suffer. "Safe" was never a promise of "free", and a later article in this series is about exactly that difference and what 3.0 adds to manage it.

BTrace also doesn't decide where to look. You give it a class and a method pattern, and it instruments what matches. This is why the tracer and the profiler came first in the story above. Their hint, one method worth examining, is what lets the probe be narrow, and a narrow probe is cheap and easy to read. Without such a hint you can use a broad pattern to find the method yourself, but every extra match is more application code running your handler. The other tools tell you where to probe, and the probe tells you what they couldn't see there.

## What had to change around the probe

BTrace 3.0 is the first major release since 2.2.6, and the idea at its center is the one from 2008. Almost everything around that idea was rebuilt, and this series is about what was rebuilt and why.

The work started from the command you just saw. Writing a probe used to mean writing a Java class, which is a lot of ceremony for one question in the middle of an incident. The one-liner removes the ceremony, but it can't remove the rules, so behind it there is a small compiler that turns the line into the same verified probe you would have written by hand. The next article follows one command through that compiler and into the target JVM.

From there the series turns to the worry in the previous section. The verifier constrains what a probe may do, and 3.0 adds limits on how long a probe may live and how often it may fire. It also adds *extensions*, add-on libraries that give probes abilities the restricted language deliberately lacks, such as sending a metric to a monitoring system. Each of these is a different kind of control with a different blind spot, and the third article walks through where each one stops.

The fourth article is about a new kind of user. BTrace now has a companion plugin that lets an AI assistant deploy probes on your behalf. Asking an assistant to "find the slow method" sounds like a question, but answering it means changing a running process, and that shifts who is responsible for what.

The last two articles go under the floor. An agent lives inside someone else's application, so its own libraries must not collide with the application's, and 3.0 solves this while shipping as a single JAR. And the JVM gets a new class-file version every six months, which a bytecode tool has to be able to read before it can change anything. BTrace 3.0 gained a second bytecode engine for that reason.

## What live tracing cannot give you

BTrace doesn't compete with the tracer and the profiler from the opening of this article. If the question is which requests are slow, or where a service spends its time, the always-on tools answer it better: they are already running, they cover the whole system, and they kept the history. BTrace is for the question that comes after theirs, about the values at one spot in the code that nobody arranged to record, and it needs their answers to know where that spot is.

If your observability platform is a commercial one, it may already offer something for this same gap. Several vendors sell dynamic instrumentation or live debugger features, which let you add a log line, a metric, or a snapshot of local variables to running code from a web page. They rest on the same JVM capability as BTrace, and where you have one it is often the more convenient choice. The vendor's agent is already inside every instance of the service, a probe can be rolled out to all of them at once, and the results land next to your traces, behind the platform's access controls and usually with redaction and rate limits applied for you.

BTrace differs in a few ways that decide when you would reach for it. It is open source and stands alone, with no backend, no account, and no agent that had to be installed beforehand, so it works on a JVM that nobody prepared, including one on a machine with no route to a vendor. A probe is a program and not a form. Even a one-liner compiles to a Java class, and a full script can keep state between calls, aggregate in the process and report only a summary, and hook locations beyond method entry and exit. And its output goes to your terminal and nowhere else. The other side of that independence is that BTrace works on one process at a time, has no fleet view, and leaves redaction and access control to you and the operating system. The third article in this series covers what it does provide there.

It also only gives you evidence about calls that happen after the probe is installed, in a JVM that allows an agent to attach or was started with one. Logs, metrics, and recordings are still the only record of what happened before you started looking.

Between your one line and the first printed result sit a parser, a compiler, a client, a wire protocol, an agent, a bytecode transformer, and a dispatch mechanism in the running application. The command can be short because those pieces do the work. The next article opens them up, one at a time, in the order the command passes through them.

I also write about BTrace 3.0 on my blog, with a hands-on angle. [BTrace 3.0.0 Is Out](https://jbachorik.github.io/posts/btrace-3-0-0-released) is the place to start, and if you already use BTrace, [BTrace 3.0 for 2.x Users](https://jbachorik.github.io/posts/btrace-3-for-2x-users) covers what changes and what breaks.

## References

- [BTrace 2.2.6 README](https://github.com/btraceio/btrace/blob/v2.2.6/README.md)
- [BTrace 3.0.0 release notes](https://github.com/btraceio/btrace/blob/v3.0.0/.github/release-notes/v3.0.0.md)
- [BTrace 3.0 oneliner guide](https://github.com/btraceio/btrace/blob/v3.0.0/docs/OnelinerGuide.md)
- [The `OrderServiceApp` demo source](https://github.com/btraceio/btrace/blob/v3.0.0/demos/01-oneliner/OrderServiceApp.java)
