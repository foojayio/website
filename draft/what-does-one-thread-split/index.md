---
title: "What does one thread split?"
date: "2026-01-01"
description: "Two tasks at once, but on one thread. What did we actually split? An experiment with TickSnick reports, and where it bites: long tails and deadlocks."
authors:
  - "andrey-minogin"
image: "cover.png"
categories:
  - "Performance"
  - "Profiler"
  - "Java Core"
canonical: "https://minogin.com/what-does-one-thread-split/"
related_posts:
  - "virtual-thread-pinning-field-guide"
  - "debugging-virtual-threads-java-25"
  - "the-flame-graph-was-wrong-by-57x-so-im-building-a-profiler"
---

We have two `compute()` tasks, each taking about a second of pure CPU work. One after another, on one thread. Let's run them under [TickSnick](https://ticksnick.com) and look at the report:

```
          |  Time  |    Work    | Cost
Op        | Wall v | Executions |  Mean
----------+--------+------------+------
compute   |  2.01s |          2 | 1.01s
----------+--------+------------+------
```

We want both tasks done in one second. How?

## Two threads

The classic way: give each task its own thread.

```java
var pool = Executors.newFixedThreadPool(2);
var a = pool.submit(() -> compute());
var b = pool.submit(() -> compute());
a.get();
b.get();
```

The report:

```
          |  Time  |    Work    | Cost  |          Parallelism
Op        | Wall v | Executions |  Mean | Threads   [Running   Blocked]
----------+--------+------------+-------+------------------------------
compute   |  1.02s |          2 | 1.02s |     2.0        2.0        0.0
----------+--------+------------+-------+------------------------------
```

Two tasks finish as fast as one. No surprise: each thread does its half of the work, on a core of its own.

## One thread

Now let's jump into the non-blocking world. Here a task is usually a call: an HTTP request, a database query. Two requests, each taking about a second. Now we only have one thread, but we still want both tasks to be done in one second.

Wait. What's the gain? There is only one thread. Whatever two tasks do on one thread, they do one after another. Right?

Let's try anyway.

```java
var client = HttpClient.newBuilder()
    .executor(Executors.newSingleThreadExecutor())
    .build();
var a = client.sendAsync(request, BodyHandlers.ofString());
var b = client.sendAsync(request, BodyHandlers.ofString());
CompletableFuture.allOf(a, b).join();
```

The report:

```
             |  Time  |    Work    | Cost  |        Concurrency         | Parallelism
Op           | Wall v | Executions |  Mean | Concurrent Working Waiting |     Threads
-------------+--------+------------+-------+----------------------------+------------
request      |  1.01s |          2 | 1.00s |        2.0      0%    100% |         0.0
- off thread |  1.01s |            |       |                            |
-------------+--------+------------+-------+----------------------------+------------
```

Two requests at once, on one thread, each about a second: as fast as one. And look: Waiting 100%, and the whole time is off thread. Nothing was running. So what did we split?

The waiting. Each request spends almost its whole second waiting for the server, and waiting needs no thread. Both requests wait at the same time, and the thread only steps in for the few milliseconds of real work when an answer arrives.

A line of work that can wait without holding a thread is called a strand. While it waits, it is a ghost: open, but on no thread at all. Here a strand is a request; you also know it as a coroutine, a virtual thread, a callback.

## What it means for you

When you deal with non-blocking ops, concentrate on the waiting time: the time a strand spends neither working nor blocking any thread, being a ghost.

Consider the analogies:

```
Blocking            Non-blocking
--------            ------------
parallel            concurrent
thread              strand
work time           wait time
```

And the corresponding issues you solve:

```
Blocking            Non-blocking
--------            ------------
longest runnable    latest callback
thread pool limit   connection pool limit
thread deadlock     virtual thread deadlock
```

The analogy holds all the way down. Say a batch is slow and we hunt its long tail. In the blocking world we look for the longest runnable: the task that worked the most, and any profiler shows it, because it worked on a thread. In the non-blocking world we look for the latest callback: the strand that waited the most. And no thread-based profiler shows it, because while it waited, it was a ghost.

Deadlocks work the same way. Two threads take two `ReentrantLock`s in opposite order and stop forever. A thread dump shows both, and the JVM even names the deadlock for you. Now run the same code on virtual threads. A virtual thread that waits for a lock leaves its carrier thread: it is a strand. The deadlock is the same, but `jstack` shows a JVM that looks idle, and `findDeadlockedThreads()` returns nothing. The two strands wait for each other as ghosts. A coroutine `Mutex` in Kotlin deadlocks just as quietly.

Work splits across parallel threads, wait splits across concurrent strands.

## P.S. How TickSnick sees off-thread time

A CPU profiler samples running threads. In the non-blocking case it sees almost nothing because there's no work on threads. A wall-clock profiler does better: it shows threads parked in `join` and in `epoll_wait`. But it shows threads waiting, not strands: which request or coroutine waited, and how many waited at once, is not in any stack.

[TickSnick](https://ticksnick.com) counts time per operation, not per thread. So it sees the waiting too, and that is what the report above shows: Concurrent 2.0, two requests open at once; Waiting 100%, nothing working the whole time; and all of it off thread.

*Performance, explained*
