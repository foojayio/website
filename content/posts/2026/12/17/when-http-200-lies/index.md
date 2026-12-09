---
title: "When HTTP 200 Lies: Semantic Circuit Breaking in Java with Resilience4j"
description: "See how a WebFlux client can surface hidden downstream failures to Resilience4j, then reproduce the behavior locally without an API key."
image: "cover.jpg"
date: "2026-12-17"
authors: ["vicente-damasceno"]
categories: ["Spring", "Microservices", "AI"]
related_posts:
  - "spring-boot-4-http-interface-clients"
  - "reliable-spring-boot-transactional-outbox"
  - "fail-fast-best-strategy-for-reliable-software"
---

A payment status endpoint returns `HTTP 200 OK`. Your Java client decodes the body and returns it to the caller. The circuit breaker records a successful call. Inside that body, however, the payment provider says it is down for maintenance.

```json
{"status":"error","message":"Payment system under maintenance"}
```

This response comes from the simulated downstream service used below. It illustrates a gap between the HTTP contract and the operation the application needs to perform. A status lookup can also return a legitimate result such as `DECLINED`. The two responses call for different policies. Maintenance can tell you that a dependency is unavailable. A decline can mean the provider is healthy and did exactly what it was asked to do. Opening the circuit on every decline would turn a business outcome into an outage. [HTTP semantics, RFC 9110](https://www.rfc-editor.org/rfc/rfc9110.html#name-200-ok)

## Give the breaker the right signal

A Resilience4j circuit breaker observes the outcome of a decorated call. While closed, it permits calls and records results in a sliding window. Once the minimum number of calls has been recorded, a configured failure rate or slow-call rate can open it. An open breaker rejects calls without invoking the dependency. After a wait, half-open permits a limited number of probes and uses their results to decide whether to close or reopen. The breaker’s job is to act on the outcomes it observes. The client still has to decide what counts as a failure. [Resilience4j CircuitBreaker](https://resilience4j.readme.io/docs/circuitbreaker)

Here is the status lookup from a Spring-managed payment service, before screening. Its `WebClient` is configured to call the local fixture. By default, `retrieve()` turns 4xx and 5xx statuses into errors. With a 200 and a decodable string body, this method emits the string and completes normally. A breaker around the publisher will see that as a successful result. [Spring WebClient response handling](https://docs.spring.io/spring-framework/reference/web/webflux-webclient/client-retrieve.html)

```java
public Mono<String> fetchStatus(String id) {
    return client.get()
            .uri("/fake-downstream/payments/{id}", id)
            .retrieve()
            .bodyToMono(String.class);
}
```

If that JSON contract were stable, I would parse it into a DTO and write an explicit rule for provider unavailability. A documented error code such as `SERVICE_UNAVAILABLE`, an invalid response schema, or an unexpected content type can often be handled with ordinary code. Those rules are fast, explainable, and straightforward to test. Keep a separate representation for expected business outcomes such as a decline.

The harder case is an external interface you cannot change, where an error can arrive as JSON, plain text, or an HTML maintenance page. Rules still make sense for reliable fields and familiar response patterns. A classifier becomes interesting for the remaining cases where variations in the body make a growing list of patterns hard to maintain. An HTML response by itself is only a useful signal when the endpoint’s contract says HTML is unexpected.

## Screen the result inside the breaker

I maintain Semantic Resilience, an MIT-licensed Spring WebFlux starter published as `jev-resilience`. Version 0.2.0 evaluates the values emitted by annotated Spring beans. For the same service method, the change is one annotation. The method needs to be invoked through the Spring proxy, for example from a different bean.

```java
@SemanticCircuitBreaker
public Mono<String> fetchStatus(String id) {
    return client.get()
            .uri("/fake-downstream/payments/{id}", id)
            .retrieve()
            .bodyToMono(String.class);
}
```

With the local heuristic, the maintenance message becomes a `SemanticFailureException`. Resilience4j still owns the breaker. Add `resilience4j-circuitbreaker` and `resilience4j-reactor` to use the programmatic API. In the calling bean, wrap the screened publisher with the Reactor operator. Keep the same breaker instance across calls and put any recovery after the operator so it can record the original outcome. `Mono.defer` leaves invocation of the service until the operator grants permission to subscribe. [Resilience4j Reactor operators](https://resilience4j.readme.io/docs/examples-1)

```java
private final CircuitBreaker payments = CircuitBreaker.of("payments",
        CircuitBreakerConfig.custom()
                .slidingWindowSize(2)
                .minimumNumberOfCalls(2)
                .failureRateThreshold(50)
                .ignoreExceptions(SemanticEvaluationException.class)
                .build());

public Mono<String> guardedStatus(String id) {
    return Mono.defer(() -> paymentService.fetchStatus(id))
            .transformDeferred(CircuitBreakerOperator.of(payments));
}
```

Two calls with the fixture’s maintenance body are enough to open this deliberately small breaker. Without screening, both bodies pass and the breaker stays closed. With screening, both calls produce `SemanticFailureException`, and the third subscription gets `CallNotPermittedException` before it reaches the client. The two-call window makes the behavior easy to reproduce. A production window should reflect the amount and variability of traffic to that dependency.

```mermaid
sequenceDiagram
    accTitle: A breaker observes the error after semantic screening
    accDescr: The first two HTTP 200 maintenance bodies become semantic errors recorded by the breaker. The open breaker rejects the third call without contacting the downstream.
    participant C as Caller
    participant B as Resilience4j
    participant S as Screened WebFlux client
    participant D as Simulated downstream
    loop First two calls
        C->>B: Subscribe
        B->>S: Permit subscription
        S->>D: Request payment status
        D-->>S: HTTP 200 with maintenance body
        S-->>B: SemanticFailureException
        B-->>C: Record and propagate failure
    end
    C->>B: Third subscription
    B-->>C: CallNotPermittedException
```

## Try it without an API key

Use JDK 17 or 21. This starts a Spring Boot 3 application with a simulated downstream and the local heuristic. The artifact is available from JitPack as `com.github.vicente-md:jev-resilience:0.2.0`. These commands use the tagged source and install it locally for the demo. [Maven installation instructions](https://github.com/Vicente-MD/jev-resilience/tree/0.2.0#add-it-to-your-app)

```bash
git clone --depth 1 --branch 0.2.0 https://github.com/Vicente-MD/jev-resilience.git
cd jev-resilience
./mvnw -DskipTests install
./mvnw -f examples/payment-service/pom.xml spring-boot:run
```

In another terminal, call the fixture directly, then go through the annotated service.

```bash
curl -i http://127.0.0.1:8080/fake-downstream/payments/demo
curl -i http://127.0.0.1:8080/payments/demo
```

The first route serves HTTP 200 and the maintenance body. The second returns HTTP 503 because the demo controller maps the semantic failure to a service-unavailable response. To see the before case, restart the app with the mock provider at its default score of zero.

```bash
./mvnw -f examples/payment-service/pom.xml spring-boot:run \
  -Dspring-boot.run.arguments=--resilience.semantic.provider=mock
```

Now the second route also returns the original HTTP 200 body. The HTTP demo isolates the screening behavior. To exercise the breaker state transitions, run the following from the repository root. This regression test uses the real Resilience4j Spring aspect and the local heuristic. It checks that the breaker opens, rejects the next call, and closes after healthy probes once the test explicitly moves it to half-open. [Regression test source](https://github.com/Vicente-MD/jev-resilience/blob/0.2.0/src/test/java/ai/jev/resilience/RegressionTest.java)

```bash
./mvnw '-Dtest=RegressionTest#resilience4jAnnotationOpensRejectsAndRecoversAfterSemanticFailures' test
```

## What a decision model adds

A typed decision endpoint accepts a question such as “Does this payload represent a service outage?” and returns a numeric answer in its API schema. TypeSafe Jev’s Noul primitive returns an estimate for “yes.” OpenAI Decisions exposes a predicate probability. That is a different contract from asking a chat model to write a number in prose or JSON. A numeric field gives the client a stable value to parse and threshold. Calibration takes labeled data. For example, scores near 0.9 should correspond to roughly 90% actual failures among those cases if the model is calibrated for your workload. [TypeSafe System One API](https://docs.typesafe.ai/api/system-one) · [OpenAI Decisions](https://developers.openai.com/api/docs/guides/decisions)

Semantic Resilience keeps that provider-specific parsing out of the breaker. A detector returns a reactive verdict, and the starter checks whether it flags a failure with a score strictly above the configured threshold. The defaults are `0.85` for the application threshold and `750ms` for most providers. The starter supports hosted decision APIs including Jev, Liquid AI, Cloudflare, Microsoft Foundry, Fastino, Perplexity, OpenAI Decisions, and OpenRouter, plus local System One models through Ollama. The 0.2.0 release verified the provider contracts against documentation and local HTTP stubs. Live provider verification remains pending. [Provider reference](https://github.com/Vicente-MD/jev-resilience/tree/0.2.0#providers) · [Ollama System One API](https://docs.ollama.com/api/systemone)

Purpose-built decision models can skip generating a free-form completion, and some APIs bill only for input. Low per-call cost matters when screening runs on the request path, where even a small per-item cost scales with traffic. [Liquid AI decision models](https://docs.liquid.ai/lfm/models/decision-models)

A remote check adds network and inference time before the caller gets a result, even though WebFlux does the I/O without blocking a thread. One evaluation can run per emitted item, so request volume and body size affect both cost and latency. For a Flux, 0.2.0 screens items sequentially to preserve order. Measure the end-to-end latency on representative payloads and account for detector time when configuring the breaker’s slow-call policy. A detector timeout can still contribute to slow-call statistics if the outer breaker’s duration threshold is short.

## Decide what happens when screening fails

Fail-open is the default. When evaluation times out, the detector reports an error, or the UTF-8 payload exceeds the default 32 KiB limit, the starter passes through the original value. This prevents a detector outage from producing a downstream semantic failure, at the cost of passing through bodies that never got screened. With fail-open disabled, these conditions raise `SemanticEvaluationException`. Configure the breaker to ignore it, as above, if its job is to track downstream availability. A detector error and a detected downstream failure should have different operational signals.

Before enabling a remote detector, check what the payload can contain. The body is sent to the provider, and a gateway can add another party to that path. Strip customer identifiers and secrets before screening where possible, or keep evaluation local. Treat the body as untrusted input. Text can steer a model, so a classifier should never be your authorization layer.

Start with a small set of labeled examples that includes healthy responses, legitimate business rejections, and outages. Replay them without opening a breaker first. Pay particular attention to false positives because a handful of them can block traffic to a healthy dependency. Repeat that evaluation when the provider, model, or response format changes. If deterministic rules handle your examples reliably, that is already a useful result.

The repository includes the starter, payment demo, and regression tests. The documentation covers configuration, and the contribution guide explains how to add tests and providers. Feedback on failure cases that are hard to separate from ordinary business outcomes would be particularly useful. [Semantic Resilience repository](https://github.com/Vicente-MD/jev-resilience) · [Project documentation](https://semantic-resilience.vicentemd.com.br/en/) · [Contribution guide](https://github.com/Vicente-MD/jev-resilience/blob/0.2.0/CONTRIBUTING.md)
