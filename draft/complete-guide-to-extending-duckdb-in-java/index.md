---
title: "The Complete Guide to Extending DuckDB in Java"
date: "2026-01-01"
description: "Java plugins, native extensions, data bridges and macros: every way to extend DuckDB from a Java application, and how they differ."
authors:
  - "geertjan-wielenga"
image: "extending-duckdb-java-hero.jpg"
categories:
  - "Java"
  - "Databases"
  - "Data Engineering"
related_posts:
  - embedding-duckdb-in-a-maven-app-and-using-it-for-things-that-arent-databases
  - duckdb-in-spring-batch-replace-in-memory-java-loops-with-one-sql-statement
  - running-duckdbs-jdbc-driver-in-a-graalvm-native-image
  - duckdb-2-0-is-here
  - duckdb-quack-server-hello-world
  - jooq-with-duckdb
---

DuckDB runs inside your JVM. There's no server, no network to connect to, and nothing to deploy apart from one DuckDB JAR. That makes it tempting to treat it as a sealed box: you send SQL in and get rows back.

However, that's the wrong perspective because DuckDB isn't a sealed box. True, for a long time, "extending DuckDB" meant writing C++. Now, however, since recent versions of the DuckDB JDBC driver, you can write plugins for DuckDB in Java. At the same time, that is a different approach to other ways of extending DuckDB, all of which are discussed together in this comprehensive overview.

All the snippets below use the `org.duckdb:duckdb_jdbc` driver, version 2.0.0.0.

## Four kinds of extension

Everything you can do falls into one of four groups. The question that separates them is: **whose code runs while DuckDB executes your query?**

1. **Java plugins**: scalar functions and table functions written in Java. DuckDB calls *your Java code* in the middle of a query.
2. **Native extensions**: compiled C++, C or Rust code loaded into the DuckDB process. DuckDB calls *native code*, and your Java application only issues `INSTALL` and `LOAD`.
3. **Data bridges**: Arrow streams, the Appender and `ATTACH`. Your Java code hands data to DuckDB, or points it at data elsewhere. No code of yours runs during the query.
4. **SQL macros**: reusable SQL stored in the catalog. No new code at all, just new names for SQL.

```mermaid
graph LR
    Q[SQL query] --> E[DuckDB engine]
    E -->|calls back into the JVM| J[Java plugin]
    E -->|calls compiled code| N[Native extension]
    B[Data bridge] -->|hands over data| E
    M[Macro] -->|expands into SQL| Q
```

The rest of this guide goes through each group, then puts them side by side.

## Part 1: Java plugins

A Java plugin is defined by a function you write in Java and register with DuckDB at runtime. From then on, SQL can call it like any built-in function. There are two kinds.

### Scalar functions

A scalar function takes values from one row and returns one value. You build it with `DuckDBFunctions.scalarFunction()` and register it on a connection:

```java
DuckDBFunctions.scalarFunction()
    .withName("slugify")
    .withParameter(String.class)
    .withReturnType(String.class)
    .withFunction((String s) -> s == null ? null
        : s.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", ""))
    .register(conn);
```

```sql
SELECT slugify(title) FROM articles;
```

That's it. Any library on your classpath is now callable from SQL: a validator, a hashing library, your own domain logic.

For primitives, there are typed overloads that avoid boxing:

```java
DuckDBFunctions.scalarFunction()
    .withName("vat")
    .withParameters(double.class, double.class)
    .withReturnType(double.class)
    .withDoubleFunction((amount, rate) -> amount * (1 + rate / 100))
    .register(conn);
```

When performance is important, go vectorized. Instead of being called once per row, your function gets a whole chunk of up to 2,048 rows:

```java
DuckDBFunctions.scalarFunction()
    .withName("to_fahrenheit")
    .withParameter(double.class)
    .withReturnType(double.class)
    .withVectorizedFunction((input, output) -> {
        DuckDBReadableVector celsius = input.vector(0);
        input.stream().forEach(row -> {
            if (celsius.isNull(row)) {
                output.setNull(row);
            } else {
                output.setDouble(row, celsius.getDouble(row) * 9 / 5 + 32);
            }
        });
    })
    .register(conn);
```

Two builder options are helpful:

- `withVolatile()` tells DuckDB not to cache or constant-fold the result. You need this for anything random or time-based, such as a function that returns `UUID.randomUUID()`.
- `withNullInNullOut()` lets DuckDB skip your function entirely for `NULL` input. The engine doesn't always take that shortcut, so still check for `null` in object callbacks.

The builder also supports varargs, through `withVarArgs()` and `withVarArgsFunction()`.

### Table functions

Table functions are more powerful than scalar functions because they return rows instead of single values, so they appear in SQL as a full table. Any data source accessible from Java—a database, an HTTP API, a message queue—becomes queryable through SQL, with DuckDB handling the filtering, joins, and aggregation.

A table function implements three callbacks:

- `bind` declares the result columns and reads the arguments.
- `init` creates the scan state.
- `apply` fills a chunk with rows and returns how many it wrote. Returning `0` means "done".

Here's a function that exposes the JVM's own threads as a table:

```java
static final class Cursor {
    final List<Thread> threads = new ArrayList<>(Thread.getAllStackTraces().keySet());
    int next = 0;
}

DuckDBFunctions.tableFunction()
    .withName("jvm_threads")
    .withFunction(new DuckDBTableFunction<Object, Cursor, Object>() {
        @Override
        public Object bind(DuckDBTableFunctionBindInfo info) {
            info.addResultColumn("name", String.class)
                .addResultColumn("state", String.class)
                .addResultColumn("daemon", boolean.class);
            return null;
        }

        @Override
        public Cursor init(DuckDBTableFunctionInitInfo info) {
            info.setMaxThreads(1);
            return new Cursor();
        }

        @Override
        public long apply(DuckDBTableFunctionCallInfo info, DuckDBDataChunkWriter out) {
            Cursor c = info.getInitData();
            long row = 0;
            while (row < out.capacity() && c.next < c.threads.size()) {
                Thread t = c.threads.get(c.next++);
                out.vector(0).setString(row, t.getName());
                out.vector(1).setString(row, t.getState().name());
                out.vector(2).setBoolean(row, t.isDaemon());
                row++;
            }
            return row;
        }
    })
    .register(conn);
```

```sql
SELECT state, count(*) FROM jvm_threads() GROUP BY state;
```

Swap the thread list for a MongoDB cursor, a REST client, a Kafka consumer or a legacy system's API, and you have a SQL connector written entirely in Java. The [DuckDB Table Functions in Java](https://duckdb.org/2026/08/25/table-functions-in-java.html) post on the DuckDB blog walks through a complete `mongo_query()` example.

The builder can do more:

- Positional and named parameters: `withParameter(int.class)` and `withNamedParameter("limit", int.class)`, read in `bind` with `info.getParameter(0)` and `info.getNamedParameter("limit")`.
- Projection pushdown: with `withProjectionPushdown()`, `init` learns which columns the query uses, so you can skip fetching the rest.
- Parallel scans: through `setMaxThreads()` and a `localInit` callback for per-thread state.
- Cleanup: state objects that implement `DuckDBTableFunctionState` get a `close()` call, for connections and cursors you need to release.

### How Java plugins differ from everything else

Java plugins are the only approach where your Java code becomes part of query execution. 

That has consequences relevant to know about before you choose one:

- **They exist only at runtime.** You register a function through a connection, and it lives in that running database instance. Nothing is written to the database file. Every time your application starts, it registers its functions again, typically right after opening the connection.
- **They belong to your application.** If you open the same database file from the DuckDB CLI or from Python, your Java functions aren't there. A view that calls `slugify()` works inside your app and fails everywhere else. Native extensions, by contrast, are available to any client that loads them.
- **They ship in your JAR.** No native build, no per-platform binaries, no extension signing. You test them with JUnit and release them with the rest of your code. A native extension needs a build for each OS and CPU architecture you run on.
- **They cost a JNI crossing.** DuckDB calls into the JVM once per chunk of up to 2,048 rows, not once per row, so the overhead is small. Native code still has none of it, which is important in tight loops over billions of rows.
- **They cover two function shapes.** Java plugins give you scalar functions and table functions. Native extensions can also add aggregate functions, new types, file formats, storage backends and optimizer rules.
- **They can use the whole JVM ecosystem.** This is the real reason to pick them. Your Spring beans, your JDBC pools, your MongoDB, Kafka or REST clients, your domain logic: all of it is a method call away. Doing the same in a C++ extension means re-implementing it.

Use a Java plugin when the logic or data source is already in Java. Use a native extension when you need the feature to work for all DuckDB clients, or when you need a capability that Java doesn't expose.

## Part 2: Native extensions

Native extensions are how DuckDB itself grows. Parquet, JSON, httpfs, Iceberg and spatial support are all extensions. From Java, you don't write them; you load them.

### Core and community extensions

DuckDB's native extensions work the same from Java as anywhere else. Because they're just SQL statements, you install and load them through JDBC:

```java
try (Statement stmt = conn.createStatement()) {
    stmt.execute("INSTALL spatial");
    stmt.execute("LOAD spatial");
}
```

That gives you spatial types, Iceberg and Delta Lake, Excel, full-text search, HTTP and S3 access, and everything in the community extensions repository. Many core extensions load automatically the first time you use them.

### Your own native extension

When Java isn't enough, you can write an extension in C++, C or Rust using the extension template, and load it from your Java application. Locally built extensions aren't signed, so you have to allow that explicitly:

```java
Properties props = new Properties();
props.setProperty("allow_unsigned_extensions", "true");

try (Connection conn = DriverManager.getConnection("jdbc:duckdb:", props);
     Statement stmt = conn.createStatement()) {
    stmt.execute("LOAD '/path/to/my_extension.duckdb_extension'");
}
```

This is the route for aggregate functions, new types, new file formats and optimizer rules: anything the Java API doesn't expose yet.

## Part 3: Data bridges

Bridges don't add behavior to DuckDB. They change what data DuckDB can see. Your Java code runs before the query, not during it.

### Arrow streams

Sometimes the data already exists in Java as Apache Arrow, for example from an Arrow Flight client, the Arrow Dataset API or another engine. You don't need to copy it row by row. Register the stream as a view, and DuckDB reads the Arrow buffers directly:

```java
try (BufferAllocator allocator = new RootAllocator();
     ArrowArrayStream stream = ArrowArrayStream.allocateNew(allocator)) {

    ArrowReader reader = ...; // Flight, Arrow Dataset, another engine
    Data.exportArrayStream(allocator, reader, stream);

    conn.registerArrowStream("orders", stream);

    ResultSet rs = conn.createStatement()
        .executeQuery("SELECT status, count(*) FROM orders GROUP BY status");
}
```

This needs the `arrow-c-data` dependency next to the driver. Note that a registered stream can be consumed by one query only. It works the other way round too: `DuckDBResultSet.arrowExportStream()` hands results back to Java as an `ArrowReader`.

### The Appender

If what you need is "get my Java objects into DuckDB fast", this is the answer. The Appender skips SQL parsing and prepared statements entirely:

```java
try (DuckDBAppender appender = conn.createAppender("events")) {
    for (Event e : events) {
        appender.beginRow()
                .append(e.id())
                .append(e.name())
                .endRow();
    }
    appender.flush();
}
```

`conn` here is a `DuckDBConnection`. Cast it, or use `unwrap(DuckDBConnection.class)`. For bulk loads, this is much faster than batched `INSERT` statements.

### ATTACH other databases

Extending DuckDB can also mean pointing it at data that lives somewhere else. With `ATTACH`, a whole Postgres, MySQL or SQLite database, a DuckLake catalog, or a remote DuckDB server over Quack shows up as a schema you can query and join:

```java
stmt.execute("ATTACH 'dbname=shop host=localhost user=app' AS pg (TYPE postgres, READ_ONLY)");

ResultSet rs = stmt.executeQuery("""
    SELECT c.country, sum(o.total)
    FROM pg.public.orders o
    JOIN read_parquet('s3://bucket/customers/*.parquet') c USING (customer_id)
    GROUP BY c.country
    """);
```

With `ATTACH`, you can write a single query that joins data across both systems without building a data pipeline.

## Part 4: SQL macros

Not every extension needs code. A macro is a reusable piece of SQL, and table macros can take parameters:

```java
stmt.execute("""
    CREATE MACRO recent_events(days) AS TABLE
        SELECT * FROM events
        WHERE ts > now() - to_days(days)
    """);
```

```sql
SELECT * FROM recent_events(7);
```

Macros are inlined into the query, so DuckDB optimizes them as if you had typed the SQL yourself.

## How they compare

| | Java plugins | Native extensions | Data bridges | Macros |
|---|---|---|---|---|
| Written in | Java | C++, C, Rust | Java + SQL | SQL |
| Your code runs during the query | Yes, in the JVM | Yes, natively | No | No |
| What you can add | Scalar and table functions | Functions, types, formats, storage, optimizer rules | Data | Functions over SQL |
| Lifetime | Until the database closes | Installed on disk, loaded per session | Per registration or attachment | Stored in the database |
| Visible to other clients | No | Yes, once loaded | No | Yes |
| Shipped as | Part of your JAR | Per-platform binary | Part of your JAR | SQL |

## Which one should I use?

| You want to… | Use |
|---|---|
| Call Java logic per row from SQL | Java scalar function |
| Query a Java-reachable source as a table | Java table function |
| Get formats, clouds, lakehouses | Core or community extension |
| Aggregates, new types, deep hooks | Your own native extension |
| Query data that's already Arrow | `registerArrowStream` |
| Load lots of Java objects fast | Appender |
| Query another database in place | `ATTACH` |
| Reuse a piece of SQL | Macro |

Java plugins make a practical difference for Java developers. Before they existed, adding a custom data source to DuckDB required C++, a build for each platform, and separate binaries. Now you can write a Java class, test it with JUnit, and ship it in your application JAR.

The full reference is the [Java functions page in the DuckDB documentation](https://duckdb.org/docs/current/clients/java/functions). The [driver's test suite](https://github.com/duckdb/duckdb-java/tree/main/src/test/java/org/duckdb) is the best place to find working examples of every option.
