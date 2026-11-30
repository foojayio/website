---
title: "Building an adaptive AI gateway in Java: inside Pointsman"
date: "2026-12-16"
description: "Follow a request through Pointsman, from virtual keys and budget reservations to Java Thompson sampling, feedback and durable accounting."
authors:
  - "srinivas-reddy-gouru"
image: "pointsman-routing.png"
categories:
  - "AI"
  - "Java Core"
  - "Developer Tools"
related_posts:
  - "semantic-caching-java-one-extra-zero"
  - "boxlang-ai-deep-dive-part-5-of-7-one-api-17-providers-the-provider-architecture-deep-dive"
  - "boxlang-ai-deep-dive-part-4-of-7-middleware-the-missing-layer-in-every-ai-framework"
  - "context-is-a-budget-eight-levers-and-three-workflow-patterns"
---

When a Java application can call several AI models, choosing one becomes an engineering problem of its own. A fixed traffic split is easy to configure, but it keeps following those weights even when the outcomes change. I wanted to build a gateway that could learn from those outcomes while still respecting the application's permissions and spending limits. That is the idea behind [Pointsman, my open-source AI gateway](https://github.com/srinivas-reddy-gouru/pointsman).

I used AI assistance to prepare this article. The implementation references are pinned to a reviewed source revision, and the Java sampler example below was compiled and run on JDK 21. Its output is a demonstration with illustrative inputs, not a provider benchmark.

The bandit router is the part I most want Java engineers to explore. The surrounding stages make it usable: authenticating an application, deciding which models it may use, admitting work within limits, handling provider attempts, recording usage and learning from the result. Here is how those pieces fit together and where they can help your own application.

## Start with the application boundary

Suppose you are building an assistant that summarizes support conversations. Your application should own the conversation and the business rules, while the gateway owns the provider credentials, routing configuration and shared controls. That separation lets you change a routing group without copying provider selection logic into every Java service that uses it.

Pointsman exposes `POST /v1/chat/completions` for supported synchronous and streaming requests, with model discovery through `/v1/models`. An application presents a Pointsman virtual key and can address a configured model group. The [compatibility contract](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/docs/reference/compatibility.md) describes the supported fields and adapter differences; it is the place to check your client's requirements before connecting it.

The lifecycle below is a map of responsibilities. Some checks repeat for later attempts, and a cache hit takes a different path from a fresh provider call.

| Stage | What Pointsman contributes | What it gives the Java application team |
|---|---|---|
| Identity and access | Virtual keys, inherited model restrictions and separate administrative permissions | Application access that can be managed independently of provider secrets |
| Admission | Request limits, concurrency controls and spend reservations | Shared controls around the cost and pressure of incoming work |
| Input and reuse | Configurable guardrails, exact caching and eligible semantic reuse | Common enforcement and reuse outside application business logic |
| Model selection | Explicit routing strategies and opt-in adaptive bandits | A choice between a fixed policy and selection informed by outcomes |
| Provider execution | Adapter boundaries, bounded fallback and streaming handling | One integration surface with explicit failure behavior |
| Settlement and feedback | Durable usage evidence and attributable outcome feedback | A way to account for work and improve later routing decisions |
| Operations | Dashboard views, metrics and documented deployment procedures | Visibility into what served a request and how the gateway is behaving |

## Give each application its own identity

A support assistant and a batch summarizer may use the same provider account, but they should not have to share the same application credential or model permissions. Pointsman issues virtual keys and resolves them to an identity. Provider credentials remain on the gateway side, so changing an application's access does not require handing it a new provider secret.

The authentication code also handles a subtle cache problem. An identity may be cached before its key expires, so the request filter checks the expiry against the clock on every authentication. It does not trust an earlier cached verdict that the key was usable. Revocation is a separate state change with cache propagation and TTL behavior; expiry does not have to wait for an invalidation message.

For application traffic, the default organization, application, user and key policy path narrows model permissions by intersection. Administrative grants are evaluated separately. This gives a Java team a place to express who may call which models and who may manage configuration, without treating those as the same permission. The implementation is visible in [ApiKeyAuthFilter](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/gateway/src/main/java/dev/pointsman/gateway/identity/ApiKeyAuthFilter.java) and [EffectiveAllowSetCalculator](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/gateway/src/main/java/dev/pointsman/gateway/identity/EffectiveAllowSetCalculator.java).

## Establish the limits before paying for work

A request count, a concurrency limit and a spending budget answer different questions. A caller can stay within a request limit while producing expensive, long answers, and a slow provider can leave many requests occupying capacity at once. Pointsman has separate controls for those concerns.

For spending, the important step is reserving estimated cost before dispatch and reconciling it with the resulting usage. Two requests should not both treat the same remaining allowance as entirely available. Shared counter operations coordinate admission across gateway replicas, while the durable accounting path records reservations and settlement. Model-dependent checks apply again when another provider attempt is considered.

For the application engineer, the benefit is a common spending boundary around calls from multiple services. For the operator, it means that a response needs to explain whether work was refused before dispatch or whether provider work happened and must be accounted for. The [RequestBudgetGate implementation](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/gateway/src/main/java/dev/pointsman/gateway/ratelimit/RequestBudgetGate.java) and [rate-limiting design](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/docs/design/rate-limiting.md) show the boundaries. Reservations use estimates and configured prices, so they should not be confused with a provider invoice.

## Apply input policy and reuse work where it fits

Pointsman provides configurable input and output guardrails, including local checks for sensitive content. A policy can monitor a match or enforce a supported block or redaction. Input redaction happens before cache identity and provider execution, which keeps those later stages aligned with the effective request.

Caching then offers two different opportunities. A process-local Caffeine cache handles eligible exact repeats, while Redis vector search supports eligible semantic reuse with local embeddings and additional verification. This can avoid a new provider call when a reusable answer is available. Current permissions and output policy still matter when replaying it, and approximate similarity is not proof that two requests mean the same thing.

I see these as supporting controls around the router. They are useful when the workload fits them, and they remain configurable when reuse or content transformation would be inappropriate. The [guardrail design](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/docs/design/guardrails.md) and [cache design](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/docs/design/cache.md) explain their execution and failure behavior.

## Let the router learn inside the permitted choices

Once Pointsman has established the eligible candidates, the routing strategy chooses within that set. This ordering is central to the design: a model with an attractive learned score does not regain permission to serve a request that excludes it.

Weighted-random is the default strategy. The stable adaptive modes are opt-in and have two distinct objectives. The cost-only mode learns in the Java gateway from priced usage and operational completion, estimating cost per completed call. The balanced mode uses a separate Python learner to update beliefs from configured outcome signals, with selection still performed locally in Java.

Thompson sampling gives the balanced router a way to favor promising candidates while exploring uncertain ones. Each candidate has a Beta distribution represented by two parameters, `alpha` and `beta`. The sampler draws from each candidate's distribution and chooses the highest draw, with an optional policy weight applied to that draw. A candidate without published parameters uses the uniform `Beta(1, 1)` prior.

This is useful when you want routing to respond to observations instead of changing fixed weights by hand. It also makes the objective important. Operational completion, latency and priced usage describe what happened to a request; an application's rating provides different evidence about whether the answer helped. An HTTP success is not an answer-quality label.

### Run the actual Java sampler

The core [ThompsonSampling class](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/gateway/src/main/java/dev/pointsman/gateway/routing/bandit/ThompsonSampling.java) has no external library dependency. You can run it independently of the gateway to understand the selection step.

In an empty directory, download that exact source revision:

```bash
curl --fail --location --output ThompsonSampling.java \
  https://raw.githubusercontent.com/srinivas-reddy-gouru/pointsman/b9ce94daa8940f691a0885f3dd267019962ccb84/gateway/src/main/java/dev/pointsman/gateway/routing/bandit/ThompsonSampling.java
```

Save the following as `BanditDemo.java`. The model names and posteriors are illustrative; neither represents measurements from a real provider.

```java
import dev.pointsman.gateway.routing.bandit.ThompsonSampling;
import dev.pointsman.gateway.routing.bandit.ThompsonSampling.Beta;
import java.util.List;
import java.util.Map;
import java.util.Random;

public class BanditDemo {
    static final List<String> CANDIDATES = List.of("model-a", "model-b");

    public static void main(String[] args) {
        sample("Cold start", Map.of());
        sample("Illustrative evidence", Map.of(
            "model-a", new Beta(8, 2),
            "model-b", new Beta(4, 6)));
    }

    static void sample(String label, Map<String, Beta> posteriors) {
        var random = new Random(42);
        int a = 0;
        for (int i = 0; i < 10_000; i++) {
            var selection = ThompsonSampling.select(random, CANDIDATES,
                arm -> posteriors.getOrDefault(arm, Beta.UNIFORM));
            if (selection.armId().equals("model-a")) a++;
        }
        System.out.printf("%s: model-a=%d, model-b=%d%n", label, a, 10_000 - a);
    }
}
```

Compile and run with JDK 21:

```bash
javac -d out ThompsonSampling.java BanditDemo.java
java -cp out BanditDemo
```

The output from this example was:

```text
Cold start: model-a=5062, model-b=4938
Illustrative evidence: model-a=9738, model-b=262
```

With equal priors, the split is approximately even. With the supplied posteriors, the candidate with the higher mean receives most selections, while uncertainty still gives the other candidate some selections. These are repeated draws from fixed beliefs. The example does not update beliefs, exercise the gateway's separate exploration floor, or establish savings or model quality. It isolates the selection mechanism that the gateway uses.

## Keep learning off the synchronous selection path

In balanced mode, the gateway reads its local parameter snapshot to make the selection. Outcome reports travel through a bounded asynchronous reporter to the learner, and background polling brings updated snapshots back. A learner outage therefore does not require a synchronous learner call to fail every selection: the router can use the snapshot it already has, or uniform priors if it has never received one.

That separation gives the Java request path a clear responsibility, while making snapshot age and report delivery operational concerns that can be inspected. Cost-only adaptation stays in the gateway entirely; its process-local learned state resets on restart.

Application feedback completes the loop. Pointsman returns decision context that can be submitted through `/v1/feedback`. Signed, key-bound decision receipts allow another replica to attribute eligible feedback within its validity window. Revisions update the observation rather than counting every change of rating as fresh evidence. For a support assistant, a useful signal might be whether a reviewer accepted the generated summary, provided that the team has defined what that acceptance means.

The [outcome-learning guide](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/docs/how-to/turn-on-outcome-learning.md) contains the group configuration and feedback requests. The [bandit strategy](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/gateway/src/main/java/dev/pointsman/gateway/routing/bandit/BanditStrategy.java) shows how the Java gateway applies the selection modes.

## Handle attempts, streams and money as separate outcomes

A provider failure may lead to a bounded fallback attempt, but the later attempt still has to satisfy the applicable permissions, request constraints and budget checks. If delivery is ambiguous, automatically sending the request again could duplicate paid work. Pointsman's durable attempt path preserves that distinction instead of treating every uncertain outcome as a reason to resend.

Streaming makes the distinction especially visible. A client can disconnect after the provider has already done work, and the proxy, gateway and provider have separate connections. Usage may be observed or estimated depending on what was received. An application should also handle in-band SSE errors after streaming has begun. When whole-answer output enforcement is enabled, Pointsman buffers, checks and replays the response, with the corresponding latency tradeoff.

In the supported durable-accounting profile, a per-replica usage journal and a PostgreSQL ledger preserve accounting evidence and support idempotent settlement. The journal contains usage metadata, not prompts or credentials. Dispatch states distinguish observed, estimated, unknown and not-sent outcomes, making the uncertainty visible to the operator. This is part of what I mean by building production controls into the gateway: the accounting follows provider work even when the user-facing delivery is interrupted. The [durable accounting design](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/docs/design/durable-accounting.md) explains the protocol and recovery assumptions.

## Give the operator a way to understand the decision

The dashboard brings model and provider configuration, routing and request inspection into the same tool. Prometheus and Grafana support monitoring, with optional OpenTelemetry tracing. For an adaptive route, I would inspect the requested and served model, decision provenance, snapshot age, fallback reason and feedback delivery together. A routing percentage on its own does not explain why a choice changed.

{{< gallery cols="1" >}}
routing-dashboard.jpg | The public dashboard preview uses sample data and has no live gateway connected. It illustrates the interface, not production traffic or measured performance. | Pointsman routing dashboard showing model-group configuration and connections in demo preview mode
{{< /gallery >}}

The documented deployment gives teams an exercised starting point, and its scope matters. The earlier v1 qualified build completed a 24-hour run against simulated providers, with two gateway replicas on one host. Those results apply to that tested build. The v1.0.1 release includes subsequent changes and is not byte-identical to it, so the earlier run should not be read as a 24-hour qualification of v1.0.1. The run also does not establish real-provider savings or host-level high availability. Experimental extensions such as LinTS and quality-guarded routing are also separate from the stable core bandit modes. Those boundaries are recorded in the [release status](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/docs/release-status.md).

## Try Pointsman with a workload you understand

If your Java application already calls multiple models, I would start with one representative workload and a small permitted candidate set. Establish a fixed-routing baseline, choose an adaptive objective, then compare operational outcomes and your own quality evaluations. Keep the prompts, feedback definition and candidate configuration consistent enough to understand what changed.

You can explore the implementation in the [Pointsman GitHub repository](https://github.com/srinivas-reddy-gouru/pointsman), follow the [setup tutorial](https://pointsman.dev/docs/tutorial/), and use the [key and budget guide](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/docs/how-to/issue-keys-and-set-budgets.md) before enabling outcome learning. Pointsman is self-hosted and Apache-2.0 licensed, with its third-party notices documented separately.

I would like to hear from Java engineers who try it on a real application: which outcome would you want the router to learn from, and what would you need to see before trusting that decision? That feedback is useful both for improving Pointsman and for deciding what evidence the next routing feature should expose.
