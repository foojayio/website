---
title: "EngAidro: Controlling Apache NiFi from Spring Boot Without Writing a REST Client"
date: "2026-12-16"
description: "EngAidro is an open-source Spring Boot starter that lets your app monitor and control Apache NiFi 2.x through an injectable NifiClient."
authors:
  - "lazaro-guerra"
image: "cover.jpg"
categories:
  - "Spring"
  - "Data Engineering"
  - "Library"
related_posts:
  - "spring-boot-4-2"
  - "spring-boot-4-http-interface-clients"
  - "instrumenting-spring-boot-4-opentelemetry-starter-micrometer"
  - "lightweight-spring-boot-monitoring"
---

Apache NiFi is great at moving data, but sooner or later a Java service needs to *drive* it: restart an ingestion pipeline after a deployment, enable a database connection pool once credentials rotate, or report in a health check whether the flows are actually running.

NiFi exposes all of that through its REST API, so the usual answer is to write a small HTTP client by hand. That client always grows the same way: a token endpoint for single-user login, a truststore for NiFi's self-signed certificate, revision numbers for every update, error handling for 401, 404 and 409, and a stack trace nobody understands when the certificate does not match the host name.

[EngAidro](https://github.com/LazaroDevelop/engaidro) is my attempt to write that client once, as a Spring Boot starter. You add one dependency, set a URL, and inject a `NifiClient`. This article shows what it does, how it is built, and where I would like your feedback.

## What you get

- An auto-configured, injectable `NifiClient` for the NiFi 2.x REST API.
- Authentication with **none**, NiFi **single-user**, **bearer** token or **mutual TLS**.
- TLS through standard **Spring Boot SSL bundles**, so no custom truststore code.
- A `nifi` entry in `/actuator/health` when Actuator is on the classpath.
- **Startup verification**: if NiFi is unreachable or misconfigured, the application stops with a readable explanation and a suggested fix instead of a stack trace.
- A client module with **no Spring Boot dependency**, so it can be used from plain Java too.

It requires Java 21+, Spring Boot 4.1.x and Apache NiFi 2.x, and it is tested against NiFi 2.13.0. The code is licensed under Apache 2.0.

## How it fits together

```mermaid
flowchart LR
    subgraph app["Your Spring Boot application"]
        S["Your service"] --> C["NifiClient"]
        H["/actuator/health"] --> C
        V["Startup verification"] --> C
    end
    C -->|"HTTPS + auth"| N["Apache NiFi 2.x<br/>REST API"]
```

The project is split into four modules:

| Module | Purpose |
|---|---|
| `engaidro-client` | The NiFi REST client. No Spring Boot dependency. |
| `engaidro-spring-boot-autoconfigure` | Auto-configuration, health indicator and failure analyzers. |
| `engaidro-spring-boot-starter` | The single dependency your application adds. |
| `engaidro-sample` | An example REST application with a local NiFi in Docker. |

Keeping the client free of Spring was a deliberate choice: the Spring layer only wires configuration, TLS and diagnostics around it.

## Quick start

The starter is currently published to **GitHub Packages** (Maven Central is on the roadmap), so Maven needs a GitHub token with the `read:packages` scope. Add the server to `~/.m2/settings.xml`:

```xml
<server>
    <id>github-engaidro</id>
    <username>${env.GITHUB_USER}</username>
    <password>${env.GITHUB_TOKEN}</password>
</server>
```

Then the repository and the dependency to your `pom.xml`:

```xml
<repositories>
    <repository>
        <id>github-engaidro</id>
        <url>https://maven.pkg.github.com/LazaroDevelop/engaidro</url>
    </repository>
</repositories>

<dependency>
    <groupId>io.github.lazarodevelop</groupId>
    <artifactId>engaidro-spring-boot-starter</artifactId>
    <version>0.1.1</version>
</dependency>
```

And the configuration, here for a NiFi with single-user login and a self-signed certificate:

```yaml
spring:
  ssl:
    bundle:
      pem:
        nifi:
          truststore:
            certificate: classpath:nifi.pem   # NiFi's certificate, or the CA that issued it

engaidro:
  base-url: https://localhost:8443/nifi-api
  auth:
    type: single-user
    username: admin
    password: ${NIFI_PASSWORD}                 # never hard-code it
  ssl:
    bundle: nifi
  startup:
    verify-connection: true
```

## Using the client

Inject `NifiClient` like any other bean:

```java
@Service
class PipelineService {

    private final NifiClient nifi;

    PipelineService(NifiClient nifi) {
        this.nifi = nifi;
    }

    void restartIngestion(String processGroupId) {
        nifi.processGroups().stop(processGroupId);
        nifi.processGroups().start(processGroupId);
    }
}
```

The API is grouped the same way NiFi's UI is:

- **System:** `system().about()` returns version information, and `system().status()` returns running, stopped and invalid component counts plus queued FlowFiles.
- **Process groups:** `processGroups().children("root")`, `get(id)`, `start(id)` and `stop(id)`. `"root"` is an alias for the top-level group.
- **Controller services:** `controllerServices().listByProcessGroup(id)`, `enable(id)` and `disable(id)`. Enabling is asynchronous in NiFi, so the state right after the call is usually `ENABLING`.

Errors are translated into a small exception hierarchy under `NifiClientException`, so callers can react to what happened instead of parsing HTTP codes:

| Exception | When |
|---|---|
| `NifiConnectionException` | NiFi is unreachable: refused, timeout, unknown host or untrusted certificate |
| `NifiAuthenticationException` | Bad credentials (401) or missing permissions (403) |
| `NifiNotFoundException` | The component does not exist (404) |
| `NifiConflictException` | The component was modified concurrently |
| `NifiApiException` | Any other HTTP error, with `getStatusCode()` and `getReason()` |

## Failing fast, with an explanation

The feature I am most curious to hear about is the startup verification. With `engaidro.startup.verify-connection=true`, the application checks NiFi while it starts, and Spring Boot **failure analyzers** turn the common problems into a description and an action instead of a stack trace. For an untrusted certificate, the suggested fix is the two lines you actually need:

```properties
spring.ssl.bundle.pem.nifi.truststore.certificate=classpath:nifi.pem
engaidro.ssl.bundle=nifi
```

The same mechanism covers a host name that does not match the certificate, connection refused, timeouts and unknown hosts, wrong or expired credentials, missing permissions, and NiFi rejecting the host or port (`421 Invalid Port Requested` or `400 Invalid SNI`). Invalid configuration, such as `single-user` without a password, is rejected before any request is made.

## Health and customization

With Actuator present, `/actuator/health` gets a `nifi` component. You can turn it off with `management.health.nifi.enabled=false`.

If the defaults do not fit, the starter backs off in the usual Spring Boot way:

- Declare your own `NifiClient` bean to replace the client entirely.
- Use a `NifiClientBuilderCustomizer` to add headers, interceptors or a different client ID.
- Provide a `NifiConnectionDetails` bean to load the URL, credentials and TLS from somewhere else, such as a secrets manager.

## Try it in five minutes

The repository includes a sample application and a Docker Compose file that starts NiFi 2.13.0 locally. From the repository root:

```bash
cp engaidro-sample/.env.example engaidro-sample/.env      # then set your NiFi password
docker compose -f engaidro-sample/compose.yaml up -d
./engaidro-sample/scripts/export-nifi-certificate.sh       # trusts NiFi's self-signed certificate
./mvnw install -DskipTests
./mvnw -pl engaidro-sample spring-boot:run "-Dspring-boot.run.profiles=local"
```

The log shows `Connected to Apache NiFi 2.13.0`, and the sample exposes endpoints such as `GET /api/pipelines` and `POST /api/pipelines/{id}/start` on `http://localhost:8080`. Errors are returned in the RFC 9457 problem format. On Windows, the sample's README has the PowerShell equivalents.

## What it does not do

EngAidro is about the **control plane** only. Processing FlowFiles, writing processors or NAR bundles, Site-to-Site transfer, embedding NiFi inside the application and deploying flows are out of scope for v0.1.

## What comes next, and where I need you

The roadmap is open, and these are the ideas I would most like feedback on:

- Testcontainers and Docker Compose service connections
- Publishing to Maven Central
- Parameter contexts, queue management and individual processor control
- Flow deployment from flow definitions or NiFi Registry versions
- Micrometer metrics
- An asynchronous client on virtual threads
- Cluster support and testing across NiFi 2.x releases

If you run NiFi next to Spring Boot services, I would love to hear which of these matters to you, or what is missing. Issues and pull requests are welcome at [github.com/LazaroDevelop/engaidro](https://github.com/LazaroDevelop/engaidro). The project follows Conventional Commits, and design changes go through an ADR.
