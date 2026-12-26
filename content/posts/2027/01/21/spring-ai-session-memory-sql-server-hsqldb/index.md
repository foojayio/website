---
title: "Spring AI Session Memory on SQL Server and HSQLDB: The Problems and the Fixes"
date: "2027-01-21"
description: "Spring AI session memory did not run on SQL Server or HSQLDB. What stood in the way, how it was fixed, and what it means for your application."
authors:
  - "durga-dasepalli"
image: "hero.jpg"
categories:
  - "Spring"
  - "AI"
  - "Databases"
related_posts:
  - "building-token-budgets-for-spring-ai-the-problems-i-didnt-expect"
  - "spring-ai-agent-vs-langchain4j-agentic"
  - "the-transactional-outbox-solves-data-loss-not-operations"
  - "how-to-send-prompts-in-bulk-with-spring-ai-and-java-virtual-threads"
---

Spring AI 2.1 introduced a new way to give an AI application memory: the session.
A session is an append-only log of events (user messages, assistant replies, tool calls, compaction summaries) kept behind one interface, `SessionRepository`.
It replaces the older `ChatMemory` abstraction, which is deprecated for removal in Spring AI 3.0.

The JDBC store for sessions ran on PostgreSQL, MySQL, MariaDB and H2.
Applications on Microsoft SQL Server or HSQLDB could not use session memory at all.
I added both:

| Database | Available in | Typical use |
|---|---|---|
| Microsoft SQL Server | Spring AI 2.1.0 | Enterprise applications already on SQL Server |
| HSQLDB | Spring AI 2.1.1 | Tests, demos and embedded applications |

For each database, this article covers what the problem was, what was done about it, and what improved.

## Background: what a session store must guarantee

Every store implements the same contract, and Spring AI checks it with a shared suite of more than fifty tests, `AbstractSessionRepositoryContractTests`.
Two operations carry most of the difficulty:

- **`save()`** inserts a new session or updates an existing one, without changing when it was created.
- **`saveIfAbsent()`** creates a session only if its id is free, and reports whether it did.

Both must be safe under concurrency: when two requests create the same session at the same moment, there must be exactly one session and exactly one winner.

The JDBC store keeps its SQL portable and asks a small `JdbcSessionRepositoryDialect` only for the statements that differ between databases.
It chooses the dialect from the JDBC metadata of the data source.

## SQL Server

### The problem

- **The store refused to start.** `JdbcSessionRepositoryDialect.from(dataSource)` only knew PostgreSQL, H2, MySQL and MariaDB, and failed with "not supported" on SQL Server.
- **The shared SQL did not run.** Several queries in the repository ended with `LIMIT ?`. SQL Server has no `LIMIT`.
- **The usual upsert is not safe.** On SQL Server, two concurrent `MERGE` statements for the same new id can both see "not matched" and both try to insert.
- **A duplicate-key error can roll back the caller.** The default `saveIfAbsent()` is a plain `INSERT` that treats a duplicate-key error as "already exists". On a connection with `SET XACT_ABORT ON`, which many applications use, that error rolls back the caller's entire transaction, not just the one statement.
- **A cast can change an id.** SQL Server silently truncates a value cast to a shorter type. A cut id could match a different session.

### What was done

**A hook for the row limit.** Instead of special-casing SQL Server in the shared repository, the dialect interface gained one method for the row-limit clause.
The default stays `LIMIT ?`; SQL Server returns its own form:

```java
@Override
public String getLimitClause() {
    return "OFFSET 0 ROWS FETCH NEXT ? ROWS ONLY";
}
```

**A MERGE that holds its lock.** `save()` is a `MERGE` with `WITH (HOLDLOCK)`, which keeps a key-range lock until the transaction ends, so only one concurrent save takes the insert branch:

```sql
MERGE INTO AI_SESSION WITH (HOLDLOCK) AS t
USING (SELECT ? AS id, CAST(? AS DATETIME2(6)) AS created_at,
        CAST(? AS DATETIME2(6)) AS expires_at, CAST(? AS NVARCHAR(MAX)) AS metadata) AS s
ON t.id = s.id
WHEN MATCHED THEN UPDATE
    SET expires_at = s.expires_at, metadata = s.metadata
WHEN NOT MATCHED THEN INSERT (id, created_at, expires_at, metadata)
    VALUES (s.id, s.created_at, s.expires_at, s.metadata);
```

The matched branch leaves `created_at` alone, so saving a session again never changes when it was created.

**No error inside the caller's transaction.** `saveIfAbsent()` is the same statement without the matched branch: an insert-only `MERGE`.
It reads the update count to tell whether the session was created, so no duplicate-key error is ever raised.

**The id is never cast.** The timestamps and metadata are cast so that a `null` expiry keeps its column type, but the id is passed as it is.
An over-long id is then rejected by the column instead of being cut to another session's id.

**A re-runnable schema** with case-sensitive keys, as on the other databases.

### What improved

- Session memory works on SQL Server 2016 and later, with no code changes in the application.
- Concurrent creation of the same session yields one session and one winner.
- `saveIfAbsent()` can run inside any transaction, with or without `XACT_ABORT`, without rolling it back.
- An id can never be silently changed into another session's id.
- Any future database without `LIMIT` can be added without touching the shared repository.

It was tested against SQL Server 2022 with the full contract suite in Testcontainers.

## HSQLDB

### The problem

- **The store refused to start**, the same "not supported" error as SQL Server had.
- **Untyped parameters.** HSQLDB needs a type for every parameter of a `VALUES` row, so a portable `MERGE` without casts does not run.
- **The wrong cast breaks comparisons.** With `sql.longvar_is_lob=true`, HSQLDB turns `LONGVARCHAR` into a LOB, and a LOB no longer compares with the id column as a plain string.
- **The schema order matters.** HSQLDB expects `DEFAULT` before `NOT NULL`; `BIGINT NOT NULL DEFAULT 0` fails with "unexpected token: DEFAULT".

### What was done

The HSQLDB dialect turned out to be the smallest one, because two defaults already fit:

- HSQLDB supports `LIMIT`, so the default row-limit clause works.
- A failed statement does not abort the enclosing transaction on HSQLDB, so the default plain `INSERT` is safe for `saveIfAbsent()`.

That left only the upsert, a standard `MERGE ... USING (VALUES ...)` with every parameter cast, and the id cast to the type of its own column:

```sql
MERGE INTO AI_SESSION t
USING (VALUES (CAST(? AS VARCHAR(255)), CAST(? AS TIMESTAMP), CAST(? AS TIMESTAMP),
        CAST(? AS LONGVARCHAR)))
    AS s (id, created_at, expires_at, metadata)
ON t.id = s.id
WHEN MATCHED THEN UPDATE
    SET expires_at = s.expires_at, metadata = s.metadata
WHEN NOT MATCHED THEN INSERT (id, created_at, expires_at, metadata)
    VALUES (s.id, s.created_at, s.expires_at, s.metadata)
```

Unlike SQL Server, HSQLDB rejects a value that is too long for its cast, so casting the id to `VARCHAR(255)` is safe here.
The schema uses `CREATE TABLE IF NOT EXISTS` and puts `DEFAULT` before `NOT NULL` (`event_version BIGINT DEFAULT 0 NOT NULL`).

### What improved

- Session memory works on HSQLDB, so tests and embedded applications can use the real JDBC store instead of the in-memory one.
- The schema can be applied on every start (`initialize-schema: always`).
- Ids compare correctly whatever `sql.longvar_is_lob` is set to.
- One behaviour is now documented rather than surprising: by default HSQLDB ignores trailing spaces when it compares strings (`sql.pad_space`), so two ids that differ only by trailing spaces are the same id. SQL Server, MySQL and MariaDB do the same.

It was tested against HSQLDB 2.7 with the full contract suite.

## At a glance

| Issue | Fix | Result |
|---|---|---|
| `from()` rejected SQL Server and HSQLDB | A dialect for each, detected from the JDBC metadata | Session memory on both, no application code |
| SQL Server has no `LIMIT` | `getLimitClause()` in the dialect interface | One seam for any database without `LIMIT` |
| Concurrent `MERGE` on SQL Server could double-insert | `WITH (HOLDLOCK)` | One session, one winner |
| Duplicate-key error rolls back the caller with `XACT_ABORT ON` | Insert-only `MERGE`, update count instead of an error | Safe inside any transaction |
| SQL Server truncates a cast id | The id is passed uncast | Over-long ids are rejected, never changed |
| HSQLDB needs typed `VALUES` | Every parameter cast, the id to its column type | Correct comparisons, also with `sql.longvar_is_lob` |
| HSQLDB schema order | `DEFAULT` before `NOT NULL`, `IF NOT EXISTS` | A schema that applies on every start |

## Lessons for any database work

- **Don't rely on an error inside someone else's transaction.** Report "already exists" through the result of the statement, not through an exception.
- **Know what a cast does to an over-long value.** SQL Server cuts it, HSQLDB rejects it. Only a rejection is safe for an id.
- **Let the database enforce the race.** A lock hint or a primary key guarantees one winner; application code cannot.
- **Add a small seam instead of a special case.** One method for the row-limit clause kept the shared repository free of database checks.
- **Test against the real database.** Running the contract suite on SQL Server and HSQLDB found problems that reading the code did not, and connection settings such as `XACT_ABORT` deserve a test of their own.

## Try it

You need Spring AI 2.1.0 or later for SQL Server and 2.1.1 or later for HSQLDB.
Import the Spring AI BOM, so that the Spring AI modules need no version of their own:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>org.springframework.ai</groupId>
            <artifactId>spring-ai-bom</artifactId>
            <version>2.1.1</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
```

Then add the session starter and the driver of your database; Spring Boot manages the driver versions:

```xml
<dependency>
    <groupId>org.springframework.ai</groupId>
    <artifactId>spring-ai-starter-model-session-jdbc</artifactId>
</dependency>

<!-- SQL Server -->
<dependency>
    <groupId>com.microsoft.sqlserver</groupId>
    <artifactId>mssql-jdbc</artifactId>
    <scope>runtime</scope>
</dependency>

<!-- or HSQLDB -->
<dependency>
    <groupId>org.hsqldb</groupId>
    <artifactId>hsqldb</artifactId>
    <scope>runtime</scope>
</dependency>
```

Point your data source at the database; the dialect is picked for you.

```yaml
spring:
  datasource:
    url: jdbc:sqlserver://localhost:1433;databaseName=agents;encrypt=false
  ai:
    session:
      repository:
        jdbc:
          initialize-schema: always
```

```java
Session session = sessionService.findOrCreate(
        CreateSessionRequest.builder().id("support-42").build());

sessionService.appendMessage(session.id(), new UserMessage("My order has not arrived"));

List<Message> history = sessionService.getActiveMessages(session.id());
```

SQL Server support is in Spring AI 2.1.0 and HSQLDB support in 2.1.1.
The [Spring AI reference documentation](https://docs.spring.io/spring-ai/reference/) covers the session API and the JDBC store in detail.
