---
title: "Multi-Dialect Offline SQL DDL Generation in Gradle Without a Live Database"
date: "2026-01-01"
description: "Export deterministic CREATE and DROP SQL DDL scripts across PostgreSQL, Oracle, and H2 in Gradle without a live database using JPersist."
authors:
  - "yannick-ebongue"
image: "cover.jpg"
categories:
  - "Gradle"
  - "Jakarta EE"
  - "Databases"
  - "Tools"
related_posts:
  - "fixing-jpms-jpa-gradle"
---

Generating SQL DDL scripts (`CREATE`, `DROP`, and `DROP-AND-CREATE`) from JPA entities is a daily requirement for enterprise Java teams—whether you are reviewing schema diffs in Pull Requests, seeding Flyway or Liquibase migrations, or supporting multiple database engines like PostgreSQL and Oracle in parallel.

Traditionally, generating those scripts in Gradle meant either:
1. Spinning up Testcontainers or Docker databases during CI builds just to export schema scripts, or
2. Maintaining custom `main()` bootstrap classes that manually configure Hibernate's `MetadataSources` and `SchemaExport` APIs.

Starting with **JPersist Gradle Suite Plugins `v1.10.0`** and enhanced in **`v1.11.0`** with cross-module `<jar-file>` support, you can export deterministic SQL DDL scripts across multiple database dialects directly from your compiled JPA entities—with **zero live database connections** and full **Gradle Build Cache** support.

---

## Why Offline DDL Generation Belongs in Your Build

* **Zero Infrastructure Overhead in CI:** No database containers, JDBC drivers, or network ports required just to inspect generated tables, columns, indexes, and foreign keys.
* **Multi-Vendor Verification:** Validate that your JPA mappings translate cleanly across PostgreSQL, Oracle, MySQL, SQL Server, and H2 in a single Gradle invocation.
* **Review-Ready Migration Baselines:** Generate clean, formatted SQL files in `build/generated/ddl/` that DBAs can inspect before you commit a Flyway or Liquibase migration.

## Configuring Multi-Dialect Offline DDL in Gradle

Once you apply `io.github.jpersist.jpa` (or any provider aggregate plugin such as `io.github.jpersist.hibernate-persistence` or `io.github.jpersist.eclipse-persistence`), configure the `ddl` block inside `persistence.<sourceSet>`:

### Groovy DSL

```groovy
plugins {
    id 'io.github.jpersist.hibernate-persistence' version '1.11.0'
}

persistence {
    main {
        ddl {
            dialects = ['postgres', 'oracle']
            baseDir = 'schema'

            actions {
                create {
                    fileName = 'create.sql'
                    setting 'hibernate.format_sql', 'true'
                }
                drop {
                    fileName = 'drop.sql'
                }
                both {
                    fileName = 'drop-and-create.sql'
                }
            }

            settings = [
                'hibernate.hbm2ddl.delimiter': ';'
            ]
        }
    }
}
```

### Kotlin DSL

```kotlin
plugins {
    id("io.github.jpersist.hibernate-persistence") version "1.11.0"
}

persistence {
    named("main") {
        ddl {
            dialects.set(setOf("postgres", "oracle"))
            baseDir.set("schema")

            actions {
                create {
                    fileName.set("create.sql")
                    setting("hibernate.format_sql", "true")
                }
                drop {
                    fileName.set("drop.sql")
                }
                both {
                    fileName.set("drop-and-create.sql")
                }
            }

            settings.put("hibernate.hbm2ddl.delimiter", ";")
        }
    }
}
```

### Built-In Vendor Shorthand Aliases

Instead of memorizing version-specific Hibernate dialect class names, you can use shorthand vendor aliases. JPersist automatically resolves each alias to the matching **Hibernate ORM 6** (JPA 3.x) or **Hibernate 5** (legacy JPA 2.x) dialect class—and disables live JDBC metadata probing (`hibernate.boot.allow_jdbc_metadata_access = false` / `hibernate.temp.use_jdbc_metadata_defaults = false`) automatically:

| Alias | Hibernate ORM 6 (JPA 3.x) | Hibernate 5 (JPA 2.x) |
| :--- | :--- | :--- |
| `postgres` / `postgresql` | `org.hibernate.dialect.PostgreSQLDialect` | `org.hibernate.dialect.PostgreSQL10Dialect` |
| `oracle` | `org.hibernate.dialect.OracleDialect` | `org.hibernate.dialect.Oracle12cDialect` |
| `h2` | `org.hibernate.dialect.H2Dialect` | `org.hibernate.dialect.H2Dialect` |
| `mysql` | `org.hibernate.dialect.MySQLDialect` | `org.hibernate.dialect.MySQL8Dialect` |
| `mariadb` | `org.hibernate.dialect.MariaDBDialect` | `org.hibernate.dialect.MariaDB103Dialect` |
| `sqlserver` | `org.hibernate.dialect.SQLServerDialect` | `org.hibernate.dialect.SQLServer2012Dialect` |
| `db2` | `org.hibernate.dialect.DB2Dialect` | `org.hibernate.dialect.DB2Dialect` |
| `hsqldb` | `org.hibernate.dialect.HSQLDialect` | `org.hibernate.dialect.HSQLDialect` |
| `derby` | `org.hibernate.dialect.DerbyDialect` | `org.hibernate.dialect.DerbyTenSevenDialect` |

Need a custom or third-party dialect? Pass its fully qualified class name directly in `dialects` (for example, `'org.hibernate.community.dialect.CockroachDialect'`) and JPersist forwards it verbatim.

## Dynamic Task Hierarchy & Output Directory Layout

For every configured `(dialect, action)` pair, JPersist registers a dedicated `@CacheableTask` subtask (`GeneratePersistenceDDL`) alongside a lifecycle aggregator task (`generatePersistenceDDL` for `main`, or `generate<SourceSet>PersistenceDDL` for secondary source sets):

```text
generatePersistenceDDL                          (Lifecycle aggregator)
 ├── generatePostgresCreatePersistenceDDL
 ├── generatePostgresDropPersistenceDDL
 ├── generatePostgresDropAndCreatePersistenceDDL
 ├── generateOracleCreatePersistenceDDL
 ├── generateOracleDropPersistenceDDL
 └── generateOracleDropAndCreatePersistenceDDL
```

Running `./gradlew generatePersistenceDDL` exports all configured scripts into a predictable directory tree under `build/generated/ddl/<sourceSet>/`:

```text
build/generated/ddl/main/
 ├── postgres/
 │   └── schema/
 │       ├── create.sql
 │       ├── drop.sql
 │       └── drop-and-create.sql
 └── oracle/
     └── schema/
         ├── create.sql
         ├── drop.sql
         └── drop-and-create.sql
```

Because each subtask is `@CacheableTask`-enabled and Configuration Cache-safe, unchanged entities restore directly `FROM-CACHE` in local and remote Gradle Build Caches.

---

## Cross-Module `<jar-file>` DDL Generation (`v1.11.0`)

In modular enterprise applications, persistence entities are often split across multiple Gradle subprojects—for example, a `:common-persistence` module owning shared reference tables (`Denomination`, `Country`) and a `:transaction-persistence` module owning transactional tables (`CashDepositItem`) with foreign keys pointing to `:common-persistence`.

When `:transaction-persistence` declares a `jarFile` dependency:

```groovy
dependencies {
    jarFile project(':common-persistence')
}
```

JPersist `v1.11.0` automatically:
1. Inspects resolved `<jar-file>` archives via ASM bytecode scanning at task execution time to discover external managed classes (`@Entity`, `@Embeddable`, `@MappedSuperclass`, `@Converter`).
2. Loads those external entities into Hibernate's metamodel alongside the current module's entities so foreign key column names and types resolve accurately.
3. **Filters the emitted DDL statements** via `SchemaExporterFactory` so `:transaction-persistence`'s `create.sql` contains **only** its own `CREATE TABLE` and `ALTER TABLE ... FOREIGN KEY` statements—never duplicating `CREATE TABLE` statements owned by `:common-persistence`.

## Seamless JPMS (`module-info.java`) & Classpath Execution

If your persistence module defines a `module-info.java`, `generatePersistenceDDL` detects `module-info.class` automatically and runs inside an isolated forked JVM (`processIsolation`) configured with `--module-path`, `--add-modules`, and targeted `--add-opens` flags for the active Hibernate tools module (`io.github.jpersist.tools.hibernate.orm` or `io.github.jpersist.tools.hibernate`). Non-modular projects run in-process via fast `classLoaderIsolation` with zero extra configuration.

---

## Wiring Offline DDL Into Your Build or Migration Workflow

By default, `generatePersistenceDDL` is decoupled from `build` and `check` so teams can choose exactly how generated SQL scripts fit into their delivery pipeline:

<!-- coderabbit-ai-generated:v1 -->

<!-- coderabbit-ai-generated-section:v1:2839ff7a57ea39876ede1fd74f0d84efd00e997915e17243dff44d5dca3a1926 -->

### Option A: Bundle Generated SQL as Spring Boot's `schema.sql`

Package the script in `bootJar` (provided by the Spring Boot Gradle plugin). The DDL task needs `classes`, which already depends on `processResources`, so the archive task adds the script after generation.

```groovy
tasks.named('bootJar') {
    dependsOn 'generatePostgresCreatePersistenceDDL'
    from(layout.buildDirectory.file('generated/ddl/main/postgres/schema/create.sql')) {
        into('BOOT-INF/classes')
        rename { 'schema.sql' }
    }
}
```

Spring Boot loads `schema.sql` from the classpath root. To enable script initialization for PostgreSQL, set `spring.sql.init.mode=always` in `application.properties`.

<!-- /coderabbit-ai-generated:v1 -->

### Option B: Run in CI Release Pipelines to Publish Versioned Schema Artifacts

```bash
./gradlew generatePersistenceDDL --build-cache --configuration-cache
```

---

## Summary & Next in the Series

With `generatePersistenceDDL`, JPersist turns offline SQL DDL generation into a fast, deterministic, cacheable Gradle task—complete with multi-dialect aliases, hierarchical settings merging, JPMS support, and cross-module `<jar-file>` isolation.

* **Documentation & User Guide:** [jpersist.org/plugins/guide/latest](https://jpersist.org/plugins/guide/latest/)
* **Gradle Plugin Portal:** [plugins.gradle.org/u/jpersist](https://plugins.gradle.org/u/jpersist)
* **GitHub Repository:** [github.com/jpersist/persistence](https://github.com/jpersist/persistence)

In **Part 2** of this series, we will explore **compile-time JPA entity model anti-pattern linting with `lintEntityModel`** (`JPA001`–`JPA007`) and how to enforce clean domain modeling rules automatically during `./gradlew check`.
