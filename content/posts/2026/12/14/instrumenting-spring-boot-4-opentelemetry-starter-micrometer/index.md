---
title: "Instrumenting Spring Boot 4 with the OpenTelemetry Starter and Micrometer"
date: "2026-12-14"
description: "How to choose between Spring's OpenTelemetry starter and the community starter in Spring Boot 4, keep Micrometer cardinality bounded, and test OTLP contracts."
authors:
  - "aditya-reddy"
image: "cover.jpg"
categories:
  - Spring
  - OpenTelemetry
  - Observability
  - Performance
  - Tutorials
related_posts:
  - "spring-boot-4-opentelemetry-explained"
  - "opentelemetry-tracing-on-spring-boot-java-agent-vs-micrometer-tracing"
  - "opentelemetry-configuration-gotchas"
  - "micrometer-prometheus-in-spring-boot-kafka-burger-orders"
---

## Key takeaways

- Spring Boot's `spring-boot-starter-opentelemetry` and the OpenTelemetry community's `opentelemetry-spring-boot-starter` configure different instrumentation paths, so choose one before copying dependencies or properties.
- Use Micrometer Observation for application operations in a Spring-managed observability setup, and use the OpenTelemetry API where an existing instrumentation contract requires it.
- Check metric names, units, attributes, sampling, and parent relationships during migration, even when telemetry is reaching the backend.
- Keep dimensions bounded and distinguish the number of requests from the amount of work each request completes.
- Test observations and exported telemetry separately, then check the actual OTLP delivery path with a Collector.

## The dependency name is an architectural decision

An advisor put it this way. Imagine meeting someone at a bar. The conversation is flowing, then the app you’re using together stalls on a slow mobile connection. The conversation stops while you wait for the screen. That example made us rethink what we measured.


While the old and rebuilt stacks ran side by side, I moved latency measurement to the shared gateway so we could compare them from the same point. I added p95 and p99 because a request can succeed and still take long enough to interrupt the conversation.


I also rewrote the OpenTelemetry Demo's Recommendation service in Spring Boot 4, replacing its Python implementation.

A service can return the right response and still record the wrong metric. A trace can include every expected operation and still lose the parent span that explains why they ran. Neither problem necessarily stops a deployment.

Before opening the build file, clear up the two similar starter names. Spring ships `org.springframework.boot:spring-boot-starter-opentelemetry`, while the OpenTelemetry community maintains `io.opentelemetry.instrumentation:opentelemetry-spring-boot-starter`. Both export OTLP, but they wire instrumentation and properties differently. Spring covers the trade-offs in its [OpenTelemetry integration article](https://spring.io/blog/2025/11/18/opentelemetry-with-spring-boot/).

The examples below use Spring's starter for the Micrometer path, and the public Recommendation service uses the community starter. I keep the two paths separate here because mixing their properties is an easy way to spend an afternoon staring at an empty dashboard.

## Choose the API at the application boundary

In a Spring-managed setup, an application operation belongs naturally in Micrometer Observation. Its handlers can produce metrics and spans from one lifecycle. A custom convention gives the operation a consistent name and determines which attributes become metric dimensions. [Micrometer documents these components separately](https://docs.micrometer.io/micrometer/reference/observation/components.html).

For a financial workflow, I would start with a bounded operation such as `planning.calculate`. A calculation type with three known values can be a metric tag. A customer identifier cannot. A request-specific identifier, if appropriate to retain at all, belongs in restricted trace data rather than a metric dimension.

The convention below is an illustrative example, independent of employer code:

```java
import io.micrometer.common.KeyValues;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationConvention;
final class CalculationConvention
        implements ObservationConvention<Observation.Context> {
    @Override
    public boolean supportsContext(Observation.Context context) {
        return true;
    }
    @Override
    public String getName() {
        return "planning.calculate";
    }
    @Override
    public KeyValues getLowCardinalityKeyValues(Observation.Context context) {
        return KeyValues.of("calculation.type", "retirement");
    }
}
```
Pass this convention directly to the intended observation. It accepts a generic context for brevity, so it should not be registered as a convention for every observation in an application. A shared production convention should use a specific context type and restrict `supportsContext` accordingly.

```java
Observation.createNotStarted(new CalculationConvention(), registry)
        .observe(() -> calculator.run());
```
Direct OpenTelemetry instrumentation still makes sense when a shared library already exposes it or when services across languages need to agree on an exact instrument name and attribute schema. Once you pick that route, owning that contract becomes part of the maintenance cost.

Avoid wrapping an HTTP controller that Spring already instruments just to see another span. Spring's [observability reference](https://docs.spring.io/spring-boot/4.0/reference/actuator/observability.html) warns that annotating already-instrumented components creates duplicate observations. Add a business operation when it answers a separate question.

## Wire Spring's starter to an explicit destination

For an existing Boot 4 application whose dependencies are managed by the matching Spring Boot parent or BOM, the observability dependency is:

```xml
<dependency>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-opentelemetry</artifactId>
</dependency>
```
Keep the application's web or messaging starter. The dependency above supplies the observability pieces, rather than replacing the application's transport.

Here is an HTTP OTLP configuration for a Collector reachable as `otel-collector` on the application's container network:

```properties
spring.application.name=planning-example
management.opentelemetry.resource-attributes.service.name=planning-example
management.opentelemetry.tracing.export.otlp.endpoint=http://otel-collector:4318/v1/traces
management.opentelemetry.tracing.export.otlp.transport=http
management.otlp.metrics.export.url=http://otel-collector:4318/v1/metrics
management.otlp.metrics.export.step=10s
management.tracing.sampling.probability=1.0
```
The trace and metric properties have different prefixes. These names appear in the [Boot 4.0 property reference](https://docs.spring.io/spring-boot/4.0/appendix/application-properties/index.html). Full sampling and a ten-second metric step make a local exercise easier to inspect. Choose production values against the traffic volume and the operational question.

From a host process, replace the container hostname with the actual published address. Inside a container, `localhost` refers to that container.

For local inspection, a small Collector configuration can terminate the HTTP OTLP path and print received data:

```yaml
receivers:
  otlp:
    protocols:
      http:
        endpoint: 0.0.0.0:4318
processors:
  batch: {}
exporters:
  debug:
    verbosity: detailed
service:
  pipelines:
    traces:
      receivers: [otlp]
      processors: [batch]
      exporters: [debug]
    metrics:
      receivers: [otlp]
      processors: [batch]
      exporters: [debug]
```
Bind the host's published port to loopback for this local exercise. Detailed output is useful with synthetic traffic. Use the normal secured Collector and backend configuration for production. The [Collector configuration reference](https://opentelemetry.io/docs/collector/configuration/) explains how components become active through pipelines.

Spring's path sends Micrometer metrics through `OtlpMeterRegistry`. It does not route those meters through an OpenTelemetry `SdkMeterProvider`. [Micrometer's OTLP reference](https://docs.micrometer.io/micrometer/reference/implementations/otlp.html) covers the registry's export interval and temporality. A test attached only to an OpenTelemetry metric reader will therefore miss those Micrometer meters.

## Migrate the measurement as well as the application

Treat the old telemetry as an interface with consumers. Before changing dependencies, pick one successful request and one failed request. Record the operation names, units, expected tags, trace relationships, and the queries that use them.

For a Boot 3 service already using Micrometer with an OpenTelemetry tracing bridge and an OTLP metrics registry, the dependency consolidation looks like this:

```diff
- io.micrometer:micrometer-tracing-bridge-otel
- io.opentelemetry:opentelemetry-exporter-otlp
- io.micrometer:micrometer-registry-otlp
+ org.springframework.boot:spring-boot-starter-opentelemetry
```
This is a schematic dependency diff for that arrangement, not a copy of an employer build. Keep dependencies that are independently required by other code, and inspect the resolved graph after consolidation.

Boot 4 also reorganized modules and packages. Use the [Boot 4 migration guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide) when moving imports or custom auto-configuration. Updating the parent version does not establish that a hand-written SDK bean still belongs in the application.

These are the checks I would put next to the dependency change:

| **Change** | **What to compare before accepting it** |
| :---: | :---: |
| Starter or SDK ownership | Which configuration creates the tracer provider and meter registry, and whether an old agent is still attached. |
| Export properties | The effective destination for each signal, including its transport and HTTP path. |
| Naming conventions | The actual exported names and units against dashboard queries and alerts. |
| Context propagation | A request crossing a client call and an executor boundary retains its expected trace relationships. |
| Distribution settings | Histogram boundaries, aggregation temporality, and query windows still answer the original question. |

Micrometer can transform meter names for each monitoring system. Its [naming documentation](https://docs.micrometer.io/micrometer/reference/concepts/naming.html) is a useful reminder that the name in Java is not always the backend query name.

## Decide what one increment means

The public Recommendation service supplies a concrete example. Its `demo.recommendation.requests` counter increments by the number of recommended products. A response containing five products adds five. The name contains “requests”, though the unit is recommendations. That behavior is visible in the [merged service implementation](https://github.com/open-telemetry/opentelemetry-demo/blob/c7b195f4f0a866bd89ceeff3d662df43e2fe69b9/src/recommendation/src/main/java/oteldemo/recommendation/RecommendationService.java).

That distinction changes the query. Dividing an error-request count by the recommendation count would not produce a request error ratio. A response with fewer products changes the denominator even if request traffic is steady.

For a new operation, write the measurement sentence before choosing the instrument: “This counts completed calculations”, or “This counts items returned”. Then use a separate request counter if both questions matter.

For an illustrative planning service, I would begin with completion rate, failure rate, duration distribution, and the saturation of the resource that limits progress. Add queued work and its age if calculations can wait. CPU alone cannot tell you whether a useful result reached the caller.

For a local comparison, generate 100 successful requests for each version and measure them from the same client or gateway. Give the first version 100 responses at 100 ms. Give the second 90 responses at 100 ms and 10 at two seconds. Both have a 100% success rate. In that generated sample, the first version’s p95 and p99 are 100 ms and the second version’s are two seconds. Keep the workload and measurement point the same when you repeat the comparison with your own service.

Include failures and timeouts when you repeat the exercise with them. Measure duration through the end of the request lifecycle and keep the outcome visible, so a timer cannot present only the requests that finished successfully.

## Count dimensions before adding a tag

Suppose an operation has four calculation types, three outcomes, and two regions. There are up to 24 combinations before considering instances, instruments, or histogram representation. Add a customer dimension with 100,000 values, and the possible combinations become 2.4 million. These are illustrative upper bounds, not measurements of a deployed system.

Use stable categories for metric dimensions. Keep raw URLs, customer IDs, request IDs, and unbounded error messages out. If a dimension answers no operational question, remove it before export rather than waiting for a slow dashboard to identify it.

High-cardinality trace attributes also need a purpose. Moving an identifier from metrics to traces does not make it appropriate to collect. For the examples here, synthetic values are enough.

## Follow the trace across the boundary

A child span only links up if the parent context is active when it starts, and network calls also need injection on the sending side and extraction on the receiving side. Finding spans from both services in your backend is not enough on its own. You want to see them connected in the same trace with the right parent-child link.

With Spring-managed HTTP clients, build from the auto-configured `RestClient.Builder`, `WebClient.Builder`, or `RestTemplateBuilder`. Spring's [tracing reference](https://docs.spring.io/spring-boot/4.0/reference/actuator/tracing.html) explains why instantiating a client directly drops automatic propagation, and it also notes the default sampling rate, which catches people off guard when a local test request never shows up.

Across thread pools, test the real executor setup. Thread-local context will not hop to a worker thread just because both methods carry Spring annotations.

The Recommendation service crosses a gRPC boundary, so its [interceptor configuration](https://github.com/open-telemetry/opentelemetry-demo/blob/c7b195f4f0a866bd89ceeff3d662df43e2fe69b9/src/recommendation/src/main/java/oteldemo/recommendation/GrpcTelemetryConfiguration.java) wires OpenTelemetry client and server interceptors through Spring gRPC while its [application configuration](https://github.com/open-telemetry/opentelemetry-demo/blob/c7b195f4f0a866bd89ceeff3d662df43e2fe69b9/src/recommendation/src/main/resources/application.yaml) names the Product Catalog channel. Both pieces are wired explicitly rather than left to starter defaults.

## Make the telemetry contract executable

Start with an observation test. Micrometer's [observation testing module](https://docs.micrometer.io/micrometer/reference/observation/testing.html) checks lifecycle and attributes. The following independent JUnit example checks the metric handler too. It uses a `SimpleMeterRegistry`, so it makes no claim about OTLP delivery:

```java
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
class CalculationMetricTest {
    @Test
    void recordsOneOperationWithoutTheRequestIdAsAMetricTag() {
        var meters = new SimpleMeterRegistry();
        try {
            var observations = ObservationRegistry.create();
            observations.observationConfig()
                    .observationHandler(new DefaultMeterObservationHandler(meters));
            Observation.createNotStarted(new CalculationConvention(), observations)
                    .highCardinalityKeyValue("request.id", "synthetic-request")
                    .observe(() -> {});
            var timer = meters.get("planning.calculate")
                    .tag("calculation.type", "retirement").timer();
            assertEquals(1L, timer.count());
            assertFalse(timer.getId().getTags().stream()
                    .anyMatch(tag -> tag.getKey().equals("request.id")));
        } finally {
            meters.close();
        }
    }
}
```
Put this class and the convention in the test source set. The example needs `micrometer-core`, `micrometer-observation`, and JUnit Jupiter, with versions supplied by the application's dependency management.

Then test the exporter boundary appropriate to the chosen path. The merged Recommendation service's [integration tests](https://github.com/open-telemetry/opentelemetry-demo/blob/c7b195f4f0a866bd89ceeff3d662df43e2fe69b9/src/recommendation/src/test/java/oteldemo/recommendation/RecommendationServiceTests.java) attach an `InMemorySpanExporter` and an `InMemoryMetricReader` to its OpenTelemetry SDK configuration. They compare the counter before and after a call, check parentage, and exercise a catalog failure. The server span can finish after the client receives its response, so the assertions wait for a bounded condition.

Here is the counter assertion from the [public integration test](https://github.com/open-telemetry/opentelemetry-demo/blob/c7b195f4f0a866bd89ceeff3d662df43e2fe69b9/src/recommendation/src/test/java/oteldemo/recommendation/RecommendationServiceTests.java), with the span assertions omitted. The helper reads the catalog points from the in-memory metric reader. One gRPC call adds five to the counter when it returns five recommendations.

```java
long before = recommendationsCounted();
listRecommendations("66VCHSJNUP");
assertThat(recommendationsCounted()).isEqualTo(before + 5);
```

For Spring's Micrometer metrics path, keep the registry test and add an OTLP transport test against a local receiving Collector. Send synthetic traffic, wait through the configured publishing interval, and inspect the received resource, metric name, unit, attributes, and values. An in-memory OpenTelemetry reader cannot replace that test.

## Run the public companion, then change one contract

The Recommendation rewrite was merged in [pull request 3966](https://github.com/open-telemetry/opentelemetry-demo/pull/3966) on October 13, 2026. At merge commit `c7b195f4f0a866bd89ceeff3d662df43e2fe69b9`, it builds with Spring Boot 4.1.1 and Java 21. The article's Boot 4.0 property examples describe the Spring-managed path, rather than claiming that the companion uses those properties.

To inspect a stable companion revision:

```bash
git clone https://github.com/open-telemetry/opentelemetry-demo.git
cd opentelemetry-demo
git checkout c7b195f4f0a866bd89ceeff3d662df43e2fe69b9
cd src/recommendation
./gradlew test
cd ../..
docker compose build recommendation
docker compose -f compose.yaml -f compose.observability.yaml up -d
```
Follow the Demo's [Docker deployment guide](https://opentelemetry.io/docs/demo/docker-deployment/) for host requirements and UI access. The [pinned service README](https://github.com/open-telemetry/opentelemetry-demo/blob/c7b195f4f0a866bd89ceeff3d662df43e2fe69b9/src/recommendation/README.md) describes its starter choice. OpenTelemetry recommends the Java agent as the default for Spring applications, with the community starter serving particular constraints described in its [starter documentation](https://opentelemetry.io/docs/zero-code/java/spring-boot-starter/).

If you want to try this yourself, add a second counter that increments once per completed RPC while keeping the existing recommendation counter. Write a test where the response returns fewer than five products so you can watch the two counters diverge, then force a catalog failure and decide which metric should record the failed attempt.

Even a small exercise like that brings the real design questions out into the open: what unit you are counting, when the lifecycle ends, and how failures show up. Those are the choices worth reviewing before anyone builds the next dashboard.
