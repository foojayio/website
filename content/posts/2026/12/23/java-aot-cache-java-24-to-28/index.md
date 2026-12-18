---
title: "Java’s AOT Cache from Java 24 to Java 28: What Each Version Adds"
date: "2026-12-23"
description: "Since Java 24, the AOT cache has grown from loaded classes to method profiles and native code. What each version adds and what it brings – measured."
authors:
  - "sven-woltmann"
image: "java-aot-cache-java-24-to-28.jpg"
categories:
  - "Java Core"
  - "JEPs"
  - "Performance"
related_posts:
  - "ahead-of-time-method-profiling"
  - "how-is-leyden-improving-java-performance-part-1-of-3"
  - "how-is-leyden-improving-java-performance-part-2-of-3"
  - "how-is-leyden-improving-java-performance-part-3-of-3"
  - "aot-cache-sigill"
---

Every time a Java application starts, the JVM does the same work all over again: it loads and links thousands of classes, executes the code in the interpreter, collects method profiles, and compiles the frequently called methods – first with the C1 compiler, then with the C2 compiler. Only then does the application run at full speed.

[Project Leyden](https://openjdk.org/projects/leyden/) moves this work into a _training run_ before the production run. The JVM stores the results in the so-called _AOT cache_, a file that it reads at every later startup. Since Java 24, five JEPs have extended the AOT cache and the way you create it.

I have measured each of the three big steps on my own example programs and described them in detail in one article each. This article summarizes what each Java version adds to the AOT cache, what that brings, and what it costs.

## The AOT Cache at a Glance

The following table lists the JEPs, version by version, with what each of them changes:

| Version | JEP | What changes |
| --- | --- | --- |
| Java 24 | [JEP 483](https://openjdk.org/jeps/483) | The cache stores the classes in loaded and linked form. |
| Java 25 | [JEP 514](https://openjdk.org/jeps/514) | One command creates the cache instead of two. |
| Java 25 | [JEP 515](https://openjdk.org/jeps/515) | The cache also stores the method profiles. |
| Java 26 | [JEP 516](https://openjdk.org/jeps/516) | The cache can be stored in a format that works with any garbage collector. |
| Java 28 | [JEP 544](https://openjdk.org/jeps/544) | The cache also stores native code compiled by C1 and C2. |

Java 28 is scheduled for release on March 9, 2027; JEP 544 is already integrated into the early-access builds.

The diagram shows the same development on a timeline. It starts with Class Data Sharing (CDS), on which the AOT cache builds: since Java 5, CDS stores the JDK classes in read and parsed form, and since Java 10, AppCDS does the same for the application classes:

{{< img src="aot-cache-layers-per-java-version-en.svg" alt="What the AOT cache holds, version by version: since Java 5 and 10, CDS/AppCDS store read and parsed JDK and application classes; Java 24 additionally stores the classes loaded and linked, Java 25 adds method profiles, since Java 26 the cache is usable with any GC, and Java 28 stores native code" class="aligncenter" caption="What the AOT cache stores, version by version" >}}

## Creating the AOT Cache

Since Java 25, a single command performs the training run and creates the cache. The JVM runs the application as usual and writes the cache file at the end:

```bash
java -XX:AOTCacheOutput=AotTest.aot -cp AotTest.jar AotTest
```

In the production run, you pass the cache file to the JVM:

```bash
java -XX:AOTCache=AotTest.aot -cp AotTest.jar AotTest
```

These two commands produce every layer of the cache: on Java 25, they also store the method profiles, and on Java 28 also the native code (on x64 and AArch64) – without an additional option.

On Java 24, creating the cache still takes two commands: the training run writes the so-called _AOT configuration_, an intermediate file, and a second command creates the cache from it:

```bash
java -XX:AOTMode=record -XX:AOTConfiguration=AotTest.conf -cp AotTest.jar AotTest
java -XX:AOTMode=create -XX:AOTConfiguration=AotTest.conf -XX:AOTCache=AotTest.aot \
     -cp AotTest.jar
```

Since Java 25, the single command performs both steps and uses the AOT configuration only internally.

The cache is only valid for the same JDK version and the same class path. If one of them does not match – for example, after a JDK update – the JVM prints a warning and starts without the cache.

## Java 24: Loaded and Linked Classes

With [JEP 483](https://openjdk.org/jeps/483), the JVM stores the classes from the training run in the AOT cache, already loaded and linked. Loading turns a class from its `.class` file into the JVM’s internal data structure; linking verifies the class, prepares its static fields, and resolves its references to other classes. At later startups, it no longer has to read them from the `.jar` files, parse them, load them, and link them.

That is the difference from AppCDS: AppCDS stores the classes only read and parsed. The AOT cache takes them two steps further.

According to the JDK developers, the cache shortens startup by up to 42%. My example program `AotTest`, which only prints the current date, starts in 34.7 instead of 45.0 milliseconds with the cache on Java 27 – 23% less.

If you want to dig deeper: the article [Ahead-of-Time Class Loading & Linking](https://www.happycoders.eu/java/ahead-of-time-class-loading-and-linking/) explains why Java applications start so slowly in the first place and walks through the training run with an example application.

## Java 25: Method Profiles

With [JEP 515](https://openjdk.org/jeps/515), the AOT cache also stores the method profiles from the training run: how often a method is called, which branches are taken, and, for a method called through an interface, which implementations are actually invoked. The C2 compiler can then compile the hot methods right after startup, instead of waiting until C1-compiled code has collected these profiles.

For the warmup, this works. My example program `AotCompile` compiles 50 source files with `javac` in each round. On Java 25, its first round takes 399 milliseconds with a cache without the profiles and 372 ms with the same cache including the profiles – 6.8% less. In rounds 2 to 5, a round takes 112.8 instead of 131.0 ms on average – 13.9% less.

The following chart shows all 100 rounds on Java 25 – with the profiles, the first 30 rounds are faster, after that slower:

{{< img src="aot-method-profiling-rounds-en.svg" alt="Duration of each of the 100 rounds of AotCompile on Java 25 without a cache, without profiles, and with profiles: with profiles, the first 30 rounds are faster, after that the yellow line stays above the other two" class="aligncenter" caption="Duration per round with and without profiles, Java 25 (median of 15 runs)" >}}

In the long run, however, the program becomes _slower_ with the profiles than without any cache. On Java 28, too, a round in rounds 181 to 200 takes 52.7 milliseconds without a cache and 55.4 ms with a cache and profiles from 20 rounds of training – 5.1% more.

I found the reason in the source code of HotSpot: when the JVM writes the profiles into the AOT configuration at the end of the training run, it deletes the lambda classes from them. The C2 compiler then no longer inlines these lambda expressions into the calling code, so the JVM performs a real method call each time instead of executing the lambda’s few instructions directly. In a small example program, `AotLambda`, a round takes 24.0 milliseconds without a cache and 88.5 ms with a cache from five rounds of training – almost four times as long. Neither a longer nor an iterative training run changes this.

If you want to see all measurements and the place in the HotSpot source code where the lambda classes disappear, read the article [Ahead-of-Time Method Profiling](https://www.happycoders.eu/java/ahead-of-time-method-profiling/).

## Java 26: Any Garbage Collector

Besides the classes, the AOT cache also contains Java objects – for example, the `Class` objects of the cached classes and the strings they refer to. Up to Java 25, it stored these objects exactly in the format in which the garbage collector places them on the heap, and the JVM mapped the cache file directly into the heap. That only works if the format matches the garbage collector – a cache created with G1, the Serial GC, or the Parallel GC could not be used with ZGC, and vice versa.

[JEP 516](https://openjdk.org/jeps/516) adds a second, GC-independent format: the JVM reads the objects one by one from the file and builds them on the heap in the format of the current garbage collector. This costs a little more time at startup, but a cache in this format works with any garbage collector, including ZGC. The JVM writes it automatically if the training run does not use compressed oops – for example, with ZGC or a heap larger than 32 GB. A cache from a training run with G1 and a smaller heap keeps the mappable format, and ZGC cannot use its objects; the diagnostic option `-XX:+AOTStreamableObjects` forces the GC-independent format.

How the two formats differ in detail is shown in the article [Java 26 Features](https://www.happycoders.eu/java/java-26-features/#ahead-of-time-object-caching-with-any-gc--jep-516).

## Java 28: Native Code

With [JEP 544](https://openjdk.org/jeps/544), C1 and C2 compile the methods that ran frequently in the training run when the cache is created – C2 the hottest ones, C1 those that were warm but not hot – and the JVM stores this machine code in the cache. The JEP calls it _AOT code_. You do not need a new option for it: the JVM generates the AOT code by default – on x64 and AArch64, the two architectures JEP 544 supports so far.

In my example program, the AOT code brings the largest gain at startup. With the early-access build 28-ea+26, the first round of `AotCompile` takes 514 milliseconds without a cache, 483 ms with a cache without AOT code, and 254 ms with AOT code – 51% less than without a cache. The following chart shows the first 40 rounds of all three variants:

{{< img src="aot-code-compilation-rounds-en.svg" alt="Duration of each of the first 40 rounds of the example program without a cache, with a cache without AOT code, and with a cache with AOT code: the first round takes 514, 483, and 254 milliseconds, from round 10 on the three lines lie between 57 and 82 milliseconds" class="aligncenter" caption="Duration per round with and without AOT code (median of 30 runs)" >}}

The JEP authors measure even more on a Linux system with only two cores, on which the JIT compilers compete with the application for the CPU, so every precompiled method helps all the more: the cache shortens the startup of five framework-based applications by 50 to 70% without AOT code and by 65 to 80% with AOT code.

The AOT code costs space and time when the cache is created, though. Compared with a cache without AOT code from the same training run, the cache of my example program grows from 37 MB to about 85 MB, and the training run and cache creation take about 8 instead of just under 4 seconds.

And the AOT code is only a head start. It can be less optimized than code that the JIT compiler generates in the production run, because C2 compiles it in a separate process without the application’s state – it does not know which classes are already initialized or the values of `static final` fields. So HotSpot counts the calls of each AOT-compiled method and recompiles the method as soon as it has been called often enough.

In my run with 40 rounds, HotSpot replaced 849 of 1,586 AOT-compiled C2 methods. During this exchange, the program is slower than with a cache without AOT code, as the chart above shows: in rounds 11 to 20, a round takes 72 instead of 64 milliseconds.

That also distinguishes JEP 544 from GraalVM Native Image: the application still runs on the JVM, can load classes dynamically, and HotSpot recompiles wherever the AOT code does not fit.

The log messages that show which code HotSpot uses, and the conditions under which the JVM skips the AOT code, are in the article [Ahead-of-Time Code Compilation](https://www.happycoders.eu/java/ahead-of-time-code-compilation/).

{{< note >}}
**Measurement:** All numbers in this article come from a MacBook Pro with an Apple M5 Pro (18 cores) and the G1 garbage collector – with JDK 25.0.2, the early-access builds 28-ea+23 (method profiles) and 28-ea+26 (AOT code), and Java 27 for `AotTest`. I created the Java 28 caches for the method-profile measurements without AOT code (`-XX:-AOTCodeCaching`). The example programs, measurement scripts, and raw data are in the GitHub repository [java-aot-cache](https://github.com/SvenWoltmann/java-aot-cache).
{{< /note >}}

## What This Means in Practice

Three recommendations follow from my measurements:

- **Train with the work your application does after startup:** With AOT code, rounds 6 to 10 of `AotCompile` take 103 milliseconds on average after a training run of five rounds and 72 ms after one of 20 rounds – 30% less; 60 rounds bring nothing more. Without AOT code, on the other hand, longer training slows down the first round on Java 28, because the JVM compiles the methods from the training eagerly, before the program calls them: with profiles from five rounds of training, the first round takes 415 milliseconds, with profiles from 20 rounds 490 ms, with a cache without profiles 417 ms.
- **Create the cache with the same garbage collector and on machines with the same CPU features as in production:** If one of the two does not match, the JVM discards the AOT code without reporting it by default. Start the application once with `-XX:AOTMode=required` after each deployment, for example in a smoke test – then the JVM aborts with an error message instead. The value `required` exists since Java 27; before that, it was called `on`.
- **Measure long-running applications with and without profiles:** Start the application with the same cache once without any further option and once with the following options, and compare the throughput once the application is warm. With `-XX:-AOTReplayTraining`, the JVM ignores the method profiles in the cache but still takes the loaded and linked classes from it; since this is a diagnostic option, it needs `-XX:+UnlockDiagnosticVMOptions`:

```bash
java -XX:+UnlockDiagnosticVMOptions -XX:-AOTReplayTraining \
     -XX:AOTCache=app.aot -jar app.jar
```

On Java 28, `-XX:-AOTReplayTraining` also switches off the AOT code; the comparison then shows what profiles and AOT code bring or cost together.

## Conclusion

The AOT cache has grown with almost every Java version since Java 24: loaded and linked classes in Java 24, method profiles in Java 25, any garbage collector in Java 26, and native code in Java 28. Since Java 25, you get each new layer with the same two commands.

At startup, the full cache pays off most: on Java 28, the first round of my example program takes 254 instead of 514 milliseconds with the full cache. In the long run, the method profiles currently cost performance where hot code calls lambda expressions – 5.1% after 200 rounds in the same program.

I recommend the AOT cache wherever startup and warmup matter – for example, for short-lived processes or services that are restarted frequently. **For applications that run for days, measure the throughput after the warmup with and without profiles before you decide on a cache with profiles.**

All details are in the three articles:

- [Ahead-of-Time Class Loading & Linking](https://www.happycoders.eu/java/ahead-of-time-class-loading-and-linking/) (Java 24, JEP 483)
- [Ahead-of-Time Method Profiling](https://www.happycoders.eu/java/ahead-of-time-method-profiling/) (Java 25, JEP 515)
- [Ahead-of-Time Code Compilation](https://www.happycoders.eu/java/ahead-of-time-code-compilation/) (Java 28, JEP 544)
