---
title: "Java on Kubernetes: JVM Memory and CPU in Containers, Tested on JDK 17, 21 and 25"
date: "2026-12-22"
description: "What Java 17, 21 and 25 detect inside container limits, when a pod is OOMKilled with exit code 137 instead of throwing OutOfMemoryError, and how CPU limits change the garbage collector and thread pools."
authors:
  - "fahri-cap"
image: "cover.jpg"
categories:
  - "Kubernetes"
  - "Performance"
  - "OpenJDK"
  - "JVM"
related_posts:
  - "java-pod-oomkilled-kubernetes-half-empty-heap"
  - "how-one-large-java-fleet-enabled-transparent-huge-pages-without-the-memory-bloat"
  - "what-makes-java-containers-secure"
  - "aot-cache-sigill"
canonical: "https://www.oreonit.com/java-kubernetes-jvm-memory-cpu-containers/"
---

Every modern JDK is container-aware, so it is tempting to set a pod's memory limit, add `-XX:MaxRAMPercentage=75` and move on. That works until a pod is OOMKilled with exit code 137 while its heap is nearly empty, or a service with a two-CPU limit turns out to be running the Serial garbage collector. We measured what Java 17, 21 and 25 (Temurin JDK builds) actually detect and do inside container limits, and reproduced the failures we see most often. Every number below comes from those runs.

## What we tested

- Eclipse Temurin 17.0.21.1+2, 21.0.13.1+2 and 25.0.5.1+2, from the `eclipse-temurin:<n>-jdk` images. JDK images rather than JRE images, because the JRE images have no `jcmd`.
- Docker 27.3.1 on cgroup v2 (Ubuntu 26.04, kernel 7.0), on a 16-thread AMD laptop.
- Limits set with `docker run --memory`, `--memory-swap` and `--cpus`.

Kubernetes enforces a container's `resources.limits` through the same cgroup v2 files (`memory.max` and `cpu.max`), and turns `requests.cpu` into `cpu.weight`. We tested with Docker, not a cluster, so the JVM saw the same limits it would see in a pod, but the timings come from one busy machine and are only indicative.

The test classes are small: one prints what the JVM detected, one fills the heap, one fills direct buffers, one starts threads, one runs a CPU-bound parallel stream, and one is a `com.sun.net.httpserver` server with a single endpoint. The detection program:

```java
import java.lang.management.ManagementFactory;
import java.util.concurrent.ForkJoinPool;

public class Info {
    public static void main(String[] args) {
        Runtime rt = Runtime.getRuntime();
        long mib = 1024 * 1024;
        System.out.println("availableProcessors=" + rt.availableProcessors());
        System.out.println("maxMemory(MiB)=" + rt.maxMemory() / mib);
        System.out.println("commonPool.parallelism=" + ForkJoinPool.commonPool().getParallelism());
        ManagementFactory.getGarbageCollectorMXBeans()
            .forEach(gc -> System.out.println("gc=" + gc.getName()));
    }
}
```

## Check what the JVM sees

Start here in any container:

```bash
docker run --rm --memory=512m --memory-swap=512m --cpus=1.5 eclipse-temurin:25-jdk java -XshowSettings:system -version
```

```text
Provider: cgroupv2
Effective CPU Count: 2
CPU Quota: 150000us
Memory Limit: 512.00M
Memory & Swap Limit: 512.00M
```

Without `--memory-swap`, Docker allowed as much swap again and the last line read `1.00G`. Kubernetes does not give containers swap by default, so set the two equal when you reproduce pod behaviour.

Two things to notice. A quota of 1.5 CPUs becomes an effective count of 2: the JVM rounds up. And do not use `MaxRAM` from `-XX:+PrintFlagsFinal` for this check: it showed 137438953472 (128 GiB) in our runs unless `MaxRAMPercentage` was also set on the command line. `-XshowSettings:system` and `-Xlog:gc+init` show what the JVM really detected.

## Default heap and garbage collector by limit: Serial GC or G1

JDK 17, 21 and 25 gave identical results in every row (the one difference we found between them is in the next section):

| Limit | CPUs seen | Default `MaxHeapSize` (25%) | `MaxHeapSize` with `MaxRAMPercentage=75` | Default GC | Common pool parallelism |
|---|---|---|---|---|---|
| 512 MiB, 1.5 CPU | 2 | 128 MiB | 384 MiB | Serial | 1 |
| 1 GiB, 2 CPU | 2 | 256 MiB | 768 MiB | Serial | 1 |
| 2 GiB, 0.5 CPU | 1 | 512 MiB | 1536 MiB | Serial | 1 |
| 2 GiB, 2 CPU | 2 | 512 MiB | 1536 MiB | G1 | 1 |
| 4 GiB, 4 CPU | 4 | 1024 MiB | 3072 MiB | G1 | 3 |

What the table shows:

- **The default heap is a quarter of the limit** at every size we tested (very small containers follow other rules). A 1 GiB pod with no flags gets a 256 MiB heap, and the other three quarters are left for non-heap memory, which is far more than most services need. The initial heap is 1/64 of the limit.
- **The heap sizes in the table are the configured maximum (`MaxHeapSize`).** With Serial GC, `Runtime.maxMemory()` reports a little less, because one survivor space is never usable: 123 MiB for 128, 247 for 256 and 742 for 768.
- **The JVM only picks G1 by itself with at least 2 CPUs and at least 1792 MiB.** Below either threshold it picks Serial GC. This is the rule for the default choice, not a requirement of G1: you can still select G1 yourself on a smaller container. We checked the boundary on JDK 25 with two CPUs: 1791m gave Serial, 1792m gave G1. A 2-CPU, 1 GiB pod, a very common size, runs Serial GC unless you choose a collector.
- **The common ForkJoinPool gets CPUs minus one, with a minimum of one.** With two CPUs, parallel streams run with a parallelism of 1 (plus the calling thread, which joins in). What `CompletableFuture` does at that size depends on the JDK.
- **`-Xmx768m` and `-XX:MaxRAMPercentage=75` gave exactly the same heap on a 1 GiB limit.** The percentage just follows the limit when someone changes it.

## CompletableFuture and the common ForkJoinPool on two CPUs: Java 25 is different

When the common pool's parallelism is below 2, JDK 17 and 21 do not use it for `CompletableFuture` tasks that are given no executor: they start a new thread for each task. JDK 25 uses the common pool whatever its size. We ran four `CompletableFuture.runAsync` tasks that each sleep for one second, with `--cpus=2`:

| JDK | Thread that ran `supplyAsync` | Four blocking 1-second tasks |
|---|---|---|
| 17 | `Thread-0` | 1,003 ms |
| 21 | `Thread-0` | 1,004 ms |
| 25 | `ForkJoinPool.commonPool-worker-1` | 4,009 ms |

On JDK 25 the four tasks ran one after another on the pool's single worker. If your code makes blocking calls in `supplyAsync` or `runAsync` without an executor, and the pod has two CPUs or fewer, an upgrade to JDK 25 can make it several times slower. Pass your own executor for blocking work.

## Exit code 137 (OOMKilled) or OutOfMemoryError: which one you get

All of these ran with `--memory=512m --memory-swap=512m`, and all three JDKs behaved the same:

| Case | Result | Exit code | OOMKilled |
|---|---|---|---|
| `-Xmx1g`, filling the heap | Reached 400 MiB, then the kernel killed it. No Java error was printed. | 137 | true |
| `MaxRAMPercentage=75`, filling the heap | `java.lang.OutOfMemoryError: Java heap space` | 1 | false |
| The same plus `-XX:+ExitOnOutOfMemoryError` | `Terminating due to java.lang.OutOfMemoryError: Java heap space` | 3 | false |
| The same plus `-XX:+CrashOnOutOfMemoryError` | Core dump written inside the container | 139 | false |
| `MaxRAMPercentage=75`, filling direct buffers | `OutOfMemoryError: Cannot reserve 10485760 bytes of direct buffer memory (allocated: 387973120, limit: 389283840)` | 1 | false |
| The same plus `-XX:MaxDirectMemorySize=64m` | Same error with `limit: 67108864` | 1 | false |
| Direct buffers with `-XX:+ExitOnOutOfMemoryError` | Same error as two rows up; the flag did nothing | 1 | false |
| `MaxRAMPercentage=75 -Xss1m`, starting threads | Killed after about 2,000 threads | 137 | true |

The first row is the classic mistake: a heap larger than the limit. The JVM never sees an error, the kernel ends the process, and your logs show nothing except the restart. With the heap sized from the limit, the JVM throws `OutOfMemoryError` itself, and `-XX:+ExitOnOutOfMemoryError` turns that into an immediate exit with code 3, so Kubernetes restarts a pod that is otherwise left half-broken. It is not a graceful shutdown: the JVM stops at once and shutdown hooks do not run. It also does not cover every `OutOfMemoryError`: the direct buffer error is thrown by library code, not by the JVM itself, and with the flag set the process still exited with code 1.

The direct buffer row shows a default worth knowing: **the default `MaxDirectMemorySize` equals the usable maximum heap** (`Runtime.maxMemory()`: the limit of 389,283,840 bytes in the error is 371 MiB). With a 75% heap, the heap and direct buffers together can be allowed far more than the limit. In a variant on JDK 25 with the whole heap committed up front (`-XX:InitialRAMPercentage=75 -XX:+AlwaysPreTouch`), filling direct buffers got the container killed before it reached 100 MiB of buffers. Set `MaxDirectMemorySize` explicitly if you use Netty, NIO or anything else that allocates direct memory.

## Memory outside the heap: why MaxRAMPercentage is not the whole pod

The thread case was killed with an almost empty heap. Native Memory Tracking (`-XX:NativeMemoryTracking=summary`, then `jcmd <pid> VM.native_memory summary`) just before the kill on JDK 25:

| | Committed |
|---|---|
| Total | 421,981 KB |
| Heap | 8,192 KB (of 393,216 KB reserved) |
| Thread stacks | 376,712 KB, 1,707 threads |

JDK 21 and 17 looked the same (386,216 KB and 393,076 KB of stacks). `MaxRAMPercentage` limits the heap; it does nothing for thread stacks, metaspace or the code cache, and for direct buffers it only moves the default limit along with the heap. That is why the usual advice is 75% rather than 90%: the rest of the limit is for everything else.

A minimal service gives a baseline for the JVM's own overhead, before frameworks, agents and libraries are added. Our single-endpoint HTTP server at a 1 GiB limit, after 2,000 requests:

| JDK and options | NMT committed | Heap committed | Non-heap | Cgroup memory.current |
|---|---|---|---|---|
| 25, `MaxRAMPercentage=75` | 49,249 KB | 16,384 KB | about 33 MB | 50,130,944 B |
| 21, `MaxRAMPercentage=75` | 45,449 KB | 16,384 KB | about 29 MB | 49,156,096 B |
| 17, `MaxRAMPercentage=75` | 43,457 KB | 16,384 KB | about 27 MB | 48,066,560 B |
| 25, `MaxRAMPercentage=75 -XX:InitialRAMPercentage=75 -XX:+AlwaysPreTouch` (heap committed and touched up front) | 820,947 KB | 786,432 KB | about 34.5 MB | 861,650,944 B (80% of the limit) |
| 25, the same with 80% | 872,932 KB | 839,680 KB | about 33 MB | 918,102,016 B (86% of the limit) |

For JDK 25 the non-heap part broke down as class data sharing 13,928 KB, code 8,745 KB, metaspace 2,383 KB, arenas 2,255 KB and threads 1,604 KB (19 threads). A real application with frameworks, more classes and more threads will need several times that, so measure your own service with NMT rather than copying a percentage. Also ignore the "reserved" totals in NMT (about 2.19 GB here): reserved address space does not count against the limit. Committed memory is the better guide, but it is not the same number as the cgroup's: in the table, `memory.current` is within 4 MB of NMT in the small runs (slightly below it on JDK 25) and about 21 MB above it with the heap touched up front. NMT does not see memory allocated by native libraries, and committed pages only count against the limit once they are touched. So read NMT next to `memory.current` and `memory.stat`. NMT also costs some performance, so decide deliberately whether to leave it on in production.

## CPU limits: what the JVM counts, and throttling

Detection was the same on all three JDKs:

- `--cpus=0.5` with 2 GiB: `Using Serial`, `CPUs: 16 total, 1 available`.
- `--cpus=2`: `Using G1`, `CPUs: 16 total, 2 available`, two parallel GC workers.
- `--cpuset-cpus=0-2`: 3 CPUs.
- `--cpu-shares=4096` with no quota: all 16 host CPUs. **The JDK ignores CPU shares, which is what Kubernetes CPU requests become.** A pod with a CPU request and no CPU limit sees every CPU on the node, unless a cpuset or the static CPU manager policy narrows it, and sizes its GC threads, JIT compiler threads and thread pools for the whole machine. `-XX:ActiveProcessorCount` is the way to bring that down. It only changes how the JVM sizes itself; it does not limit how much CPU the process can use, so test with and without it.

We then timed a CPU-bound parallel stream (counting primes below 3,000,000) on JDK 25, five runs after two warm-ups:

| Configuration | CPUs seen / pool parallelism | Times (ms) | Throttled periods |
|---|---|---|---|
| `--cpus=1` | 1 / 1 | 889, 903, 996, 823, 868 | 60 of 69 |
| `--cpus=2` | 2 / 1 | 546, 538, 566, 769, 712 | 10 of 45 |
| `--cpus=4` | 4 / 3 | 291, 285, 287, 278, 310 | 1 of 24 |
| `--cpus=1 -XX:ActiveProcessorCount=8` | 8 / 7 | 1009, 1004, 1018, 997, 999 | 76 of 78 |

Telling the JVM it has eight CPUs under a one-CPU quota made it about 12% slower, and the time spent throttled went up roughly tenfold, from 5.0 to 48.9 seconds in total. The kernel adds that figure up per CPU run queue that is throttled, not per thread: with eight busy threads spread over many host CPUs, several run queues are throttled at the same moment, which is why the total is longer than the run itself. Use `ActiveProcessorCount` to bring the JVM's view down to what the pod may use, not to push it above the limit.

## A Kubernetes starting point

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: hello-jvm
spec:
  replicas: 1
  selector:
    matchLabels: { app: hello-jvm }
  template:
    metadata:
      labels: { app: hello-jvm }
    spec:
      containers:
        - name: app
          image: registry.example.com/hello-jvm:1.0.0   # your own image, built on eclipse-temurin:25-jre
          command: ["java", "-cp", "/app/classes", "Hello"]
          env:
            - name: JAVA_TOOL_OPTIONS
              value: >-
                -XX:MaxRAMPercentage=75
                -XX:+ExitOnOutOfMemoryError
                -XX:MaxDirectMemorySize=64m
          ports:
            - containerPort: 9090
          resources:
            requests:
              cpu: "1"
              memory: 1Gi
            limits:
              cpu: "2"
              memory: 1Gi
```

We did not apply this to a cluster. We ran the same options in Docker with `--memory=1g --cpus=2`: the JVM printed `Picked up JAVA_TOOL_OPTIONS: ...` and reported 2 CPUs, a 742 MiB usable heap (768 MiB maximum) and Serial GC. That last point is the one to act on: at 2 CPUs and 1 GiB you get Serial GC by default. If your service needs G1's shorter pauses, either give it 1792 MiB or more, or set `-XX:+UseG1GC` and test it.

## Checklist

- Run `java -XshowSettings:system -version` in the image and check the memory limit and CPU count it reports.
- Size the heap from the limit and never above it. `-XX:MaxRAMPercentage` follows the limit when it changes; a fixed `-Xmx` is fine if you change both together.
- Leave room for non-heap memory: measure it with Native Memory Tracking under real load.
- Set `-XX:MaxDirectMemorySize` if anything allocates direct buffers.
- Add `-XX:+ExitOnOutOfMemoryError` so a JVM that runs out of heap exits instead of limping on. It does not catch direct buffer errors.
- On two CPUs or fewer, give `CompletableFuture` an executor for blocking work, above all on JDK 25.
- Know which GC you get: below 2 CPUs or 1792 MiB the default is Serial.
- Without a CPU limit, check how many CPUs the JVM sees and consider `-XX:ActiveProcessorCount`.
- Set `--memory-swap` equal to `--memory` when you reproduce this in Docker: without it, Docker allows swap.
- Read exit codes together with the logs: 137 with `OOMKilled: true` is the kernel, 3 is `ExitOnOutOfMemoryError`, and 1 was our uncaught `OutOfMemoryError` but can be any other failure.

## How we tested

The test classes, scripts and raw output are on GitHub: [oreondev/blog-labs, jvm-containers](https://github.com/oreondev/blog-labs/tree/main/jvm-containers).

The runs were made on 9 December 2026 with the JDK builds and Docker version listed at the top. The image digests were `sha256:856cb055a80d` (17-jdk), `sha256:e96f80a2a472` (21-jdk) and `sha256:52caa0722fa6` (25-jdk). The Java classes were compiled once with `javac --release 17` and run on each JDK, so the source launcher's in-memory compilation did not affect the memory figures. Out-of-memory and NMT runs set `--memory-swap` equal to `--memory`. NMT stack figures are a snapshot taken when `jcmd` ran, and threads kept starting while it ran, so cgroup readings taken at another moment differ. The CPU timings come from a laptop with other work running (load average about 8) and are meant to show direction, not absolute speed.
