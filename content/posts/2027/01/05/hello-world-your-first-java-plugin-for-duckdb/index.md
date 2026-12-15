---
title: "Hello World: Your First Java Plugin for DuckDB"
date: "2027-01-05"
description: "Create, load and use a hello world DuckDB plugin written in pure Java: a scalar function, a table function, a JUnit test and automatic loading."
authors:
  - "geertjan-wielenga"
image: "duckdb-hello-plugin-hero.jpg"
categories:
  - "Java"
  - "Databases"
related_posts:
  - embedding-duckdb-in-a-maven-app-and-using-it-for-things-that-arent-databases
  - duckdb-2-0-is-here
  - running-duckdbs-jdbc-driver-in-a-graalvm-native-image
---

DuckDB's JDBC driver lets you add your own SQL functions written in plain Java. No C++, no native build, no per-platform binaries: a Java class registers a function, and from then on SQL can call it like any built-in.

In this tutorial you'll build the smallest useful example. By the end, you'll have:

- a scalar function, `hello('Duck')`, that returns `Hello, Duck!`
- a table function, `hello_world(3)`, that returns three rows of greetings
- a JUnit test for both
- a loader that registers every plugin on the classpath automatically

You need JDK 21 or later and Maven. The whole project is a handful of small files.

## Step 1: Create the Maven project

Make a new folder with this layout:

```
duckdb-hello-plugin/
├── pom.xml
└── src/
    ├── main/
    │   ├── java/com/example/duckdb/
    │   │   ├── DuckDBPlugin.java
    │   │   ├── HelloPlugin.java
    │   │   ├── App.java
    │   │   └── PluginLoader.java
    │   └── resources/META-INF/services/
    │       └── com.example.duckdb.DuckDBPlugin
    └── test/java/com/example/duckdb/
        └── HelloPluginTest.java
```

The `pom.xml` needs one runtime dependency, the DuckDB JDBC driver. Version 2.0.0.0 includes the Java function API. JUnit is there for step 6.

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <groupId>com.example</groupId>
    <artifactId>duckdb-hello-plugin</artifactId>
    <version>1.0-SNAPSHOT</version>

    <properties>
        <maven.compiler.release>21</maven.compiler.release>
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
    </properties>

    <dependencies>
        <dependency>
            <groupId>org.duckdb</groupId>
            <artifactId>duckdb_jdbc</artifactId>
            <version>2.0.0.0</version>
        </dependency>
        <dependency>
            <groupId>org.junit.jupiter</groupId>
            <artifactId>junit-jupiter</artifactId>
            <version>5.11.4</version>
            <scope>test</scope>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-surefire-plugin</artifactId>
                <version>3.5.2</version>
            </plugin>
        </plugins>
    </build>
</project>
```

The driver JAR contains DuckDB itself, with native libraries for Linux, macOS and Windows. There's nothing else to install.

## Step 2: Define what a plugin is

DuckDB has no built-in notion of a "Java plugin". It gives you builders that register functions on a connection. To keep things tidy, give your plugins a common shape: something that registers its functions on a connection.

```java
package com.example.duckdb;

import java.sql.Connection;
import java.sql.SQLException;

public interface DuckDBPlugin {
    void register(Connection conn) throws SQLException;
}
```

This interface is your own convention, not part of DuckDB. It pays off in step 7, when you load plugins automatically.

## Step 3: Write the plugin

Here's the whole plugin. It registers two functions.

```java
package com.example.duckdb;

import java.sql.Connection;
import java.sql.SQLException;
import org.duckdb.DuckDBDataChunkWriter;
import org.duckdb.DuckDBFunctions;
import org.duckdb.DuckDBTableFunction;
import org.duckdb.DuckDBTableFunctionBindInfo;
import org.duckdb.DuckDBTableFunctionCallInfo;
import org.duckdb.DuckDBTableFunctionInitInfo;

public class HelloPlugin implements DuckDBPlugin {

    @Override
    public void register(Connection conn) throws SQLException {
        registerHello(conn);
        registerHelloWorld(conn);
    }

    // hello('Duck') -> 'Hello, Duck!'
    private void registerHello(Connection conn) throws SQLException {
        DuckDBFunctions.scalarFunction()
            .withName("hello")
            .withParameter(String.class)
            .withReturnType(String.class)
            .withFunction((String name) -> name == null ? null : "Hello, " + name + "!")
            .register(conn);
    }

    // FROM hello_world(3) -> three rows of greetings
    private void registerHelloWorld(Connection conn) throws SQLException {
        DuckDBFunctions.tableFunction()
            .withName("hello_world")
            .withParameter(int.class)
            .withFunction(new DuckDBTableFunction<Integer, int[], Object>() {

                @Override
                public Integer bind(DuckDBTableFunctionBindInfo info) {
                    info.addResultColumn("id", int.class)
                        .addResultColumn("greeting", String.class);
                    return info.getParameter(0).getInt();
                }

                @Override
                public int[] init(DuckDBTableFunctionInitInfo info) {
                    info.setMaxThreads(1);
                    return new int[] {0}; // rows produced so far
                }

                @Override
                public long apply(DuckDBTableFunctionCallInfo info, DuckDBDataChunkWriter out) {
                    int total = info.getBindData();
                    int[] produced = info.getInitData();
                    long row = 0;
                    while (row < out.capacity() && produced[0] < total) {
                        int id = ++produced[0];
                        out.vector(0).setInt(row, id);
                        out.vector(1).setString(row, "Hello, world #" + id + "!");
                        row++;
                    }
                    return row; // 0 tells DuckDB there are no more rows
                }
            })
            .register(conn);
    }
}
```

What's going on:

**The scalar function.** `DuckDBFunctions.scalarFunction()` returns a builder. You give it a name, the parameter and return types as Java classes, and a lambda. DuckDB maps `String.class` to `VARCHAR`. The `null` check matters: SQL `NULL` arrives in Java as `null`.

**The table function.** A table function returns rows, so it needs more than a lambda. You implement `DuckDBTableFunction`, which has three callbacks:

1. `bind` runs once when DuckDB plans the query. It declares the output columns and reads the arguments. Whatever it returns, here the requested row count, is available later as `info.getBindData()`.
2. `init` runs once when the scan starts. It creates the state for the scan, here a counter. `setMaxThreads(1)` keeps this example single-threaded.
3. `apply` is called repeatedly. Each call fills one chunk of rows, at most `out.capacity()` of them (normally 2,048), and returns how many it wrote. Returning `0` ends the scan.

The three type parameters of `DuckDBTableFunction<Integer, int[], Object>` are the types of the bind data, the init state and the per-thread local state. This example doesn't use local state.

## Step 4: Load the plugin

A Java plugin isn't installed anywhere. "Loading" it means registering its functions on a connection, every time your application starts. Write a small application that does that, then runs two queries:

```java
package com.example.duckdb;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

public class App {

    public static void main(String[] args) throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {

            new HelloPlugin().register(conn);

            try (Statement stmt = conn.createStatement()) {
                try (ResultSet rs = stmt.executeQuery("SELECT hello('Duck')")) {
                    rs.next();
                    System.out.println(rs.getString(1));
                }
                try (ResultSet rs = stmt.executeQuery("FROM hello_world(3)")) {
                    while (rs.next()) {
                        System.out.println(rs.getInt("id") + " " + rs.getString("greeting"));
                    }
                }
            }
        }
    }
}
```

Note the order: register first, then query. The functions live in that running database instance. They aren't saved to the database file, so a new process registers them again.

## Step 5: Use it

Compile and run the application:

```bash
mvn -q compile exec:java -Dexec.mainClass=com.example.duckdb.App
```

You should see:

```
Hello, Duck!
1 Hello, world #1!
2 Hello, world #2!
3 Hello, world #3!
```

Your functions are now ordinary SQL, so they work everywhere SQL does. They compose with built-in functions:

```sql
SELECT upper(hello('Duck'));
```

They work on table columns:

```sql
CREATE TABLE ducks AS SELECT * FROM (VALUES ('Donald'), ('Daisy'), (NULL)) t(name);
SELECT name, hello(name) FROM ducks;
```

And your table function can be filtered, joined and aggregated like any table:

```sql
SELECT greeting FROM hello_world(10) WHERE id % 2 = 0 ORDER BY id DESC;
```

## Step 6: Test it

Because a plugin is plain Java, you test it the way you test everything else. Each test opens a fresh in-memory database, registers the plugin and checks the result:

```java
package com.example.duckdb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import org.junit.jupiter.api.Test;

class HelloPluginTest {

    @Test
    void helloGreetsByName() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:");
             Statement stmt = conn.createStatement()) {
            new HelloPlugin().register(conn);
            try (ResultSet rs = stmt.executeQuery("SELECT hello('Duck')")) {
                assertTrue(rs.next());
                assertEquals("Hello, Duck!", rs.getString(1));
            }
        }
    }

    @Test
    void helloWorldReturnsRequestedRows() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:");
             Statement stmt = conn.createStatement()) {
            new HelloPlugin().register(conn);
            try (ResultSet rs = stmt.executeQuery("SELECT count(*) FROM hello_world(5000)")) {
                assertTrue(rs.next());
                assertEquals(5000, rs.getInt(1));
                assertFalse(rs.next());
            }
        }
    }
}
```

The second test asks for 5,000 rows on purpose. That's more than one chunk, so it checks that `apply` picks up where it left off across calls. Run the tests with:

```bash
mvn test
```

## Step 7: Load plugins automatically

Calling `new HelloPlugin().register(conn)` by hand is fine for one plugin. Once you have several, possibly in separate JARs, let Java's `ServiceLoader` find them. First, list the plugin in a service file named after the interface, `src/main/resources/META-INF/services/com.example.duckdb.DuckDBPlugin`:

```
com.example.duckdb.HelloPlugin
```

Then add a loader that registers every plugin it finds:

```java
package com.example.duckdb;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ServiceLoader;

public final class PluginLoader {

    private PluginLoader() {}

    public static void loadAll(Connection conn) throws SQLException {
        for (DuckDBPlugin plugin : ServiceLoader.load(DuckDBPlugin.class)) {
            plugin.register(conn);
            System.out.println("Loaded " + plugin.getClass().getSimpleName());
        }
    }
}
```

In `App`, replace `new HelloPlugin().register(conn);` with:

```java
PluginLoader.loadAll(conn);
```

Run the application again. You'll see `Loaded HelloPlugin` before the same output as before. From now on, adding a plugin means dropping a JAR with its own service file onto the classpath. The application doesn't change.

## Where to go next

You now have the full lifecycle: create a plugin, load it into a connection, use it from SQL, and test it. Some directions from here:

- **Replace the greetings with real data.** The `apply` method can read from anything Java can reach: a REST API, a message queue, a document database. That makes the table function a SQL connector for that source.
- **Go vectorized.** For hot scalar functions, `withVectorizedFunction()` hands you a whole chunk at a time instead of one value.
- **Add parameters.** `withNamedParameter("lang", String.class)` gives you `hello_world(3, lang = 'nl')`.

The [Java functions page in the DuckDB documentation](https://duckdb.org/docs/current/clients/java/functions) covers every builder option.
