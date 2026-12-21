---
title: "Zero-Config GraalVM Reflection Metadata and Compile-Time JPQL Linting for JPA in Gradle"
description: "Automatically generate GraalVM reflect-config.json for JPA entities and catch broken @NamedQuery definitions at build time in Gradle."
date: "2026-12-21"
authors:
  - "yannick-ebongue"
categories:
  - "Developer Tools"
  - "Gradle"
  - "Jakarta EE"
  - "Java Core"
image: "header.jpg"
related_posts:
  - "fixing-jpms-jpa-gradle"
  - "mongodb-extension-for-hibernate-orm-is-now-ga"
  - "quarkus-4-whats-new-and-migration-guide"
  - "java-server-work-before-startup"
---

Compiling Jakarta Persistence (JPA) applications into **GraalVM Native Images** or maintaining large domain models with dozens of `@NamedQuery` definitions usually leads to two frustrating runtime failure modes:

1. **Missing GraalVM Reachability Metadata:** While GraalVM's ahead-of-time (AOT) compiler can resolve constant reflective calls on its own, persistence providers inspect entity classes, constructors, fields, and lifecycle callbacks by runtime-determined names—requiring explicit entries in `META-INF/native-image/.../reflect-config.json`.
2. **Runtime JPQL & Schema Drift:** A typo in a `@NamedQuery` string or a subtle mismatch between entity mappings and a database schema often passes `compileJava` silently—only to crash when the application boots or executes a query in production.

In this guide, we look at how **JPersist** automates GraalVM metadata generation, static JPQL AST verification, and multi-tenant schema validation directly inside Gradle's build lifecycle.

## Automated GraalVM Native Image Reachability Metadata (`generateJPAGraalVMMetadata`)

When compiling a JPA application to a native executable with GraalVM (`native-image`), any entity class instantiated or inspected reflectively—or any XML mapping file loaded from the classpath—must be explicitly declared ahead of time.

In JPersist `1.10.0`, the `generateJPAGraalVMMetadata` task automatically scans your discovered JPA entity classes (`@Entity`, `@Embeddable`, `@MappedSuperclass`, `@Converter`) and active persistence unit mapping descriptors, generating both metadata files under the standard GraalVM resource convention:

* **`build/generated/graalvm-resources/main/META-INF/native-image/<group>/<name>/reflect-config.json`**: Registers every discovered entity class with `allDeclaredConstructors`, `allDeclaredFields`, and `allDeclaredMethods` enabled.
* **`build/generated/graalvm-resources/main/META-INF/native-image/<group>/<name>/resource-config.json`**: Registers `META-INF/persistence.xml` and any configured XML mapping files (such as `META-INF/orm.xml`) as resource include patterns.

Because the generated output directory is automatically wired into the source set's resources, both JSON files are indexed by your IDE and packaged into the final JAR with zero manual configuration.

### Real-World Use Case: EclipseLink 4 on Quarkus Native Image

In frameworks like Quarkus, `quarkus-hibernate-orm` provides built-in native image support—but if your enterprise codebase relies on **EclipseLink 4.0**, no official Quarkus extension exists. By pairing `io.github.jpersist.eclipse-persistence` with a lightweight CDI `EntityManagerFactory` producer, JPersist handles:

1. **In-place static bytecode weaving (`EclipseWeaveAction`)** during `compileJava.doLast` (eliminating any runtime `-javaagent`, which GraalVM Native Image does not support).
2. **Automated `persistence.xml` generation** and **GraalVM `reflect-config.json` / `resource-config.json` generation**, allowing EclipseLink 4 applications to compile cleanly into a native container image.

## Compile-Time Entity Model & JPQL Linting (`lintEntityModel` & `lintNamedQueries`)

Beyond GraalVM metadata, JPersist `1.10.0` shifts two common classes of runtime JPA failures left into Gradle's `check` lifecycle pass—without requiring a live database connection:

### 1. Entity Model Anti-Pattern Auditing (`lintEntityModel`)

Introduced in `1.10.0`, `lintEntityModel` inspects compiled and bytecode-enhanced entity classes for structural, mapping, and performance defects using built-in rules `JPA001`–`JPA007` (such as missing no-arg constructors, eager to-many associations, and `CascadeType.ALL` / `REMOVE` on `@ManyToMany` relationships).

### 2. Static `@NamedQuery` & Stored Procedure Validation (`lintNamedQueries`)

`lintNamedQueries` uses ASM bytecode scanning to discover `@NamedQuery` and `@NamedStoredProcedureQuery` annotations, then parses every JPQL/HQL statement into a Semantic Query Model (SQM) tree (on Hibernate 6 / JPA 3.x) or AST (on Hibernate 5 / JPA 2.x). Syntax errors and invalid entity attribute paths fail the build immediately, while parameter naming-convention violations are reported as warnings.

### Configuring Linter Rules & Dialect Settings

Both linters are configured through the `persistence.<sourceSet>.linter` DSL block, with rule allow/deny lists (`includedRules` / `excludedRules`) for the entity-model linter (`JPA001`–`JPA007`) and vendor-specific dialect overrides:

```groovy
persistence {
    main {
        linter {
            enabled = true
            failOnError = true
            ignoreWarnings = false
            includedRules = ['JPA001', 'JPA002']
            excludedRules = ['JPA005']
            settings = [
                'hibernate.dialect': 'org.hibernate.dialect.PostgreSQLDialect',
                'hibernate.jpa.compliance.query': 'false'
            ]
        }
    }
}
```

Diagnostic metrics and rule violation details are written to consolidated JSON reports under `build/reports/persistence/lintEntityModel-report.json` and `build/reports/persistence/lintNamedQueries-report.json`.

## Offline Multi-Dialect DDL Export & Multi-Tenant Schema Validation

To complete the build-time governance loop, JPersist `1.10.0` also provides two schema verification tasks directly inside `io.github.jpersist.jpa`:

* **Offline Multi-Dialect DDL Generation (`generatePersistenceDDL`):** Generates `CREATE`, `DROP`, or `BOTH` SQL scripts across multiple database dialects (`postgres`, `oracle`, `h2`, `mysql`, `mariadb`, `sqlserver`, `db2`, etc.) from compiled entity bytecode without a running database server.
* **Multi-Tenant Schema Validation (`validatePersistenceSchema`):** Validates active persistence units against one or more named database tenant profiles (`primary`, `secondary`, etc.), logging schema mismatches directly to the build output and writing summary metadata (task name, processed entities, and status) to `build/reports/persistence/validatePersistenceSchema-report.json`.

```groovy
persistence {
    main {
        ddl {
            dialects = ['postgres', 'oracle', 'h2']
            baseDir = 'schema'
        }

        validation {
            tenants {
                primary {
                    url = 'jdbc:h2:mem:primary_db;DB_CLOSE_DELAY=-1'
                }
                secondary {
                    url = 'jdbc:h2:mem:secondary_db;DB_CLOSE_DELAY=-1'
                }
            }
        }
    }
}
```

## Try the Runnable Examples

All JPersist plugins are Configuration Cache-compliant and published on the Gradle Plugin Portal (`io.github.jpersist.hibernate-persistence`, `io.github.jpersist.eclipse-persistence`, `io.github.jpersist.openjpa-persistence`, and the provider-agnostic `io.github.jpersist.jpa`).

You can test end-to-end sample applications—including **Spring Boot 3 + Hibernate**, **Quarkus 3 + Hibernate Native**, and **Quarkus 3 + EclipseLink Native**—directly from the `examples/` directory in the repository:

```bash
git clone https://github.com/jpersist/persistence.git
cd persistence/examples/quarkus-eclipselink-native
../gradlew check --configuration-cache
```

* **Documentation & User Guide:** [jpersist.org/plugins/guide/latest](https://jpersist.org/plugins/guide/latest/)
* **Runnable Examples:** [persistence/examples](https://github.com/jpersist/persistence/tree/main/examples)
* **Gradle Plugin Portal:** [plugins.gradle.org/u/jpersist](https://plugins.gradle.org/u/jpersist)
