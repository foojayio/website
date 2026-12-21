---
title: "One JAR, Not One Class Loader"
date: "2027-03-09"
description: "BTrace 3.0 packages the agent, client, and compiler together while keeping most implementation classes out of the target application's loader."
authors:
  - "jaroslav-bachorik"
image: "header.jpg"
categories:
  - "Java Core"
  - "Developer Tools"
  - "Observability"
related_posts:
  - "btrace-3-classfile-api"
  - "btrace-3-rebuilt-with-coding-agents"
  - "who-instruments-the-instrumenters"
  - "ahead-of-time-method-profiling"
---

## A guest in someone else's process

The earlier articles in this series treated BTrace as something you point at an application. From the JVM's side the picture is less tidy. Once the agent is loaded, BTrace is code running inside your application's process, next to your application's classes, for as long as the JVM lives. It is a guest, and the first duty of a guest is not to rearrange the furniture.

For a Java agent, the furniture is the classpath. BTrace isn't a small program. It carries a compiler for probes, a bytecode manipulation library, a network protocol, and a command-line client, along with the libraries those depend on. Your application very likely has some of the same libraries somewhere in its own dependencies, at versions you chose. The packaging problem that BTrace 3.0 set out to solve is how to bring all of that into the process without your application ever noticing it is there.

## Why the obvious packaging fails

The simplest way to ship an agent is to put everything in one JAR and make it visible everywhere. An agent has a legitimate reason to want this. The methods it rewrites belong to classes loaded by all sorts of class loaders, including the JVM's own, and the code it injects into them must be able to find the agent's classes. The one place that every class in a JVM can see is the *bootstrap* class loader, the root that loads `java.lang.String` and the rest of the core library. The Java instrumentation API lets an agent add a JAR to that loader's search path, and many agents do.

The trouble comes from how class loading resolves names. A class loader asks its parent first and uses its own copy only if the parent has none. The bootstrap loader is everyone's ultimate parent. So if the agent's JAR on the bootstrap path contains version 9 of a bytecode library, and the application ships version 7 of the same library, every request for those classes is answered from the agent's copy. The application now runs against a library version it was never tested with, and it finds out through a `NoSuchMethodError` in code that has nothing to do with tracing. The application can't override this, because the parent always wins.

BTrace 2.x avoided the collision by splitting itself into three files, `btrace-boot.jar`, `btrace-agent.jar`, and `btrace-client.jar`, so that only the classes meant for the bootstrap path ended up on it. That kept the bootstrap path lean, at a price: the code assumed the three files sat next to each other at run time. That holds when you unpack a distribution archive. It doesn't hold when the tool is resolved from a Maven repository or launched through JBang, where each artifact is fetched on its own.

So 3.0 began with two requirements that pull against each other. It should be one file, because one file can't get separated from itself. And nearly everything in that file must stay invisible to the application.

## Hiding classes in plain sight

The solution isn't mine. I borrowed the concept from [dd-trace-java](https://github.com/DataDog/dd-trace-java), Datadog's open-source Java tracing agent, which ships as a single JAR and keeps most of its classes inside it as `.classdata` entries that only its own class loader reads. It has to coexist with whatever dependencies its host applications bring, which is the same problem BTrace has. What follows is how BTrace 3.0 applies the idea.

The idea depends on a detail of how the JVM finds classes in a JAR. Asked for `com.example.Foo`, a loader looks for an entry named `com/example/Foo.class`. If no such entry exists, the class doesn't exist as far as that loader is concerned, whatever else the file contains.

BTrace 3.0 uses this to keep two kinds of content in one archive. The classes that must be visible everywhere, about two hundred of them, are stored normally. Everything else is stored under `META-INF/btrace/` with its extension changed from `.class` to `.classdata`:

```text
btrace.jar
├── io/btrace/boot/Loader.class                ordinary entry
├── io/btrace/core/annotations/BTrace.class    ordinary entry, the probe API
├── META-INF/btrace/agent/...classdata         agent implementation
├── META-INF/btrace/client/...classdata        client and compiler
└── META-INF/btrace/shared/...classdata        used by both
```

The `.classdata` entries are complete, valid class files. They are only misnamed, and that is enough: when the whole JAR is placed on the bootstrap path, the bootstrap loader finds the ordinary entries and walks straight past the rest. The project calls this a *masked* JAR.

Something still has to load the masked classes, and BTrace brings its own class loader for that. It knows to look under one of the `META-INF/btrace/` sections, read the `.classdata` bytes, and define a class from them. When the JAR is used as an agent, BTrace creates one such loader for the `agent` section. When it is run as a command-line tool, it creates one for the `client` section. Either one falls back to `shared` for classes both sides need. These loaders are private to BTrace. No application class loader has them as a parent, so nothing they define can ever be handed to application code by accident. The bytecode library is in there, at whatever version BTrace needs, and your application's copy is untouched.

This is what the title means. There is one JAR on disk, and inside the process there are several loaders, each seeing a different slice of it.

## What has to stay visible

The masking can't cover everything, and the part that remains is where the design gets delicate.

When BTrace instruments one of your methods, it inserts a call from your class into BTrace's runtime. Your class has to be able to resolve that call, and so does the probe's own handler code. Since the instrumented class could have been loaded by any loader at all, the types on both ends of that call must be visible from everywhere, which brings us back to the bootstrap loader. So the probe API, the entry point, a set of runtime helpers, and a relocated copy of the logging API they use stay at the root of the JAR as ordinary classes.

Two rules follow, and both come from the fact that the JVM identifies a class by its name *and* the loader that defined it.

The first is that a root class must never be duplicated in a masked section. If the agent's private loader defined its own copy of a runtime helper, the JVM would treat it as a different type from the bootstrap copy that instrumented code refers to, and the two halves of BTrace would no longer be talking about the same objects. This is why the agent's loader is created with the bootstrap loader as its direct parent. It asks bootstrap first, gets the shared copy, and can't pick up a stray duplicate from the application's classpath on the way.

The second is that a root class must never depend on a masked one. The bootstrap loader can't see into the masked sections, so a root class that mentions an agent-internal type would fail with a linkage error the first time the JVM tried to resolve it, possibly deep inside an application method. The Java documentation for adding to the bootstrap path warns about exactly this.

Neither rule is hard to state, and both are easy to break by accident. Moving a class from one module to another or adding one innocent-looking import to a runtime helper is enough. So the build doesn't rely on anyone remembering them. One test compares the root of the built JAR against an explicit list of the classes allowed there and checks that everything those classes refer to is also visible to bootstrap. Another checks that no class appears in more than one place where a copy would shadow the other. A change that widens the bootstrap surface or leaks an internal type into it fails the build before it can fail in somebody's service.

## What the design costs

The layout isn't free, and the costs fall on whoever works on BTrace itself. Every new class needs a deliberate home, and the wrong choice shows up as a class-loading error and not as a compile error. Features that cross from instrumented code into the agent have to do it through types at the root, which keeps that surface small and also makes it rigid. And the JAR can no longer be understood by listing its contents, since most of what it contains will never be loaded under the name it is stored by.

It is also worth being clear about what this isolation is for. It separates BTrace's dependencies from your application's so that neither disturbs the other. It is not a security boundary. Code in the agent's loader is as privileged as any other code in the process, and the controls that govern what probes may do, covered in the third article, are a separate matter.

The lesson I would pass on to anyone building an agent or an instrumentation library is that packaging and class loading are two decisions and need to be made separately. Shading a dependency under a new package name prevents name collisions, but it doesn't decide which loader defines the class. Splitting into several JARs doesn't isolate anything if they all end up on the same loader's path. In BTrace 3.0 the answer to "how many files?" is one, and the answer to "who can see what?" is settled inside that file, entry by entry.

[Inside BTrace 3.0](https://jbachorik.github.io/posts/btrace-3-under-the-hood) on my blog covers the fat agent, a single-jar build for Spark and distroless images, and [BTrace 3.0 Extensions](https://jbachorik.github.io/posts/btrace-3-extensions) shows how extensions stay off the application's classpath.

## References

- [BTrace 3.0.0 migration guide](https://github.com/btraceio/btrace/blob/v3.0.0/docs/Migration-2.x-to-3.0.md)
- [Masked JAR architecture](https://github.com/btraceio/btrace/blob/v3.0.0/docs/architecture/MaskedJarArchitecture.md)
- [dd-trace-java, the source of the `.classdata` concept](https://github.com/DataDog/dd-trace-java)
- [`MaskedClassLoader` source](https://github.com/btraceio/btrace/blob/v3.0.0/btrace-boot/src/main/java/io/btrace/boot/MaskedClassLoader.java)
- [`BootstrapClosureTest`](https://github.com/btraceio/btrace/blob/v3.0.0/btrace-dist/src/test/java/io/btrace/dist/BootstrapClosureTest.java)
- [`MaskedSectionOverlapTest`](https://github.com/btraceio/btrace/blob/v3.0.0/btrace-dist/src/test/java/io/btrace/dist/MaskedSectionOverlapTest.java)
- [Java Instrumentation API: `appendToBootstrapClassLoaderSearch`](https://docs.oracle.com/en/java/javase/24/docs/api/java.instrument/java/lang/instrument/Instrumentation.html#appendToBootstrapClassLoaderSearch(java.util.jar.JarFile))
