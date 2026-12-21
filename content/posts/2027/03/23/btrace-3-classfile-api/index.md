---
title: "Two Bytecode Backends, One Probe Contract"
date: "2027-03-23"
description: "BTrace 3.0 keeps its ASM pipeline and adds the JDK Class-File API for class files beyond the version it has validated."
authors:
  - "jaroslav-bachorik"
image: "header.jpg"
categories:
  - "Java Core"
  - "OpenJDK"
  - "JEPs"
related_posts:
  - "btrace-3-classpath-isolation"
  - "btrace-3-rebuilt-with-coding-agents"
  - "ahead-of-time-method-profiling"
  - "btrace-3-rethinking-jvm-diagnostics"
---

## Every six months, the format moves

Every class file begins with a version number. When the JVM loads a class it checks that number first, and so does every tool that reads bytecode, because the number tells the reader which structures it may meet inside. Java ships a new release every six months, and each release raises the number by one, whether or not anything else about the format changed.

For a tool like BTrace this is a standing appointment. Throughout this series, "BTrace rewrites the method" has been a single step in the story. In the code, that step begins with parsing the class file, and for its whole history BTrace has done the parsing with ASM, the bytecode library that much of the Java ecosystem relies on. ASM is careful about versions. Given a class file newer than the ones it knows, it refuses to parse it. That is the right behaviour, since a parser that guesses at an unknown format produces corrupt classes, but it had an uncomfortable consequence. Each new Java release was a release BTrace couldn't instrument until ASM supported it, BTrace upgraded, and a new BTrace version went out. Anyone trying an early-access JDK, where a tracing tool is particularly handy, was the first to find out.

This last article in the series is about how BTrace 3.0 stepped off that treadmill, and about the fact that reading the new format proved to be the smaller half of the job.

## A parser that ships with the JDK

The opening came from the JDK itself. [JEP 484](https://openjdk.org/jeps/484), finalized in Java 24, added a standard Class-File API for parsing, generating, and transforming class files. Its most important property for this problem is where it lives. It is part of the JDK, so it always understands the class-file version of the JDK it came with. A tool built on it can read Java 28 classes when running on Java 28 without any library needing a release in between.

The tempting move would have been to replace ASM with the new API, and BTrace couldn't do that. The agent still has to run inside applications on Java 8, where the API doesn't exist, and will not exist. There was a second reason to be cautious. The ASM-based pipeline holds years of accumulated behaviour around odd corners of bytecode, and replacing it for the classes it already handles well would have traded a known quantity for an unknown one.

So 3.0 keeps both. There are now two *backends*, two interchangeable implementations of "take these class bytes and these probes, and return the instrumented class". One is the existing ASM pipeline. The other is new and built on the Class-File API.

## Choosing a backend for each class

With two backends, something has to choose between them, and the rule in 3.0 is intentionally plain. BTrace records the highest class-file version on which its ASM pipeline has been validated. In 3.0.0 that is major version 71, which corresponds to Java 27. For each class it is about to instrument, the agent reads the version number. At or below the ceiling the class goes to ASM, as before. Above it, the class goes to the Class-File API backend, which requires the JVM to be Java 24 or newer. A JVM that is loading classes newer than Java 27 always is.

The selector never tries ASM first and falls back when ASM fails. I think that matters. A fallback triggered by an exception would mean the choice of backend depended on what a particular ASM build happened to accept, and the same class could take different paths after a dependency bump. Routing by a constant keeps the behaviour predictable. The constant is raised by hand, only after the ASM pipeline has been tested against the newer version, and not automatically when the ASM dependency is updated. Being able to parse a class and having validated every probe type on it are different levels of confidence, and the ceiling records the second.

For anyone who wants to try the new backend on older classes, the system property `btrace.instr.backend=classfile` routes everything from Java 7 class files upward through it. Classes older than that stay on ASM in every mode. BTrace's injected calls use the `invokedynamic` instruction, which only exists from Java 7's class-file version on, so those old classes have to be upgraded first, and only the ASM pipeline knows how.

One practical puzzle remained, which is how a codebase compiled for Java 8 can contain code that uses a Java 24 API. The new backend is compiled separately with a Java 24 toolchain and packed into the same agent. The rest of the agent never mentions it by type. It loads it by name, through reflection, and only at the moment a class actually needs it. On a Java 8 or Java 17 JVM that moment never comes, the class is never loaded, and the JVM never has reason to object to bytecode it couldn't run.

## Agreeing on what a probe means

If the story ended there, this would have been a modest change with a new parser behind an interface. The part that took the effort was something the interface can't express.

A probe is a promise about behaviour. A handler placed at `@return` runs at *every* return from the method, including the ones in the middle. A duration is measured from entry to whichever exit is taken. A handler that asks for the method's arguments receives them in the right order and with the right types. A probe at the entry of a constructor runs at a point where the object can safely be touched. The ASM backend had made good on these promises for years. The new backend had to make the same ones, in code that shares almost nothing with the old, since the two APIs model bytecode differently. Each one separately has to find the right instructions, insert the call, allocate local variable slots for the values it saves, and leave the method with valid stack-map frames, the metadata the JVM's verifier uses to type-check a method.

When two implementations of one contract are written years apart, they drift, and building the second one is how you find out where. Some of the disagreements that turned up during 3.0 were the new backend's faults, as you would expect. Others were in the old one. Comparing the two showed that the ASM backend applied line-number probes to more methods than the user had selected, and that it measured a duration only at a method's first return and not at each of them. In both cases the new backend already behaved correctly, and the difference between the two is what exposed the bug. Further fixes settled both backends on the same answer for constructor entry, after the call to `this(...)` or `super(...)`, and on dropping a handler whose requested parameters can't be satisfied at a given site.

Finding drift by accident isn't a method, so 3.0 turned it into a rule and a test. The rule, written into the project's design principles, is that the two backends are siblings. A behavioural fix to one must be applied to the other, or the change must explain why it doesn't apply. The test runs every trace script in the test suite through both backends and reports where the results differ. A further check makes sure neither backend silently lacks support for a probe kind that the other handles. And because the whole point is classes from JDKs that barely exist yet, part of the test matrix runs on early-access builds, which at the time of the release meant Java 28 and class-file version 72.

## What two backends cost

The honest summary is that BTrace swapped one recurring cost for another. It no longer waits on a library release to read a new class-file version. In exchange it maintains two implementations of its most intricate code, and every change to how probes are woven has to be made, or consciously not made, twice.

The second backend also promises less than its origin might suggest. A parser that ships with the JDK guarantees that the class can be read. It doesn't guarantee that BTrace's transformation is correct for a bytecode feature that didn't exist when the transformation was written. A future class-file change could parse without complaint and still violate an assumption in the weaving code. The claim in 3.0.0 is specific: Java 28 class files are instrumented and tested. Later versions will need their own evidence.

When something does go wrong, both backends fail in the same direction. If a class can't be parsed, or the backend it needs isn't available on that JVM, the agent logs which class it skipped and leaves that class as it was. The cost of that is a missing observation, which is the right cost for a diagnostic tool. The alternative would be a broken class in a running service.

That preference is a fair place to end the series, because it runs through every part of 3.0 these articles covered. The one-liner compiles to a verified script. The budgets cut off a probe that fires too often. The JAR hides its own classes from the application. And the transformer skips a class it isn't sure about. The idea from 2008 was to let you ask a running program a question it wasn't built to answer, and most of the work in 3.0 went into keeping the cost of asking low and visible.

[Inside BTrace 3.0](https://jbachorik.github.io/posts/btrace-3-under-the-hood) on my blog puts the backend change next to the other internal changes in 3.0: the masked jar, the fat agent and the new wire protocol.

## References

- [BTrace instrumentation backend design](https://github.com/btraceio/btrace/blob/v3.0.0/docs/architecture/InstrumentationBackends.md)
- [BTrace backend parity principle](https://github.com/btraceio/btrace/blob/v3.0.0/docs/architecture/DesignPrinciples.md#p4-sibling-implementations-stay-in-step)
- [JEP 484: Class-File API](https://openjdk.org/jeps/484)
- [`BackendSelector` source](https://github.com/btraceio/btrace/blob/v3.0.0/btrace-agent/src/main/java/io/btrace/instr/BackendSelector.java)
- [`ClassFileApiBackend` source](https://github.com/btraceio/btrace/blob/v3.0.0/btrace-agent/src/main/java24/io/btrace/instr/ClassFileApiBackend.java)
- [`BackendParityTest`](https://github.com/btraceio/btrace/blob/v3.0.0/btrace-agent/src/test/java/io/btrace/instr/BackendParityTest.java)
- [Class-File API tests for newer class files](https://github.com/btraceio/btrace/blob/v3.0.0/integration-tests/src/test/java/tests/ClassFileApiTests.java)
