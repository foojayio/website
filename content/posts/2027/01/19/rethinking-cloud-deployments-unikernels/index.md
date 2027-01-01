---
title: "Rethinking Application Cloud Deployments: The Unikernel Promise Meets Reality"
date: "2027-01-19"
description: "Benchmarking the same Jakarta Faces application on Docker and the Nanos unikernel on OCI ARM64, exploring throughput and theoretical compute efficiency."
authors: ["angelo-rubini"]
image: "cover.jpg"
categories: ["Cloud", "Arm", "Performance", "FinOps", "Jakarta EE"]
related_posts:
  - "jvm-on-unikernel-nanos-gc-trade-offs-and-heap-uncommit"
  - "aws-nitro-and-cpu-graviton-meets-unikernels"
  - "unikernel-profiling-and-troubleshooting-jvm-on-nanos-unikernel"
  - "java-jakarta-ee-and-the-evolution-of-the-cloud-with-nanos-unikernel"
  - "jakarta-faces-java-web-framework-stateless-edition-marketplace-alifaces"
---

*From Docker to Nanos: Same Java Application, Same Cloud Resources, Less OS, More Requests.*

## 1. The unikernel promise

Unikernels offer a different way to run applications in the cloud: a smaller operating system tailored to a single workload, fewer unnecessary system components, potentially reduced attack surface, and more efficient use of allocated resources.

These are attractive architectural properties, but they are not enough to justify changing an existing deployment. As a software architect, I wanted to answer three practical questions:

- Can I run an existing Java application on a unikernel without rewriting it or replacing the JVM with a native executable?
- Can it keep up with the incoming request rate and sustain throughput as concurrency increases?
- Can it deliver more useful work from the same amount of cloud compute capacity?

To investigate, I deployed the same existing Java web application on two stacks: Docker on Ubuntu and the [Nanos](https://github.com/nanovms/nanos) unikernel, both on Oracle Cloud Infrastructure (OCI) ARM64.

The short answer is that the application ran without code changes and Nanos achieved equal or higher reported median throughput at every load level presented here. The size of the advantage, however, depended strongly on the workload and the load generator.

| Selected result | Docker | Nanos | Change |
|:--|--:|--:|--:|
| Shopping cart, 2 OCPUs, 200 connections (wrk) | 4,347 req/s | 5,685 req/s | **+31%** |
| Health check, 2 OCPUs, 2,000 connections (wrk) | 10,157 req/s | 20,134 req/s | **+98%** |
| Health check, 1 OCPU, 7,000 req/s offered (Vegeta) | 3,734 req/s | 7,000 req/s | **+87%** |
| Shopping cart, 1 OCPU, 1,000 connections (modeled VM-seconds per million requests) | 546 s | 468 s | **−14%** |

These are throughput and derived capacity results, not claims about security, latency, or production service-level equivalence.

## 2. Same application, different software stack

The application is [AliFaces](https://github.com/AngeloRubens/alifaces), a web shop built with Jakarta Faces. Both deployments run the same application build on Open Liberty 26.0.0.8 with Eclipse Temurin 25.0.1+8. Java remains Java: a full JVM with JIT compilation and garbage collection, the same Jakarta EE application server, and the same application code.

{{< gallery cols="1" >}}
fig-architecture.png | Figure 1. The same application, application server and JVM run on different deployment stacks. Schematic, not a component-by-component timing model.
{{< /gallery >}}

The **Docker** deployment runs on an Ubuntu VM, with the application reached through the default Docker bridge network and a published port. The **Nanos** deployment is a VM booting an application-specific unikernel packaged with the JVM and its required files using [OPS](https://github.com/nanovms/ops). The JVM is its only process, but remains multithreaded.

Both targets use the VM.Standard.A1.Flex shape on [OCI Ampere A1 Compute](https://docs.oracle.com/en-us/iaas/Content/Compute/References/arm.htm), where one OCPU corresponds to one physical Arm core. For each comparison, allocated CPU and memory are identical. This means the **same cloud instance shape and CPU family**, not necessarily the same physical host.

| Role | OCI shape | CPU | RAM |
|:--|:--|--:|--:|
| Application target | VM.Standard.A1.Flex | 1 or 2 OCPUs | 2 GB |
| Load generator | VM.Standard.A1.Flex | 4 OCPUs | 8 GB |

If you plan to try this setup on the [Oracle Cloud Free Tier](https://www.oracle.com/cloud/free/), check the [Always Free limits for Ampere A1](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm) against the combined CPU and memory usage of the targets and the load generator.

The load generator runs in its own OCI VM and reaches the target VMs over private IP addresses. The tests use two target VMs, with 30-second warm-up stages. The comparison covers two complete deployment stacks, including their different networking paths, memory visibility and JVM ergonomics. It is not a controlled measurement of Linux kernel overhead or Docker bridge overhead in isolation.

### Two endpoints, two kinds of work

The measurements target HTTP APIs rather than server-side rendered pages:

- **Shopping cart** — `/alifaces/api/cart`: resolves an anonymous shopper, reads the cart and returns JSON.
- **Health check** — `/alifaces/health/ready`: reads a key from the cart store and returns a short JSON readiness response.

The distinction matters. The first performs more application-level processing; the second makes relatively little Java work visible at the HTTP boundary.

### JVM configuration

Both sides ran the same JVM build. The following values were reported by the JVM itself with `-XX:+PrintFlagsFinal`, rather than inferred from the nominal VM RAM.

| Setting | Nanos | Docker bridge |
|:--|:--|:--|
| Maximum heap | 1,632 MiB | 1,562 MiB |
| `-XX:MaxRAMPercentage` | 80.0 | 80.0 |
| Garbage collector, 1 OCPU | G1 (explicit `-XX:+UseG1GC`) | G1 (explicit `-XX:+UseG1GC`) |
| Garbage collector, 2 OCPUs | G1 (JVM ergonomics) | G1 (JVM ergonomics) |
| Transparent huge pages (THP) | On (default) | On (explicit `-XX:+UseTransparentHugePages`) |

The same 80% maximum RAM setting results in about **4.5% more maximum Java heap on Nanos**, because the JVM sees different available memory. We did not force identical absolute heap sizes. THP was enabled by default on Nanos and explicitly enabled on Docker. These are characteristics of the tested configurations, not evidence that either setting caused the throughput differences.

Both deployments used G1 throughout these tests. In my earlier Foojay article, [JVM on Unikernel Nanos — GC trade-offs and heap uncommit](https://foojay.io/today/jvm-on-unikernel-nanos-gc-trade-offs-and-heap-uncommit/), I compared five garbage collectors on Eclipse Temurin 25 and tested how G1, ZGC and Shenandoah return unused heap memory to Nanos.

Both JVM command lines also carried the Open Liberty Java agent (`-javaagent:/wlp/bin/tools/ws-javaagent.jar`), its module-access options (`--add-opens` and `--add-exports`), and the following system properties:

```text
-Djava.awt.headless=true
-Djdk.attach.allowAttachSelf=true
-Duser.home=/tmp
-Djava.io.tmpdir=/tmp
-Djava.security.egd=file:/dev/./urandom
-Duser.country=IT
-Duser.language=it
-Duser.timezone=Europe/Rome
```

Section 8 includes sample wrk and Vegeta commands for the shopping cart endpoint.

## 3. Benchmarking methodology

There is an important distinction between how many connections a service handles and how much demand it receives.

| Tool | What it does | Question |
|:--|:--|:--|
| [wrk](https://github.com/wg/wrk) | Keeps a fixed number of connections busy | How much work gets done at this concurrency? |
| [Vegeta](https://github.com/tsenart/vegeta) 12.13.0 | Offers a fixed request rate | Does the application keep up with demand? |
| Custom Python asyncio client | Logs requests on persistent HTTP connections | Does an independent client show a similar direction? |

I measured Nanos on 30 December 2026. The Docker baseline was measured between 11 and 19 December on VMs of the same shape. The two sets of measurements were not collected side by side, so small differences should not be overinterpreted.

Each reported throughput is the median of individual passes for that configuration. wrk and Vegeta passes ran for 15 seconds; Python passes ran for 30 seconds. The Docker campaign used four wrk threads, a 10-second request timeout, a Vegeta limit of 2,000 workers and, in the asyncio campaign, four client processes sharing the requested number of connections.

Each client measures throughput according to its own reporting method; numerical comparisons are within the same client and load level. In particular, wrk's requests/s should not be treated as proof that every response met an application's success or latency criteria. This article deliberately focuses on throughput rather than tail latency, errors or SLA compliance.

## 4. Performance under fixed demand

With one OCPU and 2 GB RAM, I used Vegeta to offer a sequence of increasing request rates. The diagonal line represents the offered rate being fully delivered.

{{< gallery cols="1" >}}
fig-vegeta.webp | Figure 2. Vegeta fixed-rate test on one OCPU. Each panel has its own vertical scale.
{{< /gallery >}}

At modest demand, both stacks deliver the requested rate. Their behavior diverges as traffic increases.

| Endpoint | Offered req/s | Docker req/s | Nanos req/s | Nanos gain |
|:--|--:|--:|--:|--:|
| Cart | 1,000 | 1,000 | 1,000 | 0% |
| Cart | 2,500 | 2,093 | 2,500 | +19% |
| Cart | 2,750 | 1,996 | 2,576 | +29% |
| Cart | 3,500 | 2,004 | 2,521 | +26% |
| Health | 2,000 | 2,000 | 2,000 | 0% |
| Health | 5,000 | 3,680 | 5,000 | +36% |
| Health | 7,000 | 3,734 | 7,000 | +87% |
| Health | 12,000 | 2,670 | 6,702 | +151% |

For the cart, Nanos still matched the offered 2,500 requests/s at the tested point where Docker delivered about 2,100 requests/s. For readiness, Nanos matched the offered 7,000 requests/s, while Docker delivered approximately 3,700 requests/s.

At higher offered rates, both deployments fall short of demand. At 12,000 health requests/s, Nanos delivers about 56% of the requested rate, despite reporting 151% more throughput than Docker. A large relative gain is therefore not the same as sustaining the full workload.

For an architect, the most useful observation is the difference in the measured demand-to-throughput operating envelope. The point at which the achieved rate falls below demand depends on the client limits and benchmark configuration, not just on the server.

## 5. Performance under increasing concurrency

### One OCPU: up to 15,000 connections

The closed-loop wrk test keeps connections busy with requests. This answers a different question from the rate-controlled test: how much work can the deployment complete under sustained concurrency?

{{< gallery cols="1" >}}
fig-1ocpu.jpg | Figure 3. One-OCPU wrk throughput from 1,000 to 15,000 concurrent connections, with separate scales for the two endpoints.
{{< /gallery >}}

At every recorded level, Nanos reports more throughput than Docker. The shopping-cart gain ranges from approximately **10% to 28%**; the health-check gain ranges from **74% to 86%**. At 15,000 configured concurrent connections, the cart still reaches 1,798 requests/s on Nanos and 1,521 on Docker. These figures describe configured concurrency and achieved throughput, not verified error-free acceptance of every connection.

### Two OCPUs: 100 to 2,000 connections

A second allocated OCPU provides additional compute capacity for the multithreaded workload. The most useful comparison is still between deployments within the same shape.

{{< gallery cols="1" >}}
fig-2ocpu.webp | Figure 4. Two-OCPU wrk comparison. Shopping-cart and health-check panels have different scales.
{{< /gallery >}}

At 200 connections, the cart reaches 5,685 requests/s on Nanos vs 4,347 on Docker (+31%). Across this sweep, Nanos improves cart throughput by approximately 12–31% and health throughput by 72–98%.

The separate high-concurrency cart result at 4,000 connections is more modest: 4,324 requests/s on Nanos vs 4,059 on Docker (+7%).

For the lightweight health endpoint, the additional sweep between 3,000 and 5,000 connections still shows substantially higher throughput on Nanos, although the gain varies with load.

{{< gallery cols="1" >}}
fig-health.webp | Figure 5. Health-check throughput at 3,000, 4,000 and 5,000 concurrent connections on two OCPUs.
{{< /gallery >}}

### An independent client: Python asyncio

To check whether the direction of the result is specific to wrk, I also used a custom HTTP/1.1 client. Four Python asyncio processes share the configured connections and log individual requests.

| Cart connections (2 OCPUs) | Docker req/s | Nanos req/s | Nanos gain |
|--:|--:|--:|--:|
| 3,000 | 3,975 | 4,598 | +16% |
| 4,000 | 3,921 | 4,119 | +5% |
| 5,000 | 3,865 | 3,902 | +1% |

The direction is similar at 3,000 connections, but the advantage narrows as concurrency increases. At 5,000 connections the difference is only about 1%, too small to draw a strong conclusion given the non-simultaneous measurements. This is an important counterbalance to the largest throughput improvements.

## 6. When the application does less, the infrastructure matters more

The most interesting observation is not simply that Nanos achieves greater throughput. It is that the magnitude of the improvement changes significantly depending on the endpoint.

{{< gallery cols="1" >}}
fig-workload-gain.jpg | Figure 6. Relative throughput gain versus Docker in the two-OCPU, 100–2,000-connection wrk sweep. Both workloads use the same percentage scale; percentages are calculated from the rounded throughput values.
{{< /gallery >}}

For the shopping cart, whose request path includes more application logic and serialization, the advantage is moderate. For the readiness endpoint, which performs very little application work, the improvement is considerably larger.

This suggests that the relative cost of the underlying execution and networking stack can become more important as application-level processing decreases. It does **not** establish which percentage of the improvement comes from the kernel, the network path, JVM heap visibility, or any other individual component. Those components were not independently varied or profiled in this experiment.

The distinction has practical implications for services dominated by short, frequent HTTP operations. It also explains why the results should not be transferred directly to a CPU-intensive workload, a different JVM, or an entire microservices architecture without measurement.

## 7. From throughput to FinOps

Cloud capacity is provisioned in units such as OCPU-hours and VM-hours. With the same shape and the same hourly compute price, more requests per second translates into a greater theoretical amount of work per unit of provisioned capacity.

For an illustrative example, take the cart at 1,000 concurrent connections on one OCPU.

| Metric | Docker | Nanos |
|:--|--:|--:|
| OCPUs / RAM | 1 / 2 GB | 1 / 2 GB |
| Observed median req/s | 1,832 | 2,138 |
| Requests per OCPU-second | 1,832 | 2,138 |
| Modeled VM-seconds per million requests | 546 | 468 |
| Relative compute cost per request | 100% | 85.7% |

The estimated compute time per million requests decreases by **14.3%**. Across the one-OCPU cart configurations tested with wrk, the equivalent modeled reduction is approximately 9–22%, calculated as one minus Docker's throughput divided by Nanos's throughput.

The two-OCPU cart result at 200 connections gives a complementary example:

| Metric | Docker | Nanos |
|:--|--:|--:|
| OCPUs / RAM | 2 / 2 GB | 2 / 2 GB |
| Observed median req/s | 4,347 | 5,685 |
| Req/s per allocated OCPU | 2,173.5 | 2,842.5 |
| Modeled requests per hour | 15.65 million | 20.47 million |
| Relative compute cost per request | 100% | 76.5% |

That is **30.8% greater throughput at equal allocated resources**, or **23.5% lower theoretical compute cost per request** at equal hourly price.

{{< gallery cols="1" >}}
fig-finops.png | Figure 7. Theoretical VM-seconds required to process one million cart requests from the two measured operating points. Compare only within each shape.
{{< /gallery >}}

The calculation is straightforward:

```text
VM-seconds = number of requests / observed throughput
Relative compute cost per request = Docker req/s / Nanos req/s
```

For example, a hypothetical fleet of 100 identical two-OCPU Docker VMs operating at the observed 200-connection cart rate would have an aggregate throughput of 434,700 req/s. Under ideal linear scaling, 77 Nanos VMs at their corresponding measured rate would have comparable nominal capacity. This is an illustration of the capacity model, **not a measured fleet-sizing result or predicted cloud-bill saving**.

Real capacity planning needs a representative traffic mix, latency and availability targets, load balancing, safety headroom, redundancy, actual pricing, memory demands, and operational costs. The throughput measurements do not establish that the same SLA would be satisfied after downsizing. The economic opportunity is to test whether a less complex deployment can do more useful work from the infrastructure already purchased.

## 8. Test setup and scope

**Docker baseline.** The container ran Ubuntu 24.04 with the Temurin JRE and Open Liberty. Java started the Liberty server directly, with JVM options passed through `JAVA_TOOL_OPTIONS`. The one-OCPU and later Python runs also used the `-server` switch. Docker used bridge networking and published port 8080.

**Nanos.** I used OPS to package the Java application and its runtime into a bootable Nanos image. The OPS documentation explains how to [build a bootable image](https://github.com/nanovms/ops#build-a-bootable-image) and [inspect its contents](https://docs.ops.city/ops/images).

**Load generator.** These examples show how I tested the shopping cart endpoint with [wrk](https://github.com/wg/wrk) and [Vegeta](https://github.com/tsenart/vegeta). Replace `TARGET_PRIVATE_IP` with the private IP address of each deployment and test them separately.

```bash
BASE="http://TARGET_PRIVATE_IP:8080/alifaces"
C=200

# 30-second warm-up
wrk -t4 -c100 -d30s --timeout 10s "$BASE/api/cart"

# Closed-loop throughput at a configured concurrency
wrk -t4 -c"$C" -d15s --latency --timeout 10s "$BASE/api/cart"

# Fixed-rate traffic, at one of the tested cart rates
R=2500
printf 'GET %s\n' "$BASE/api/cart" | vegeta attack \
  -rate="$R" -duration=15s -connections=2000 \
  -max-workers=2000 -timeout=10s > result.bin
vegeta report -type=json result.bin
```

To test the health endpoint, replace `/api/cart` with `/health/ready`. Appendix A lists the connection counts and request rates for each endpoint, along with all 55 median throughput comparisons.

This is a throughput-focused comparison of two configured deployment stacks. The same shape does not guarantee the same host; the measurement dates differ; the JVM's effective maximum heap differs, and THP is enabled by default on Nanos and explicitly on Docker. The measurements do not establish long-duration production stability, latency equivalence, or SLA compliance. They should be a starting point for application-specific capacity tests rather than a universal benchmark of Docker and unikernels.

## 9. Conclusion: is less really more?

Unikernels are often discussed in terms of simpler deployment artifacts, reduced surface area and fewer general-purpose operating-system components. In this experiment, their potential benefits also extended to the number of requests an existing Java workload could process on a given cloud resource allocation.

No application rewrite was needed. The same conventional JVM and the same application server ran on Nanos. For the tested workloads, the size of the throughput improvement depended on the endpoint, the deployment configuration, and the client. The small gain at high concurrency in the Python experiment is a useful reminder that a unikernel is not automatically more efficient under every condition.

Containers have become a standard deployment unit in modern cloud computing. That does not necessarily mean they are the most efficient execution model for every workload. Java services are a practical opportunity to evaluate alternatives with realistic application code rather than purpose-built native microbenchmarks.

The next step for any architect is to take a representative service, run it on the same cloud instance shape using both deployment models, test the endpoints that users actually call, and evaluate throughput alongside the service's latency and availability requirements.

**Perhaps the next step in cloud efficiency is not always adding more resources, but reconsidering how much software we need between our applications and the hardware.**

## Appendix A. Complete reported median throughput results

Each row shows the median throughput in requests per second, rounded to the nearest whole number. Percentage differences are relative to Docker.

### A.1. Vegeta — 1 OCPU

| Endpoint | Requested/s | Nanos | Docker | Difference |
|---|---:|---:|---:|---:|
| Cart | 1,000 | 1,000 | 1,000 | 0% |
| Cart | 1,500 | 1,500 | 1,086 | +38% |
| Cart | 2,000 | 2,000 | 1,341 | +49% |
| Cart | 2,250 | 2,250 | 2,078 | +8% |
| Cart | 2,500 | 2,500 | 2,093 | +19% |
| Cart | 2,750 | 2,576 | 1,996 | +29% |
| Cart | 3,000 | 2,565 | 1,970 | +30% |
| Cart | 3,500 | 2,521 | 2,004 | +26% |
| Health | 2,000 | 2,000 | 2,000 | 0% |
| Health | 4,000 | 4,000 | 3,758 | +6% |
| Health | 5,000 | 5,000 | 3,680 | +36% |
| Health | 6,000 | 6,000 | 3,843 | +56% |
| Health | 7,000 | 7,000 | 3,734 | +87% |
| Health | 8,000 | 6,608 | 3,868 | +71% |
| Health | 9,000 | 6,359 | 3,867 | +64% |
| Health | 10,000 | 7,076 | 3,875 | +83% |
| Health | 11,000 | 6,594 | 2,980 | +121% |
| Health | 12,000 | 6,702 | 2,670 | +151% |

### A.2. wrk — 1 OCPU

| Connections | Cart Nanos / Docker | Difference | Health Nanos / Docker | Difference |
|---:|---|---:|---|---:|
| 1,000 | 2,138 / 1,832 | +17% | 8,011 / 4,303 | +86% |
| 2,000 | 2,363 / 1,849 | +28% | 7,531 / 4,059 | +86% |
| 3,000 | 2,287 / 1,803 | +27% | 7,283 / 3,982 | +83% |
| 5,000 | 2,144 / 1,803 | +19% | 6,672 / 3,830 | +74% |
| 7,500 | 2,042 / 1,722 | +19% | 6,513 / 3,740 | +74% |
| 10,000 | 1,821 / 1,658 | +10% | 6,305 / 3,534 | +78% |
| 15,000 | 1,798 / 1,521 | +18% | 5,688 / 3,270 | +74% |

### A.3. wrk — 2 OCPUs, main sweep

| Connections | Cart Nanos / Docker | Difference | Health Nanos / Docker | Difference |
|---:|---|---:|---|---:|
| 100 | 5,080 / 4,486 | +13% | 23,616 / 12,146 | +94% |
| 200 | 5,685 / 4,347 | +31% | 23,735 / 13,000 | +83% |
| 400 | 5,200 / 4,259 | +22% | 21,926 / 12,205 | +80% |
| 600 | 5,131 / 4,215 | +22% | 21,291 / 12,361 | +72% |
| 800 | 4,797 / 4,114 | +17% | 21,396 / 12,066 | +77% |
| 1,000 | 4,710 / 4,021 | +17% | 21,383 / 11,982 | +78% |
| 1,500 | 4,634 / 4,012 | +15% | 20,190 / 11,509 | +75% |
| 2,000 | 4,416 / 3,953 | +12% | 20,134 / 10,157 | +98% |

### A.4. wrk — 2 OCPUs, extended sweep

| Connections | Health Nanos | Health Docker | Difference |
|---:|---:|---:|---:|
| 3,000 | 13,361 | 9,778 | +37% |
| 4,000 | 17,118 | 10,244 | +67% |
| 5,000 | 15,969 | 10,777 | +48% |

Additional shopping-cart result, 4,000 connections: Nanos 4,324 req/s; Docker 4,059 req/s (+7%).

### A.5. Python asyncio — 2 OCPUs

| Endpoint | Connections | Nanos | Docker | Difference |
|---|---:|---:|---:|---:|
| Cart | 3,000 | 4,598 | 3,975 | +16% |
| Cart | 4,000 | 4,119 | 3,921 | +5% |
| Cart | 5,000 | 3,902 | 3,865 | +1% |

