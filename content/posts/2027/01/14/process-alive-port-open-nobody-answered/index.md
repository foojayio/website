---
title: "The Process Was Alive, the Port Was Open, and Nobody Answered"
date: "2027-01-14"
description: "An OutOfMemoryError killed Tomcat's acceptor thread, the JVM lived on, and no restart came. What the exit flag catches, what it misses, and a lab to try."
authors:
  - "maksim-kochetkov"
image: "cover.jpg"
categories:
  - "JVM"
  - "Apache Tomcat"
  - "Debugging"
  - "DevOps"
related_posts:
  - "java-kubernetes-jvm-memory-cpu-containers"
  - "java-pod-oomkilled-kubernetes-half-empty-heap"
  - "spring-boot-actuator-health-for-microprofile-developers"
---

In August every API call to our site hung. The home page showed dashes where its numbers should be, which looked like a cosmetic bug. In fact our Java service had run out of memory and lost the one thread that lets callers in.

## One dead thread

The container had 1 GB and we had set no memory flags, so the JVM took [its default quarter](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) for the heap, about 253 MB. That was too little. The log held 61 `OutOfMemoryError`s, and one of them killed Tomcat's acceptor, the only thread that accepts connections. An uncaught error like that ends only its own thread, and the process goes on as long as other non-daemon threads do.

The socket stayed open too, and the kernel kept putting connections in a queue that nobody emptied. We found 101 of them there, which means it was full: Tomcat [asks for 100 by default](https://tomcat.apache.org/tomcat-11.0-doc/config/http.html), and Linux [lets in one more](https://github.com/torvalds/linux/blob/v6.8/include/net/sock.h#L1004-L1007).

{{< gallery cols="1" >}}
queue.jpg | Why callers hang while the process looks healthy | Callers pass the proxy and stop in the kernel queue, full with 101 connections. The acceptor thread behind it is dead. The restart policy sees a running process, and nobody is told that the health check fails.
{{< /gallery >}}

Our restart policy was `unless-stopped`. Docker [restarts a container when it exits](https://docs.docker.com/engine/containers/start-containers-automatically/), and ours never did. When we looked, the health check had failed 179 times in a row, but in plain Docker that only marks the container "unhealthy", and we had no alert on it.

## Why the acceptor didn't survive

Tomcat's [acceptor loop](https://github.com/apache/tomcat/blob/11.0.30/java/org/apache/tomcat/util/net/Acceptor.java) does catch `Throwable`. It hands the error to [`ExceptionUtils.handleThrowable`](https://github.com/apache/tomcat/blob/11.0.30/java/org/apache/tomcat/util/ExceptionUtils.java), and if that returns, it logs the error and goes on accepting.

We called that method from Tomcat 11.0.30 with six throwables. It swallowed `IOException`, `IllegalStateException`, `NoClassDefFoundError` and even `StackOverflowError`. It threw `OutOfMemoryError` and `InternalError` again, as it does with any other `VirtualMachineError`, and that ends the thread.

When a worker in a fixed thread pool dies, [the pool starts a new one](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Executors.html) if it needs it. The acceptor is a plain `Thread` that nobody replaces. If you've written an accept or polling loop of your own, it probably has the same weak spot.

## Try it yourself

Save this as `Lab.java`:

```java
import java.net.*;
import java.util.*;

public class Lab {
    static List<byte[]> kept = new ArrayList<>();
    static ServerSocket server;

    public static void main(String[] args) throws Exception {
        server = new ServerSocket(8089);
        new Thread(Lab::accept, "acceptor").start();
        Thread.sleep(Long.MAX_VALUE);
    }

    static void accept() {
        while (true) try (var s = server.accept()) {
            s.getInputStream().read(new byte[1024]);
            kept.add(new byte[6_000_000]);
            s.getOutputStream().write("HTTP/1.0 200 OK\r\n\r\nok\n".getBytes());
        } catch (java.io.IOException e) { }
    }
}
```

Start it with `java -Xmx32m Lab.java` and run `curl -m 2 http://127.0.0.1:8089/` nine times in another terminal.

On a Mac with JDK 21, 25 and 27 we got the same result each time: four answers, one broken connection and then only timeouts, while `lsof -i :8089` still showed Java listening. With `-XX:+ExitOnOutOfMemoryError` added, the first five calls ended the same way, but then the process quit with exit code 3 and the other four were refused at once. A restart policy can act on that.

{{< gallery cols="1" >}}
lab.png | The nine-call lab, with and without the exit flag | Nine calls. Without the flag: four answers, one broken, four timeouts, process alive. With it: four answers, one broken, four refused, process gone with exit code 3.
{{< /gallery >}}

The lab is simpler than our case: its acceptor uses up the memory itself, while in a real service other threads can do that.

## What the exit flag misses

Java throws `OutOfMemoryError` for more than a full heap, and the flag doesn't see all of it. This is what the same three JDKs did with the flag on:

| What ran out | Message | Process |
|---|---|---|
| Heap | `Java heap space` | exit code 3 |
| Class metadata | `Metaspace` | exit code 3 |
| One array too long | `Requested array size exceeds VM limit` | exit code 3 |
| Direct buffers | `Cannot reserve ... bytes of direct buffer memory` | kept running |
| Native threads | `unable to create native thread` | kept running |
| One string too long | `Required length exceeds implementation limit` | kept running |

For the thread row we asked for an absurdly large stack, for the string row we called `"xx".repeat(Integer.MAX_VALUE)`. The [container memory tests](/today/java-kubernetes-jvm-memory-cpu-containers/) published here in December found the same for direct buffers.

In the lab, a default handler closed the gap for the last three:

```java
Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
    try {
        error.printStackTrace();
    } finally {
        if (error instanceof OutOfMemoryError) Runtime.getRuntime().halt(3);
    }
});
```

It only sees errors that nobody caught, so a `catch (Throwable)` further down still hides them. Tomcat itself catches and logs an `OutOfMemoryError` thrown while it handles a request, so the handler never sees those. We haven't put it into our own service.

## What we changed

```
-XX:MaxRAMPercentage=<share> -XX:+ExitOnOutOfMemoryError
-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=<path on a volume>
```

Don't give the heap the whole container: thread stacks, class data and direct buffers live outside it. The dump is written before the exit, so you can still find out what filled the memory. That needs a writable path and a file name that isn't taken, because the JVM won't overwrite an old dump. If the path is a directory, the file is named after the process ID. Java in a container is often process 1, so a second dump would get the same name: move each one away after a crash. A dump holds everything that was in the heap, user data included, so guard it like your database.

## Let a failed health check do something

If the JVM hangs without quitting, something has to act on the failed check. In Kubernetes [the kubelet restarts a container](https://kubernetes.io/docs/concepts/workloads/pods/probes/) that fails its liveness probe more often than you allow. The same page warns that a badly set probe restarts containers under high load and makes things worse. In plain Docker, put an alert on "unhealthy".

Check the port your callers use. The Spring Boot docs [warn](https://docs.spring.io/spring-boot/reference/actuator/endpoints.html#actuator.endpoints.kubernetes-probes) that with Actuator on a separate port, a probe can succeed while the application "cannot accept new connections". `management.endpoint.health.probes.add-additional-paths=true` adds `/livez` and `/readyz` to the main port.

Then test it with a service that runs but doesn't answer. On a test machine, `kill -STOP <pid>` is enough: our lab kept its port open and every call timed out, until `kill -CONT <pid>` woke it up. If Java is process 1 in a container, send the signal from the host: from inside the container it does nothing. If you get no alert and no restart in between, look at the check itself first. One that only opens a TCP connection can still pass, because the kernel completes it, so ask for a real response. If the check fails and nothing follows, it isn't connected to anything yet.

*The service is [BrewPage](https://brewpage.app/#stats), which we make, with code written with AI help.*
