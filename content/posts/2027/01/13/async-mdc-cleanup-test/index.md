---
title: "Your Spring @Async MDC Cleanup Test Can Pass With a Broken Decorator"
date: "2027-01-13"
description: "Two requests can log the right IDs while a worker holds a stale one. Catch the leak with a read between tasks, then prove the test works."
authors:
  - "utkarsh-sinh"
image: "mdc-probe.jpg"
categories:
  - "Spring"
  - "Testing"
related_posts:
  - "logging-best-practices-mdc-ingestion-and-scale"
  - "jpa-stock-race-spring-tests"
  - "instrumenting-spring-boot-4-opentelemetry-starter-micrometer"
---

You can delete the cleanup line from a Spring `TaskDecorator` and still get two correct HTTP responses.

```text
worker-1 requestId=demo-17
worker-1 requestId=null
```

The first request has an ID. The second has none. Both assertions pass. Yet between calls, `worker-1` still holds `demo-17`.

[Nabeel Ahmed’s experiment at Gradient](https://www.gradientco.net/engineering/spring-boot-mdc-async/) shows a retry picking up a previous request’s ID. Here the next task clears that ID on entry. How can a test see what the first task left behind?

## Follow one request

In the [demo project](https://github.com/utkarshsinh/async-mdc-demo), start [Spring Boot 4.2.1](https://spring.io/blog/2026/12/17/spring-boot-4-2-1-available-now/) with the decorator disabled. Use JDK 21 and Maven 3.9.x.

```sh
mvn spring-boot:run -Dspring-boot.run.arguments=--demo.propagate=false
```

Once you see `Started Demo`, run these in another terminal.

```sh
curl -fsS 'http://127.0.0.1:8080/check?tagged=true'
curl -fsS 'http://127.0.0.1:8080/check'
```

For the tagged request, the controller puts `demo-17` in [SLF4J’s mapped diagnostic context (MDC)](https://www.slf4j.org/apidocs/org/slf4j/MDC.html). It calls a separate bean’s `@Async("worker")` method and waits for its result so you can see the worker’s value in the response.

These were the first request’s logs with propagation disabled.

```text
[http-nio-127.0.0.1-8080-exec-2] controller requestId=demo-17
[worker-1] worker requestId=null
```

[Logback keeps MDC per thread](https://logback.qos.ch/manual/mdc.html). [Spring’s async proxy](https://docs.spring.io/spring-framework/reference/integration/scheduling.html) submits the call to another thread here. The log pattern `%X{requestId:-null}` prints `null` when that thread has no ID.

## Carry one key and put it back

[Nicky Bass Mølholm showed how to propagate MDC with a decorator](https://moelholm.com/blog/software_engineering/2017/07/24/spring-43-using-a-taskdecorator-to-copy-mdc-data-to-async-threads) back in 2017. For this one-key example, wrap a single-thread JDK executor named `pool` in a Spring [TaskExecutorAdapter](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/core/task/support/TaskExecutorAdapter.html). The `worker` bean registers the decorator with `adapter.setTaskDecorator(new RequestIdDecorator())`.

```java
final class RequestIdDecorator implements TaskDecorator {
    @Override
    public Runnable decorate(Runnable task) {
        String submitted = MDC.get("requestId");
        return () -> {
            String previous = MDC.get("requestId");
            try {
                install(submitted);
                task.run();
            } finally {
                install(previous);
            }
        };
    }

    static void install(String id) {
        if (id == null) {
            MDC.remove("requestId");
        } else {
            MDC.put("requestId", id);
        }
    }
}
```

The caller captures the ID at submission. The worker saves its own value and restores it on exit. Other MDC keys stay untouched.

Stop the server with Ctrl+C, restart with `mvn spring-boot:run` and repeat both requests. These were the worker logs.

```text
[worker-1] worker requestId=demo-17
[worker-1] worker requestId=null
```

Omit just `install(previous);` and the second task still calls `install(null)` before it logs. That single call erases the evidence.

## Read before the next reset

[The Turtle Code’s example](https://medium.com/codex/your-spring-boot-request-has-a-trace-id-why-do-its-async-logs-lose-it-644bbeeea61f) also checks an unwrapped task. Here the test submits a read directly to `pool`, bypassing the adapter so the read can’t reset the ID.

```java
private record Sample(Thread thread, String id) {}

private Sample probe() throws Exception {
    return pool.submit(() -> new Sample(Thread.currentThread(), MDC.get("requestId")))
            .get(5, TimeUnit.SECONDS);
}
```

Take three samples around the two HTTP calls. The helper `get` checks for HTTP 200 and returns the trimmed response body.

```java
Sample start = probe();
assertNull(start.id());
assertEquals("worker-1 requestId=demo-17", get("/check?tagged=true"));
Sample gap = probe();
assertEquals("worker-1 requestId=null", get("/check"));
Sample end = probe();

assertSame(start.thread(), gap.thread());
assertSame(gap.thread(), end.thread());
assertNull(gap.id(), "MDC left behind by the tagged task");
assertNull(end.id());
```

A future can complete before the decorator’s `finally` finishes. The [single worker executes tasks sequentially](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/Executors.html#newSingleThreadExecutor(java.util.concurrent.ThreadFactory)), so the probe can run only after that wrapper returns. Comparing `Thread` objects catches a replacement worker even if its name matches.

On macOS or Linux, run `sh verify-leak.sh` from the unchanged project. It tests the fix, then repeats both tests in a temporary copy with only the restore line removed. These were the local results.

| Test | With cleanup | Without cleanup |
| --- | --- | --- |
| Check both HTTP responses | Passed | Passed |
| Also check the worker between calls | Passed, `null` | Failed, `demo-17` |

The second response tells you how the next task started. To check how the first task finished, read the worker before anything can reset it.
