---
title: "Fixing JPMS Encapsulation Errors in Gradle JPA Builds Without Touching module-info.java"
date: "2026-12-15"
description: "Run build-time JPA bytecode enhancement, schema validation, and JPQL linting on modular Java projects without weakening module-info.java."
authors:
  - "yannick-ebongue"
image: "header.jpg"
categories:
  - "Developer Tools"
  - "Gradle"
  - "Jakarta EE"
  - "Java Core"
related_posts:
  - "jakarta-ee-11-umbrella-jar"
  - "solving-gradle-metadata-and-renovate-integration"
  - "paging-dto-projections-spring-data-jpa"
---

Migrating enterprise Java apps to the Java Platform Module System (JPMS) often breaks build-time Jakarta Persistence (JPA) tooling—such as Hibernate bytecode enhancement and schema validation—which rely on deep reflection (`Field.setAccessible(true)`) and standard classpath structures. 

Using a `module-info.java` file typically leads to two main challenges:
1. **Encapsulation Blockades (`InaccessibleObjectException`):** Hibernate fails unless you add open directives to your production `module-info.java`, which weakens your module boundaries.
2. **Global Process Fork Overhead:** Running subprojects in forked JVM processes (`processIsolation`) preserves boundaries but adds startup latency to traditional classpath modules.

This guide explores how **JPersist** resolves these issues by combining hybrid Gradle worker isolation with bytecode-level `ModuleDescriptor` inspection.

## Hybrid Execution Isolation (`JPMSWorkerSupport`)

JPersist dynamically selects worker isolation based on whether a target source set is modular (checked via the presence of `module-info.class` in the compiled classes directory):

* **Non-Modular Projects:** Uses `classLoaderIsolation` in-process to avoid JVM startup overhead.
* **Modular Projects (JPMS):** Uses hermetic `processIsolation`, mapping user classes to `--module-path` while keeping Gradle worker files on the classpath.

## Dynamic `ModuleDescriptor` Inspection & `--add-opens` Injection

Rather than forcing developers to manually declare entity package openings inside `module-info.java`, `JPMSWorkerSupport` parses the compiled `module-info.class` binary using `java.lang.module.ModuleDescriptor` prior to launching the worker JVM. It then dynamically injects scoped `--add-opens` flags exclusively into the forked build-time worker process, keeping production `module-info.java` descriptors clean while granting temporary reflective access to build tools.

## Dual-Layer SPI Resolution (`ModuleLayer` vs. `ClassLoader`)

The SPI resolution layer adapts between modular runtimes (using `ServiceLoader.load(ModuleLayer.boot(), serviceType)`) and legacy classpaths (falling back to `Thread.currentThread().contextClassLoader`).

## Fine-Tuning Provider Behavior Across the Configuration Cache

Custom provider settings such as SQL dialects and naming strategies can be passed via Gradle's `@Input @Optional MapProperty<String, Object>` configuration blocks.

## Try It in Your Gradle Build

All JPersist plugins are Configuration Cache-compliant and published on the Gradle Plugin Portal. Applying the Hibernate aggregate plugin configures `persistence.xml` generation, static metamodel generation, bytecode enhancement, entity model linting, JPQL validation, and GraalVM native-image metadata:

```groovy
plugins {
    id 'io.github.jpersist.hibernate-persistence' version '1.10.0'
}

dependencies {
    jpa platform('org.hibernate.orm:hibernate-platform:6.6.56.Final')
    implementation 'org.hibernate.orm:hibernate-core'
}

// Required for JPMS projects when static metamodel generation is enabled:
// prevents @Generated from requiring `requires static java.compiler;` in module-info.java
tasks.withType(JavaCompile).configureEach {
    options.compilerArgs += ['-AaddGeneratedAnnotation=false']
}
```

> **JPMS Note:** When using static metamodel generation (`jpamodelgen`) in a modular project, Hibernate's annotation processor emits `@Generated` by default. Passing `-AaddGeneratedAnnotation=false` disables that annotation so your `module-info.java` stays completely untouched (alternatively, you can add `requires static java.compiler;` to `module-info.java`).

*(Aggregate plugins for EclipseLink (`io.github.jpersist.eclipse-persistence`) and OpenJPA (`io.github.jpersist.openjpa-persistence`) are also available, alongside standalone Maven Central libraries under `io.github.jpersist.tools`.)*

### Summary & Resources

By pairing hybrid worker isolation with bytecode-level `ModuleDescriptor` inspection, JPersist lets teams adopt JPMS without weakening encapsulation in `module-info.java` or slowing down non-modular subprojects.

* **Documentation & User Guide:** [jpersist.org/plugins/guide/latest](https://jpersist.org/plugins/guide/latest/)
* **GitHub Repository:** [https://github.com/jpersist/persistence](https://github.com/jpersist/persistence)
* **Gradle Plugin Portal:** [plugins.gradle.org/u/jpersist](https://plugins.gradle.org/u/jpersist)
