---
title: "A One-Line Trace Has a Compiler Behind It"
date: "2027-01-26"
description: "Follow a BTrace 3.0 investigation from a short latency question through parsing, probe compilation, bytecode injection, and cleanup."
authors:
  - "jaroslav-bachorik"
image: "header.jpg"
categories:
  - "Java Core"
  - "Debugging"
  - "Developer Tools"
related_posts:
  - "btrace-3-rethinking-jvm-diagnostics"
  - "btrace-3-rebuilt-with-coding-agents"
  - "btrace-3-instrumentation-safety"
  - "the-148-ms-was-waiting-not-work"
---

## The command looks too small to be real

The [first article](/today/btrace-3-rethinking-jvm-diagnostics/) in this series ended up with a hint and a command. The hint came from the tools that were already running. A distributed tracer showed which requests were slow, and a continuous profiler showed that their extra time went to one in-process method, played in the demo by `chargeCard`. Neither tool had recorded what that method was called with, so the command asked the running process for exactly that:

```bash
btrace -n 'OrderService::chargeCard @return if duration>200ms { print args, duration }' <PID>
```

The line reads the way you would say it. Watch `chargeCard` on `OrderService`, look at each call when it returns, keep the calls that took more than 200 milliseconds, and print their arguments and their duration.

That article explained what BTrace does with a request like this: it attaches an agent to the running JVM and rewrites the matching method so it calls a small piece of your code, the probe's handler. It also said the handler is written in a restricted form of Java that a verifier checks before anything runs. The line above is obviously not Java, restricted or otherwise. This article follows it from the terminal to the target process and back out again, to show what happens to it on the way.

## From a line of text to a Java class

The text after `-n` is a program in a very small language. It has exactly five parts: a class pattern, a method pattern, a location (`@entry`, `@return`, or `@error` for a thrown exception), an optional `if` filter, and a block of actions. The BTrace client parses the line into those parts and then checks that they make sense together. A duration filter at `@entry` is rejected, for instance, because when a method has only just been entered there is no duration to compare yet. So is asking for the return value at `@error`, where the method didn't return one.

What comes next is the part I find most useful to know about. The client doesn't interpret the parsed line. It writes a Java class from it, the same class you would have written by hand in earlier BTrace versions. For the command above, the generated source is close to this:

```java
@BTrace
public class BTraceOneliner {

  @OnMethod(clazz="OrderService", method="chargeCard",
      location=@Location(Kind.RETURN))
  public static void probe(@Duration long duration, AnyType[] args) {
    if (duration > 200000000L) {
      BTraceUtils.println(BTraceUtils.str(args) + " " + duration);
    }
  }
}
```

Everything in the one-liner has a place here. The class and method names went into the `@OnMethod` annotation, and the location became `Kind.RETURN`. The filter is a plain `if`, and its threshold has been converted, because BTrace measures durations in nanoseconds and 200 milliseconds is 200,000,000 of them. The handler's parameters are how a probe asks for information: a parameter annotated with `@Duration` receives the elapsed time, and an `AnyType[]` parameter receives the probed method's arguments, whatever their types.

This generated class then goes through the ordinary BTrace compiler and the ordinary verifier, exactly as a hand-written script would. That is the reason the one-liner language can stay so small. It doesn't need safety rules of its own, because it can only produce programs that the existing rules already cover, and if the generator ever emitted something the verifier dislikes, the command would fail before touching your process. Only after the class compiles and verifies does the client attach to the PID and send the compiled bytes to the agent.

## The line at work

You can watch this happen with the demo that ships in the BTrace repository. [`OrderServiceApp`](https://github.com/btraceio/btrace/blob/v3.0.0/demos/01-oneliner/OrderServiceApp.java) is a single file that processes fake orders in a loop. Its `chargeCard` method takes a slow branch on about one call in ten, and its `validateOrder` method sometimes throws an exception that the caller quietly catches. Start it and find its PID:

```bash
java demos/01-oneliner/OrderServiceApp.java
jps -l
```

Then run the command from the top of the article. Fast calls print nothing. Each slow call prints the arguments it was given, here a single order ID in brackets, and its duration in nanoseconds, the unit BTrace measures in. One local run of the demo printed lines like these:

```
[order-87875] 276710300
[order-76704] 267475700
[order-64036] 398724400
[order-77570] 308885900
```

In a real service this list is the finding: you read down the arguments looking for what the slow calls share. The demo chooses its slow calls at random, so there is nothing to find in its order IDs, but the shape of the output is the same.

Suppose the list does suggest something, say that the slow calls all carry priority orders. A second probe can test that idea from the other direction. Instead of filtering on duration and printing arguments, filter on the argument and print the duration:

```bash
btrace -n 'OrderService::chargeCard @return if args[0]=="priority" { print args, duration }' <PID>
```

(The demo's arguments are all of the form `order-12345`, so against the demo this filter matches nothing. It is here to show the second step.) If every line this prints is slow, the hypothesis holds. If most are fast, the argument was a coincidence. Two short commands have taken you from "this method is slow sometimes" to a statement about which inputs make it slow, and that is something you can take to the code.

All of this started from a hint about where to look. Without one, the same duration filter works with a wildcard, and BTrace can do a crude version of the profiler's job for a single class:

```bash
btrace -n 'OrderService::* @return if duration>200ms { print method, duration }' <PID>
```

```
chargeCard 334453042
processOrder 375747875
```

Two methods crossed the threshold, and the numbers explain why. `processOrder` calls `chargeCard`, so its 375 milliseconds include the 334 that `chargeCard` took. (The figures are from one local run of the demo.) This instruments every method of the class to learn one name, which is a poor trade when a profiler would have told you for free. It is worth knowing for the machine where no profiler is running.

There is one kind of problem where neither the tracer nor the profiler gives a hint. The demo's `validateOrder` throws an exception that its caller catches and ignores. Nothing gets slow and no span is marked as failed, so nothing shows up in a trace or a profile, and nothing is logged either. A probe can sit at the point where the method exits by throwing:

```bash
btrace -n 'OrderService::validateOrder @error { print method, stack(8) }' <PID>
```

The `@error` location fires each time the method throws, and `stack(8)` prints at most eight frames of the call stack at that moment. The printed frames begin at the caller, which is why the expression prints `method` as well.

Most of the probes in this section printed arguments, and that deserves a pause. In the demo the argument is an order identifier and printing it is harmless. In a real service the same position might hold a card number, a session token, or a customer's email address, and the one-liner will print that just as readily. Nothing in the syntax knows which values are sensitive, so that check has to happen in your head before you press Enter. The same goes for stack traces you intend to paste into a ticket.

## Where one line stops

Each of these commands asked one question at one place, and that is the limit of the language by design. A one-liner has a single probe point and a single filter, which is why the two `chargeCard` probes had to be separate commands: there is no way to say "priority orders slower than 200 milliseconds" in one line. It also can't remember something at method entry and use it at exit, build a histogram, or watch a field access or a specific line. Its patterns are simple as well: `*` matches within one package segment, `**` crosses package boundaries, and anything between slashes is a regular expression.

When you need more, you write the class yourself. A full BTrace script is the kind of source shown earlier, except that you control all of it: several handlers, state shared between them, aggregation, and access to extensions. Since the one-liner was only ever a generator for such a script, nothing about the engine or its rules changes when you make the switch. The [oneliner guide](https://github.com/btraceio/btrace/blob/v3.0.0/docs/OnelinerGuide.md) lists the limits precisely, and a reasonable habit is to start every investigation with a line and graduate to a script only when the line can't express the next question.

## Getting back out

The remaining part of the journey is the exit, and it deserves as much attention as the entry, because a diagnostic tool that leaves things behind is a liability.

While a probe is installed, each instrumented method contains one extra instruction that calls into BTrace. That instruction is an `invokedynamic` call site. Unlike an ordinary method call, where the target is fixed in the bytecode, the target of an `invokedynamic` site is chosen at run time and can be changed later. BTrace relies on this. When you exit the client normally, the agent points every one of the probe's call sites at a handler that does nothing, so from that moment no new call enters your probe. A handler that was already in the middle of running is allowed to finish, since there is no safe way to interrupt it.

Then the agent removes the instruction itself. It asks the JVM to transform the affected classes once more, this time without the probe, and the methods return to their original bytecode. This second step is governed by a setting, `startupRetransform`, which is on by default. If you turn it off, the first step still happens and the probe goes quiet, but the dormant call site stays in the method.

Exiting is one way to leave. The other is to detach, which closes your client and deliberately keeps the probe running in the target so that you can reconnect to it later or stop it from another session. This is what you want for a problem that shows up once a night. It also means that a closed terminal doesn't prove the probe is gone. Whether the client disconnected and whether the probe was removed are separate facts, and when the process matters, it is worth confirming the second one.

## A short command with a long path

The one-liner turned out to be a front end. The text became a syntax tree, the tree became Java source, the source became verified bytecode, and the bytecode travelled to an agent that rewrote live methods and later restored them. The brevity is real, since you typed one line, but the process still executed new code on every matching call for as long as the probe was installed.

That raises the question the next article takes up. The verifier guarantees that a handler like the one above can't loop or allocate or call arbitrary code. It says nothing about what happens when a perfectly legal handler sits on a method that runs fifty thousand times a second.

For more one-liners run against a live application, see [BTrace 3.0: Trace a Running JVM in One Line](https://jbachorik.github.io/posts/btrace-3-0-0) on my blog.

## References

- [BTrace oneliner guide](https://github.com/btraceio/btrace/blob/v3.0.0/docs/OnelinerGuide.md)
- [Oneliner parser](https://github.com/btraceio/btrace/blob/v3.0.0/btrace-compiler/src/main/java/io/btrace/compiler/oneliner/OnelinerParser.java)
- [Oneliner code generator](https://github.com/btraceio/btrace/blob/v3.0.0/btrace-compiler/src/main/java/io/btrace/compiler/oneliner/OnelinerCodeGenerator.java)
- [Oneliner integration test](https://github.com/btraceio/btrace/blob/v3.0.0/btrace-compiler/src/test/java/io/btrace/compiler/oneliner/OnelinerIntegrationTest.java)
- [Client `-n` implementation](https://github.com/btraceio/btrace/blob/v3.0.0/btrace-client/src/main/java/io/btrace/client/Main.java)
- [Probe dispatch and invalidation](https://github.com/btraceio/btrace/blob/v3.0.0/btrace-runtime/src/main/java/io/btrace/runtime/IndyDispatcher.java)
- [Order-service demo source](https://github.com/btraceio/btrace/blob/v3.0.0/demos/01-oneliner/OrderServiceApp.java)
