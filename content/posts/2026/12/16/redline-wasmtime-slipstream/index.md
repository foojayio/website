---
title: "In Wasmtime's Slipstream: Native Wasm Speed from a Plain JAR"
date: "2026-12-16"
description: "Wasmtime still crossed the line first, but Redline finished in its slipstream, side by side with wazero, with no native library to install."
authors:
  - "andrea-peruffo"
image: "duke-water-skiing-behind-wasmtime.jpg"
categories:
  - "Java Core"
  - "Performance"
related_posts:
  - "endive-1-0-wasm"
  - "a-new-generation-of-java-libraries-is-born-wasm-becomes-the-implementation-detail"
  - "foojay-podcast-98"
  - "rust-jvm"
---

In May we wrote that Endive's first major milestone was bringing in Redline, a native compiler built on [Cranelift](https://cranelift.dev/), the compiler backend inside [Wasmtime](https://wasmtime.dev/). The promise was "native-speed execution *and* the pure-Java packaging story", as we put it in [A New Generation of Java Libraries Is Born](https://foojay.io/today/a-new-generation-of-java-libraries-is-born-wasm-becomes-the-implementation-detail/). When [Endive 1.0](https://foojay.io/today/endive-1-0-wasm/) shipped in June, Redline was still "in the works".

It has shipped since. Redline arrived in Endive 1.1.0 in September, and [Endive 1.3.0](https://endive.run/blog/endive-1.3.0/), out in November, is the third release to carry it. So we raced Redline on Wasmtime's home track, its own benchmark suite. Wasmtime still crossed the line first, but Redline finished in its slipstream, side by side with [wazero](https://wazero.io/), with no native library to install.

Here's why native code matters for Wasm on the JVM, how Redline gets it into a plain JAR, and how to turn it on.

## Beyond the bytecode

Without Redline, Endive's compiler turns each Wasm function into a JVM method, and the JVM's JIT compiler takes it from there. That's what keeps Endive pure Java, running anywhere a JVM does. It also means living within the JVM's limits:

- By default, HotSpot never JIT-compiles a method with more than 8,000 bytes of bytecode, so a large Wasm function stays in the JVM's bytecode interpreter however hot it gets.
- Every method starts out interpreted, until the JIT has seen it run often enough to compile it.

Redline lifts both. Its output is machine code, not JVM bytecode, so HotSpot's size limit doesn't apply. And Cranelift optimizes it while your project builds, so the module's code runs as machine code from the very first call. That's Wasm on the JVM with native speed unleashed, still shipped as a plain JAR.

If that sounds familiar, it's the idea behind [TornadoVM](https://www.tornadovm.org/), which [Foojay has covered before](https://foojay.io/today/hardware-acceleration-for-java-tornadovm-can-do-it/). TornadoVM compiles Java bytecode for GPUs at runtime, so your existing Java code can run on hardware the JVM alone can't use. Redline brings that idea to Wasm on the CPU, and does the compiling at build time.

## Wasm in, machine code out

The obvious way to bring Wasmtime's speed to Java is to wrap Wasmtime behind JNI. That means platform-specific binaries and native toolchains, exactly what Endive exists to avoid. Redline takes another route.

Cranelift is written in Rust, and Rust compiles to Wasm. So we compiled Cranelift itself to a Wasm module, and Endive runs it inside your Maven build. Your module goes in. Machine code for Linux, macOS and Windows, on x86_64 and aarch64, comes out and goes into your JAR as a resource. Endive still generates JVM bytecode for the same module, as the last resort wherever there's no machine code for the platform, so your module keeps running on every JVM from Java 11 up.

## One JAR, every platform

At runtime, nothing compiles your module. The generated class picks the machine code for the current platform, and a runner loads it into memory and calls it:

- on Java 25 and later, through the Panama Foreign Function & Memory API, with the runner as your only extra dependency;
- on Java 11 and later, through [jffi](https://github.com/jnr/jffi), which you add next to the runner.

The Panama runner's core is what James Hamilton's [Java Hello World, Native Edition](https://www.javaadvent.com/2026/12/java-hello-world-native-edition.html) on JVM Advent builds step by step: copy machine code into memory, make that memory executable, and call it through FFM. That post assembles its x86_64 instructions by hand. In Redline, Cranelift writes them.

On any other platform, or with no runner on the classpath, Endive quietly runs the bytecode instead. The same JAR can run natively on one machine and as bytecode on another, and the code that uses it is the same either way. You don't write JNI, install a native toolchain or build a shared library for each platform. You publish one JAR.

## Native, without the native library

The usual way to reach native code from Java is a shared library. You build a `.so`, `.dylib` or `.dll` for each platform, ship them in the JAR, often extract the right one to a temporary directory at startup, load it, and call it through JNI or FFM. Redline's code is native too, but it isn't a native library:

- **Nothing to extract or load.** The runner copies the machine code from the JAR resource into memory it maps itself, and makes that memory executable only once the code is in place. There's no temporary file and no `System.loadLibrary`. The Panama runner ships nothing native at all; the jffi runner relies on jffi's own prebuilt library.
- **No bindings to write.** Compiled Wasm functions use Cranelift's own calling convention. Cranelift also generates, at build time, the small trampolines that bridge it to the platform's C convention, the one FFM and jffi speak. At runtime, the JDK or jffi only connects them to Java.
- **Mistakes become exceptions.** A Wasm module keeps its data in linear memory, a flat block of bytes. Redline's code checks every memory access against it, and also checks for division by zero, invalid indirect calls and stack depth. When a check fails, the module traps: the code returns to Java, you get an exception such as `TrapException`, and the JVM keeps running. A bug in a native library, by contrast, can take down the whole JVM or quietly corrupt memory that isn't its own.
- **Interrupts work.** `Thread.interrupt()` means nothing to C code called through JNI or FFM: the thread stays inside it until the function returns. Redline's code checks a flag at every function entry and every loop iteration. A watchdog thread raises the flag when the calling thread is interrupted, by default within 100 ms, and the call ends with a `WasmInterruptedException`.
- **Exceptions come back intact.** The functions a module imports, WASI included, are plain Java. With raw FFM, an exception thrown from a Java callback terminates the JVM, as the `Linker` documentation warns. Redline catches whatever an import throws, lets the native code return normally, and rethrows the original exception to your caller.
- **The garbage collector cleans up.** An instance keeps its code, linear memory and tables outside the Java heap, and the garbage collector frees them once nothing references them, so calling `close()` is optional.

## How close to Wasmtime?

[Sightglass](https://github.com/bytecodealliance/sightglass) is the Bytecode Alliance's benchmarking suite for Wasmtime and Cranelift. We took 16 of its shootout benchmarks, small C programs covering hashing, ciphers, signatures, sorting, parsing and number crunching. We timed execution only, after warm-up, with no compilation and no instantiation.

We didn't use a quiet lab machine. Everything ran on GitHub-hosted runners: shared virtual machines with 2 vCPUs, noisy neighbours, and hardware that can change from one run to the next. So take these as indicative results, not a precise ranking. We ran the comparison four times, and we only compare runtimes within the same run.

Eleven of the benchmarks run long enough to measure well, between 45 ms and 5.6 s per iteration. On those, Redline ran at 73% to 81% of Wasmtime's speed, depending on the run: the geometric mean of its execution time came out at 1.23x to 1.37x Wasmtime's. wazero, a pure-Go runtime that also compiles Wasm to machine code, came in at 1.33x to 1.52x. The order of the averages was the same in every run: Wasmtime, then Redline, a little ahead of wazero.

{{< gallery cols="1" >}}
redline-four-runs.png | | Dot plot of four benchmark runs, each on a different GitHub-hosted runner. Wasmtime is the baseline at 1.0x in every run. Redline's geometric mean execution time is 1.37x, 1.23x, 1.36x and 1.36x Wasmtime's; wazero's is 1.49x, 1.33x, 1.46x and 1.52x.
{{< /gallery >}}

The other five benchmarks take under 30 ms per iteration, and their timings scatter about three times as much. On those, Redline and wazero both came out ahead of Wasmtime on average, so counting them brings the averages down to 1.09x to 1.23x for Redline and 1.14x to 1.32x for wazero.

Here are the actual timings from the fourth run. Redline came within 20% of Wasmtime on five of the eleven. The gap is widest on matrix, seqhash, sieve and ed25519, which trailed Wasmtime by 1.4x to 2.1x in every run, and on ctype in three runs out of four.

{{< gallery cols="1" >}}
redline-execution-time.jpg | | Dot plot, on a log scale, of execution time per iteration for 11 benchmarks in the fourth run, comparing Wasmtime, Redline and wazero. Redline's time divided by Wasmtime's ranges from 0.99x on random to 1.93x on matrix. For example, matrix takes 150 ms on Wasmtime and 289 ms on Redline, and ed25519 takes 2.85 s and 4.92 s.
{{< /gallery >}}

Some of the gap comes from the checks described above. Redline's code checks every memory access against the memory's current size, where Wasmtime, on 64-bit platforms, lets guard pages in virtual memory catch out-of-bounds accesses instead. It checks for interruption at every function entry and loop iteration, which Wasmtime's default configuration doesn't. And even a direct call goes through a table of function pointers, with a trap check when it returns. The pipelines differ too: Cranelift turns its own intermediate representation into machine code, and Redline feeds it through its own Wasm translator, written in Java, with an older Cranelift release than Wasmtime 51 uses. We haven't measured how much each of these costs, and that's where we're looking next.

## Already shipping in JRuby

Experimental doesn't mean unused. [JRuby](https://www.jruby.org/) 10.1.3.0, released in November, ships [Prism](https://github.com/ruby/prism), the Ruby parser, compiled to Wasm and built with Redline turned on. It sits inside JRuby's own `jruby.jar`, with machine code for all six platforms. JRuby 10 requires Java 21, so it uses the jffi runner.

JRuby can also load Prism as a native library, through jnr-ffi, but it doesn't ship one: you'd build `libprism` for your platform and put it in JRuby's `lib` directory. The Wasm parser needs none of that.

Prism is opt-in, as an alternative to JRuby's default parser. Start JRuby with `-Xparser.prism.wasm=true`, or with `-Xparser.prism=true` when no `libprism` is installed. On any of the six platforms, your Ruby code is then parsed by machine code that Cranelift generated at build time, loaded from a plain JAR.

It works as a drop-in alternative. We timed it against JRuby's default parser on GitHub-hosted runners like the ones above, with JRuby 10.1.3.0 on Java 25, parsing the 825 Ruby files of JRuby's own standard library. In a freshly started JRuby, Prism on Redline got through its first pass of them 1.6x to 2.4x as fast as the default parser. Once the JVM has warmed up, the default parser pulls ahead, and Prism takes 1.3x to 1.5x as long.

## Turning it on

Redline is a switch on `endive-compiler-maven-plugin`, the same Maven plugin that already generates your module's bytecode. Turn it on in the plugin configuration:

```xml
<configuration>
  <name>org.acme.wasm.MyModule</name>
  <wasmFile>src/main/resources/my.wasm</wasmFile>
  <redlineExperimental>true</redlineExperimental>
</configuration>
```

Then add a runner:

```xml
<dependency>
  <groupId>run.endive</groupId>
  <artifactId>redline-runner-experimental</artifactId>
  <version>${endive.version}</version>
</dependency>
```

That's the Panama runner, for Java 25 and later. On Java 11 and later, use `redline-runner-jffi-experimental` instead, plus two `com.github.jnr:jffi` dependencies: the plain artifact and its `native` classifier. If both runners are on the classpath, Endive picks Panama wherever the JDK supports it.

You use the generated `MyModule` exactly as you would without Redline:

```java
try (var instance = MyModule.builder().build()) {
    var f = instance.export("my_function");
}
```

Since the fallback to bytecode is silent, the generated class tells you which path you got:

```java
boolean usingNativeCode = MyModule.nativeProvider().isPresent();
```

One thing does change: if your module imports a memory, a table or a global, create it through `MyModule.imports()`. Modules that declare their own memory, as most WASI modules do, need no change.

## Good to know

- **A bigger JAR.** Machine code is larger than the Wasm it comes from, and by default you get one copy per platform. If you know where you deploy, list just those targets with `redlineTargetsExperimental`.
- **Longer builds.** Compiling for six platforms takes noticeably longer than generating bytecode alone. Listing fewer targets helps here too.
- **Linear memory only.** Redline is for modules that keep their data in linear memory, as C, C++ and Rust do. Modules that use garbage collection (like Kotlin's), exception handling, SIMD, multiple memories or typed function references can't turn it on: Redline fails the build rather than compiling half a module, so those run as bytecode. The [feature table](https://endive.run/docs/experimental/redline#feature-support) has the full list.
- **Experimental.** It's in the artifact names for a reason: the API can change between releases.

## What's next

Redline is experimental, and we're developing it in the open: closing the gap where it trails Wasmtime, and testing it on more real modules.

That's where you come in. Turn on the flag for a module you already run on Endive, check `nativeProvider()`, and measure it on your own workload. Then tell us how it went on [Zulip](https://bytecodealliance.zulipchat.com/#narrow/stream/endive).

The [Redline documentation](https://endive.run/docs/experimental/redline) has the full feature table and every option, and the [Endive 1.3.0 announcement](https://endive.run/blog/endive-1.3.0/) covers everything else that's new.
