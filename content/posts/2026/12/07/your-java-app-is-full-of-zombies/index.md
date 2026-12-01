---
title: "Your Java App Is Full of Zombies"
date: "2026-12-07"
description: "Most of the code your Java app ships never runs. Zombie4J, a free Java agent, finds the dead JARs and the CVEs whose vulnerable code actually ran."
authors:
  - "geertjan-wielenga"
image: "your-java-app-is-full-of-zombies.jpg"
categories:
  - "Security"
  - "Tools"
  - "JDK Flight Recorder"
  - "OpenTelemetry"
related_posts:
  - "instrumenting-java-code-to-find-and-handle-unused-classes"
  - "java4shell-jvm-base64-intrinsic"
  - "java4shell-are-we-exposed"
  - "a-closer-look-at-jfr-streaming"
  - "reviewing-cve-2022-42889-arbitrary-code-execution-vulnerability-in-apache-commons-text-text4shell"
  - "ai-assisted-unused-dead-code-removal"
---

Most of the code your Java application ships never runs, and some of that code has CVEs. [Zombie4J](https://github.com/geertjanw/zombie4j) is a small, free, open-source Java agent that tells you which JARs are dead weight, and whether the vulnerable code behind each known CVE has ever executed in production.

## The problem: scanners can't see what runs

Open the dependency tree of a typical Spring Boot service and count. A few hundred JARs, tens of thousands of classes. Your code calls a small fraction of them. The rest came along with something you needed: a transitive dependency, a starter that pulls in five libraries for one feature, a JAR nobody remembers adding.

Dependency scanners are good at telling you that `commons-text 1.9` is on your class path and that it has [Text4Shell](/today/reviewing-cve-2022-42889-arbitrary-code-execution-vulnerability-in-apache-commons-text-text4shell/). They can't tell you whether your application ever touches the interpolator that makes Text4Shell exploitable. So every finding looks equally urgent, the list grows faster than anyone can patch, and the one alert that matters drowns among fifty that don't.

The JVM, on the other hand, knows exactly which classes it loaded. We just never ask it.

## The idea: two set operations

Zombie4J rests on two simple equations:

- **Zombie code** = classes shipped − classes loaded. A JAR where not one class was observed loading during the monitoring window is reported as a zombie JAR: delete it, and every CVE in it goes with it. A class not observed loading may still load in an unmonitored scenario (a rare error path, a feature flag off today, or batches that run at other times).
- **Reachable CVEs** = vulnerable classes observed loading ∩ known vulnerable symbols. If `JndiLookup` was never observed loading, Log4Shell was not observed as reachable in that service during the window. If `ScriptStringLookup` was observed loading, Text4Shell moves to the top of your list. Note: class loading alone does not prove a vulnerable method executed.

That turns one flat list of findings into three piles:

| Status | Meaning | What to do |
|---|---|---|
| REACHABLE | The vulnerable class was observed loading during the monitoring window | Patch now |
| ZOMBIE JAR | No class in the JAR was observed loading during the monitoring window | Remove the dependency |
| DORMANT | The JAR is used, the vulnerable class was not observed loading during the window | Patch in the normal cycle |

When there's no data on which class carries a vulnerability, the JAR is reported as in use and needing a patch, the safe default.

## How Zombie4J works

Zombie4J is one JAR with no dependencies. It works on any OpenJDK 17+ distribution and has four parts, all of them in the [Zombie4J repository](https://github.com/geertjanw/zombie4j). The idea of an instrumenting agent that finds unused classes isn't new: Johannes Bechberger showed how to build one in [Instrumenting Java Code to Find and Handle Unused Classes](/today/instrumenting-java-code-to-find-and-handle-unused-classes/). Zombie4J adds the inventory, the CVE data and a way to get the results out of production.

**The agent** is a `java.lang.instrument` agent with a `ClassFileTransformer` that always returns `null`. It never changes a byte, so the JIT compiles exactly the code it would compile without it. Its only cost is one hash-set lookup per class load, which stops once the application has warmed up.

```java
public byte[] transform(ClassLoader loader, String className, Class<?> redefined,
                        ProtectionDomain pd, byte[] bytes) {
    if (className != null && redefined == null) {
        recorder.onLoad(className, location(pd), true); // record, never modify
    }
    return null;
}
```

**The inventory** runs on a background thread. The first time the agent sees a code source, it hashes the JAR with SHA-1, reads its Maven coordinates from `META-INF/maven/**/pom.properties` and lists every class it contains. It handles plain JARs, class directories, WARs and both Spring Boot fat-JAR layouts (the classic `jar:file:...!/` and the `jar:nested:` URLs of Boot 3.2+). The same inventory runs from the command line, so you can produce it in CI from the artifact you deploy.

**The export** writes NDJSON to a local file, sends OTLP/HTTP to any OpenTelemetry backend, or both. The OTLP exporter uses only the JDK's `HttpClient`, because an agent should never put a library on your class path. It honours the standard `OTEL_EXPORTER_OTLP_ENDPOINT`, `OTEL_EXPORTER_OTLP_HEADERS` and `OTEL_SERVICE_NAME` variables.

**The analysis** is [one DuckDB SQL file](https://github.com/geertjanw/zombie4j/blob/main/analysis/zombie.sql). `zombie4j osv` looks up every artifact on [osv.dev](https://osv.dev). DuckDB then joins three things: what shipped, what loaded and what's vulnerable.

## Try it

Build the agent from the repository:

```bash
git clone https://github.com/geertjanw/zombie4j
cd zombie4j
mvn package
```

Then run your application with the agent, ideally in staging or production, for as long as you can. From the repository root:

```bash
java -javaagent:target/zombie4j.jar=out=data/events/orders-1.ndjson,service=orders \
     -jar orders.jar
```

Create an inventory of the deployed artifact:

```bash
java -jar target/zombie4j.jar inventory orders.jar --out data/shipped.ndjson
```

Look up known vulnerabilities and run the report, combining the shipped inventory with agent events:

```bash
java -jar target/zombie4j.jar osv data/shipped.ndjson data/events/*.ndjson --out data/vulns.ndjson
duckdb < analysis/zombie.sql
```

On a small demo application with three vulnerable dependencies, the triage looks like this:

```
┌─────────────────────┬─────────┬─────────────────────┬───────────────────────────────────────────┐
│ artifactId          │ version │ name                │ status                                    │
├─────────────────────┼─────────┼─────────────────────┼───────────────────────────────────────────┤
│ commons-text        │ 1.9     │ Text4Shell          │ REACHABLE: vulnerable code ran, patch now │
│ commons-collections │ 3.2.1   │ Commons Collections │ ZOMBIE JAR: delete the dependency         │
│ log4j-core          │ 2.14.1  │ Log4Shell           │ DORMANT: vulnerable code never ran        │
└─────────────────────┴─────────┴─────────────────────┴───────────────────────────────────────────┘
```

Three critical findings with the same severity become one to patch today, one to delete and one to patch in the normal cycle. The report also gives the headline numbers: how many JARs are zombies, and what percentage of the shipped code never ran.

To send the events to an observability backend instead, point the agent at it with the usual OpenTelemetry variables. From the repository root:

```bash
export OTEL_EXPORTER_OTLP_ENDPOINT=https://your-otlp-endpoint
export OTEL_EXPORTER_OTLP_HEADERS="Authorization=Bearer $TOKEN"
java -javaagent:target/zombie4j.jar=out=none,service=orders -jar orders.jar
```

Each event arrives as a log record (`zombie4j.loaded`, `zombie4j.jar`, `zombie4j.runtime`) with its details as attributes, ready for a dashboard or an alert when a vulnerable class loads for the first time.

## An example: Java4Shell

The same "is it alive?" question works for code that isn't in a JAR at all. [Java4Shell (CVE-2026-114938)](/today/java4shell-cve-2026-114938-what-it-is-who-is-affected-and-what-to-do-now/), disclosed on 17 November 2026, is a heap out-of-bounds write in HotSpot's AVX-512 Base64 decoder. It sits in the JDK, so dependency scanners don't see it, and the version number alone doesn't settle it. An instance is only exposed when four things hold at once: a vulnerable build, an x86-64 CPU with AVX-512 VBMI, the Base64 intrinsic switched on, and attacker input reaching a decoder that C2 has compiled. [Java4Shell From the JVM Side](/today/java4shell-jvm-base64-intrinsic/) goes deeper into each of those.

Three of those four only exist in the running process, so the agent reads them there. It gets the CPU flags from `/proc/cpuinfo` and the effective `UseBASE64Intrinsics` and `UseAVX` values from `HotSpotDiagnosticMXBean`. It records which library first loaded `java.util.Base64$Decoder`, and it listens to [JFR](/today/a-closer-look-at-jfr-streaming/) compilation events for the moment C2 compiles `decode0`. These are three events from a test gateway that parses `Authorization: Basic` headers, with some fields left out:

```json
{"type":"runtime","runtimeVersion":"21.0.13.1+2-1-24.04.1-Ubuntu",
 "cpuAvx512Vbmi":true,"useAVX":"3","useBase64Intrinsics":"true"}
{"type":"loaded","class":"java/util/Base64$Decoder",
 "caller":"com.acme.auth.BasicAuthParser.user < demo.Gateway.main"}
{"type":"jit","class":"java.util.Base64$Decoder","method":"decode0","compileLevel":4}
```

The CPU, the intrinsic and a hot decoder are all there. The gateway code path that calls the decoder is application knowledge, not something the agent events establish. All three technical conditions are met: 21.0.13.1 is already a fixed build, so Java4Shell cannot run here. On 21.0.13, all three conditions would be true and the report would mark it EXPOSED, letting you identify the code path that needs attention. Until you can patch, `-XX:+UnlockDiagnosticVMOptions -XX:-UseBASE64Intrinsics` switches off only the accelerated Base64 path, and the agent reports that too.

{{< tip >}}
If you build something similar: `RecordingStream.startAsync()` runs on a non-daemon thread, so an agent that uses it keeps the application alive after `main` returns. Run `rs.start()` on a daemon thread of your own instead.
{{< /tip >}}

## The symbol map, and where you come in

OSV tells you which versions of a library are vulnerable. It rarely tells you which class. That last step needs a map from each CVE to the classes that must run for it to be exploitable, and Zombie4J keeps one in [`symbols/symbols.json`](https://github.com/geertjanw/zombie4j/blob/main/symbols/symbols.json):

```json
{
  "vuln": "CVE-2021-44228",
  "groupId": "org.apache.logging.log4j",
  "artifactId": "log4j-core",
  "classes": ["org/apache/logging/log4j/core/lookup/JndiLookup"]
}
```

The first version covers Log4Shell and its follow-up, Text4Shell, the SnakeYAML unsafe constructor, the Commons Collections deserialization gadget and Spring4Shell. For many CVEs the vulnerable class is easy to find: it's named in the advisory or changed in the fix commit.

Every entry anyone adds makes the triage sharper for every user. If you know the vulnerable class of a CVE in a library you depend on, a [pull request to the Zombie4J repository](https://github.com/geertjanw/zombie4j/pulls) with a link to the advisory or the fix commit is the most useful contribution you can make.

## What it doesn't prove

Be careful with the word "never". Zombie4J tells you what didn't load while it was watching. A class used only by the month-end batch job, a rare error path or a feature flag that's off today will look dead until the day it isn't. Run the agent on several instances, over a period that includes your rare paths, before you delete anything.

The analysis is at class level for now. A class can load while its vulnerable method never executes, so the class-level classification can produce false positives: REACHABLE may flag more than strictly necessary. It can also produce false negatives when symbol-map coverage is incomplete or incorrect, or when observation does not represent all code paths—an omitted vulnerable class remains classified as DORMANT even if it loads. Method-level first-hit probes, which instrument each method and record its first call, are next on the roadmap to address method-level precision.

And it doesn't replace your dependency scanner or your patching routine. It adds runtime evidence to them, so you can decide what to patch first and what to delete instead of patching.

## Conclusion

The JVM already knows which of your dependencies matter, and which risky code paths are actually alive. Zombie4J asks it, writes the answer down in a format any OpenTelemetry backend understands, and lets DuckDB do the joins. It's a few hundred lines of Java with no dependencies, Apache-licensed, and it works on whichever OpenJDK 17+ distribution you already run.

Run it for a week. You'll probably find a JAR or two you can delete today, and one CVE you'll want to patch before lunch. The code, the symbol map and the issue tracker are on [GitHub at geertjanw/zombie4j](https://github.com/geertjanw/zombie4j).
