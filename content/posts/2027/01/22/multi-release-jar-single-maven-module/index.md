---
title: "Building and Testing a Multi-Release JAR in a Single Maven Module"
date: "2027-01-22"
description: "How Vibur DBCP shares JDBC proxy logic across three Java source directories and tests both implementations in one Maven build."
authors:
  - "simeon-malchev"
image: "cover.jpg"
categories:
  - "Java Core"
  - "Maven"
  - "Testing"
related_posts:
  - "trading-maintenance-branches-build-complexity"
  - "btrace-3-classpath-isolation"
  - "java-class-file-api-hello-world"
  - "creating-self-contained-executable-jars"
---

*How Vibur DBCP splits its JDBC proxy code across three source directories (`java`, `java10`, and `java24`) to ship
`java.lang.classfile` bytecode proxies alongside reflective proxies.*

A JDBC connection pool wraps the raw objects returned by a database driver across six standard `java.sql` interfaces
(`Connection`, `Statement`, `PreparedStatement`, `CallableStatement`, `DatabaseMetaData`, and `ResultSet`) to intercept
`close()` method invocations, cache statements, and monitor query execution. For more than a decade, Vibur DBCP
implemented those six proxies with `java.lang.reflect.Proxy`. That approach worked well for connection lifecycle calls,
where calls happen once per checkout rather than once per column. On result-set iteration paths, however, the overhead
adds up: retrieving 500 rows and reading 5 columns per row routes 2,500 getter calls through
`InvocationHandler.invoke()`.

To address this overhead without dropping support for older JVMs,
[Vibur DBCP 28.0](https://github.com/vibur/vibur-dbcp/tree/28.0) was built as a
[multi-release JAR](https://docs.oracle.com/en/java/javase/24/docs/specs/jar/jar.html#multi-release-jar-files)
(JEP 238). It _preserves compatibility_ with Java 10 through 23 using reflective proxies, while on Java 24 and newer
runtimes it uses the finalised
[Class-File API](https://docs.oracle.com/en/java/javase/24/docs/api/java.base/java/lang/classfile/package-summary.html)
(JEP 484) to generate concrete JDBC bytecode proxy classes at runtime using only the standard library, allowing column
getters to invoke the underlying JDBC driver directly. (The core library targets Java 10; enabling statement caching
uses the optional Caffeine 3.3.1 dependency, which requires Java 11 or newer.)

For applications, the switch is transparent. If a Spring Boot service using Vibur DBCP 28.0 on Java 21 (with either
virtual threads or platform threads) upgrades its runtime to Java 25 without changing any JDBC code, pool configuration,
or Maven dependencies, the JVM loads Vibur's Java 24 proxy factory. Vibur then generates the proxy classes for all
six JDBC interfaces.

On the library side, the main design question was how to structure the codebase: having two ways to construct a JDBC
proxy is fine, provided the stateful proxy logic (connection lifecycle, statement caching, and query monitoring) lives
in one shared set of classes so bug fixes _do not have to be maintained in two places_.

## Why Three Source Directories?

In Vibur's [source tree](https://github.com/vibur/vibur-dbcp/tree/28.0/src/main), the `org.vibur.dbcp.proxy` package is
split across three directories (a few helper files are omitted below for brevity):

```text
src/main/
├── java/org/vibur/dbcp/proxy/
│   ├── AbstractProxyLogic.java
│   ├── ConnectionProxyLogic.java
│   ├── StatementProxyLogic.java
│   └── ResultSetProxyLogic.java
├── java10/org/vibur/dbcp/proxy/
│   ├── Proxy.java
│   ├── JdbcReflectiveDispatch.java
│   ├── ConnectionReflectiveDispatch.java
│   ├── StatementReflectiveDispatch.java
│   └── ResultSetReflectiveDispatch.java
└── java24/org/vibur/dbcp/proxy/
    ├── Proxy.java
    └── JdbcBytecodeDispatch.java
```

1. [`java`](https://github.com/vibur/vibur-dbcp/tree/28.0/src/main/java/org/vibur/dbcp/proxy) holds the shared proxy
   state and domain logic executed on **all** supported Java versions.
2. [`java10`](https://github.com/vibur/vibur-dbcp/tree/28.0/src/main/java10/org/vibur/dbcp/proxy) holds the proxy
   factory and `InvocationHandler` classes used on Java 10 through 23.
3. [`java24`](https://github.com/vibur/vibur-dbcp/tree/28.0/src/main/java24/org/vibur/dbcp/proxy) holds the Java 24+
   proxy factory and the `java.lang.classfile` bytecode generator.

In a typical multi-release layout, the baseline `java10` classes would live directly under `src/main/java`, which
requires slightly less Maven configuration. Keeping `java10` in its own directory makes the boundary between shared
logic and legacy dispatch explicit.

That separation can also be verified directly with the compiler: with the project dependencies on the classpath, `java`
and `java10` compile cleanly together under `javac --release 10`, while `java` and `java24` compile cleanly together
under `javac --release 24`.

## From `PoolOperations` Into Two Matching `Proxy` Factories

Following a connection checkout from top to bottom shows why `org.vibur.dbcp.proxy.Proxy` appears in both `java10` and
`java24`, and how the three directories fit together.

When an application calls `dataSource.getConnection()`,
[`PoolOperations.getProxyConnection()`](https://github.com/vibur/vibur-dbcp/blob/28.0/src/main/java/org/vibur/dbcp/pool/PoolOperations.java#L81-L125)
borrows a `ConnHolder` from the underlying object pool and wraps its raw JDBC connection with a single factory call:

```java
var proxy = newProxyConnection(connHolder, this, dataSource);
```

At the top of `PoolOperations.java`, that method comes from a static import:

```java
import static org.vibur.dbcp.proxy.Proxy.newProxyConnection;
```

Both
[`java10/org/vibur/dbcp/proxy/Proxy.java`](https://github.com/vibur/vibur-dbcp/blob/28.0/src/main/java10/org/vibur/dbcp/proxy/Proxy.java#L48-L111)
and
[`java24/org/vibur/dbcp/proxy/Proxy.java`](https://github.com/vibur/vibur-dbcp/blob/28.0/src/main/java24/org/vibur/dbcp/proxy/Proxy.java#L49-L77)
declare the same fully qualified class name, `org.vibur.dbcp.proxy.Proxy`, and expose identical static methods:

- Public static entry points (`newProxyConnection` and `invalidate`) called from outside the proxy package.
- Package-private static factory methods (`newProxyStatement`, `newProxyPreparedStatement`, `newProxyCallableStatement`,
  `newProxyDatabaseMetaData`, and `newProxyResultSet`) called inside `org.vibur.dbcp.proxy` as a connection creates
  statements and statements create result sets.

In the packaged multi-release JAR, the `java10` class sits at the archive root (`org/vibur/dbcp/proxy/Proxy.class`),
while the `java24` class sits under `META-INF/versions/24/org/vibur/dbcp/proxy/Proxy.class`. Depending on the JVM
version running the application, the class loader resolves `org.vibur.dbcp.proxy.Proxy` to one of those two classes.
`PoolOperations` needs no runtime version check or reflection; its call to `newProxyConnection(...)` dispatches directly
to the active implementation.

### Shared State and Lifecycle: `ConnectionProxyLogic`

Before looking at how the two `Proxy` factories differ, consider what both of them share. All stateful
connection-pooling behaviour lives in
[`ConnectionProxyLogic`](https://github.com/vibur/vibur-dbcp/blob/28.0/src/main/java/org/vibur/dbcp/proxy/ConnectionProxyLogic.java#L50-L129)
(which extends
[`AbstractProxyLogic`](https://github.com/vibur/vibur-dbcp/blob/28.0/src/main/java/org/vibur/dbcp/proxy/AbstractProxyLogic.java))
under `src/main/java`.

`ConnectionProxyLogic` holds the borrowed `ConnHolder` (including the underlying raw `Connection`), a reference back to
`PoolOperations`, the `StatementCache`, and transaction-tracking state (`autoCommit` and `transactionInProgress`). It
implements the pool's lifecycle rules as plain Java methods:

- `processClose()` atomically marks the proxy closed, rolls back any uncommitted work tracked while `rollbackAfterUse`
  is enabled, restores `autoCommit` if the connection is still valid and the flag changed, and returns the `ConnHolder`
  to the pool via `poolOperations.restore(...)`.
- `prepareCachedStatement(...)` and `wrapPreparedStatement(...)` coordinate statement caching and wrap child statements
  through `Proxy.newProxyPreparedStatement(...)`.
- `onStatementExecution()`, `afterSetAutoCommit(...)`, and `afterCommitOrRollback(...)` update transaction state when
  `rollbackAfterUse` is enabled: `onStatementExecution()` marks a transaction in progress, while `commit()`,
  parameterless `rollback()`, or `setAutoCommit(true)` clears it.

`ConnectionProxyLogic` is an abstract class and does not implement `java.sql.Connection`. That keeps all pooling rules
in one place while decoupling them from how JDBC interface calls are intercepted.

### On Java 10 Through 23: `ConnectionReflectiveDispatch`

When running on Java 10 through 23,
[`Proxy.newProxyConnection()`](https://github.com/vibur/vibur-dbcp/blob/28.0/src/main/java10/org/vibur/dbcp/proxy/Proxy.java#L91-L100)
in `java10` creates two wrapper objects on top of the driver's raw `Connection`:

1. The JDK `Proxy` instance (e.g., `$ProxyN`), which implements `java.sql.Connection` and is what `getConnection()`
   returns to the application.
2. The `ConnectionReflectiveDispatch` handler, which implements `InvocationHandler` (via `JdbcReflectiveDispatch`),
   is stored inside that `$ProxyN` instance, and receives every JDBC method call.

```java
final class ConnectionReflectiveDispatch extends ConnectionProxyLogic
        implements JdbcReflectiveDispatch<Connection> {
    // ...
}
```

`ConnectionReflectiveDispatch` extends `ConnectionProxyLogic` to inherit the shared state and call the shared lifecycle
methods directly, without allocating a third object. (The JDK `Proxy` itself cannot do this because it already extends
`java.lang.reflect.Proxy`.)

At runtime, each call made by the application on the `Connection` routes the `Method` object and an `Object[]`
argument array (with primitive arguments boxed, or `null` for zero-argument methods) into
`ConnectionReflectiveDispatch`. The handler inspects the method name: `close` calls the inherited
`processClose()`, `prepareStatement` calls `prepareCachedStatement()` or `wrapPreparedStatement()`, `commit` updates
transaction state after invoking the target, and unintercepted JDBC methods delegate to the raw driver connection
through `Method.invoke()`.

### On Java 24 and Newer: `JdbcBytecodeDispatch`

During class initialisation,
[`JdbcBytecodeDispatch`](https://github.com/vibur/vibur-dbcp/blob/28.0/src/main/java24/org/vibur/dbcp/proxy/JdbcBytecodeDispatch.java#L146-L171)
uses the JDK's `ClassFile.of().build(...)` to generate the bytecode for six proxy classes, one per JDBC interface.
This happens once per defining class loader and requires no third-party bytecode generation library.

For the connection proxy, `MethodHandles.Lookup.defineClass(...)` turns the generated bytes into the
`ConnectionBytecodeProxy` class.
[`findConstructor(...)`](https://github.com/vibur/vibur-dbcp/blob/28.0/src/main/java24/org/vibur/dbcp/proxy/JdbcBytecodeDispatch.java#L448-L454)
then returns a `MethodHandle` for its constructor. Vibur adapts the handle to return `Connection` and stores it
in the `static final` field `NEW_CONNECTION`.

On each checkout,
[`Proxy.newProxyConnection()`](https://github.com/vibur/vibur-dbcp/blob/28.0/src/main/java24/org/vibur/dbcp/proxy/Proxy.java#L61-L69)
calls `NEW_CONNECTION.invokeExact(connHolder, poolOperations, config)` to create a new instance.
In Java, the generated class declaration would look like this:

```java
public final class ConnectionBytecodeProxy extends ConnectionProxyLogic
        implements Connection {
    // ...
}
```

Compare the `extends` hierarchy across the two paths. On Java 10 through 23, the **invocation handler** extends
`ConnectionProxyLogic` behind a separate JDK `Proxy` wrapper. On Java 24 and newer, the **generated proxy class itself**
extends `ConnectionProxyLogic` and implements `Connection`, replacing two objects per wrapper with one.

Instead of matching method names on every call,
[`JdbcBytecodeDispatch`](https://github.com/vibur/vibur-dbcp/blob/28.0/src/main/java24/org/vibur/dbcp/proxy/JdbcBytecodeDispatch.java#L509-L610)
inspects each `Connection` method once when emitting bytecode. For `close()`, it emits a direct `invokevirtual` call to
`ConnectionProxyLogic.processClose()`. For `prepareStatement(...)`, it emits a branch into `prepareCachedStatement()` or
`wrapPreparedStatement()`. For pass-through JDBC methods, it checks that the connection is open and emits a direct
`invokeinterface` call to the underlying driver `Connection` with unboxed arguments on the JVM operand stack.

The same top-down pattern repeats as child objects are created: `ConnectionProxyLogic` calls
`Proxy.newProxyPreparedStatement(...)` (backed by `StatementProxyLogic`), and `StatementProxyLogic` calls
`Proxy.newProxyResultSet(...)` (backed by `ResultSetProxyLogic`), producing `*ReflectiveDispatch` handlers on Java 10
through 23 and `*BytecodeProxy` instances on Java 24+.

Consider two calls in a typical JDBC loop.

```java
while (rs.next()) {
    int id = rs.getInt(1);
    // ...
}
```

Both implementations route `rs.next()` through
[`ResultSetProxyLogic.processNext()`](https://github.com/vibur/vibur-dbcp/blob/28.0/src/main/java/org/vibur/dbcp/proxy/ResultSetProxyLogic.java#L76-L100).
When a result-set retrieval hook is registered, this method counts the rows and records timing information.

Reading a column with `rs.getInt(1)` doesn't change the row count. After checking that the result set is open,
the proxy can usually forward the call straight to the driver. How it forwards that call matters when the loop
reads thousands of column values.

## Building and Testing Both Implementations With Maven

Because `PoolOperations` and the `*ProxyLogic` classes call `org.vibur.dbcp.proxy.Proxy` while the dispatch classes
extend `*ProxyLogic`, neither `java` nor `java10` can be compiled in isolation. At the same time, passing all three
source directories to a single `javac` invocation would fail with a duplicate class error on
`org.vibur.dbcp.proxy.Proxy`.

In the [Vibur POM](https://github.com/vibur/vibur-dbcp/blob/28.0/pom.xml#L175-L349), the shared classes in
`src/main/java` are compiled once across two compiler passes:

1. `build-helper-maven-plugin` registers `src/main/java10` as an additional source root for the default compile
   execution. Maven compiles `java` and `java10` together with `--release 10`, resolving calls such as
   `newProxyConnection()` against the `java10` factory.
2. A [second execution of `maven-compiler-plugin`](https://github.com/vibur/vibur-dbcp/blob/28.0/pom.xml#L220-L235) sets
   `compileSourceRoots` to `src/main/java24` alone, with `release` set to `24` and `multiReleaseOutput` set to `true`.
   Because `target/classes` is already on the compiler classpath, `java24` compiles directly against the shared
   `*ProxyLogic` bytecode produced in step 1 and writes its output under `target/classes/META-INF/versions/24/`.

The packaged JAR carries `Multi-Release: true` in `META-INF/MANIFEST.MF`. On Java 24 and above, the class loader loads
`Proxy.class` from `META-INF/versions/24/` while still loading `PoolOperations.class` and the `*ProxyLogic` classes from
the root of the JAR, just as it does on Java 21.

This linkage model requires both the public and package-private static method signatures on the two `Proxy` classes to
stay strictly identical. Even `jar --validate` only enforces matching public and protected APIs across versioned
entries, so while renaming a public method such as `newProxyConnection` is caught during JAR validation, renaming a
package-private method referenced by shared bytecode passes both compiler runs and `jar --validate` cleanly, failing
only at runtime on Java 24+ with a `NoSuchMethodError`.

### Which Layer Does `mvn test` Run on JDK 27?

During the `test` phase, Maven Surefire runs against `target/classes`. Because the JVM only applies multi-release
version lookup to JAR archives and ignores `META-INF/versions/` inside exploded directories, `mvn test` exercises the
`java10` reflective proxies even when running on JDK 27.

To test the Java 24 bytecode proxies in the same build, Vibur configures a
[second Surefire execution](https://github.com/vibur/vibur-dbcp/blob/28.0/pom.xml#L324-L347) bound to the `package`
phase, pointing `classesDirectory` at the newly built multi-release JAR:

```xml
<execution>
    <id>test-mr-jar</id>
    <phase>package</phase>
    <goals>
        <goal>test</goal>
    </goals>
    <configuration>
        <classesDirectory>${project.build.directory}/${project.build.finalName}.jar</classesDirectory>
    </configuration>
</execution>
```

The test suite verifies which layer is active in
[`MultiReleaseProxyTest`](https://github.com/vibur/vibur-dbcp/blob/28.0/src/test/java/org/vibur/dbcp/MultiReleaseProxyTest.java#L84-L110)
by checking the resource URL of `Proxy.class` and asserting whether all six JDBC objects are JDK dynamic proxies:

```java
private static boolean isJava24MrLayerLoaded() {
    var url = org.vibur.dbcp.proxy.Proxy.class.getResource("Proxy.class");
    return url != null && url.toString().contains("META-INF/versions/24/");
}

@Test
public void testProxyImplementationMatchesActiveReleaseLayer() throws SQLException {
    var ds = createDataSourceNoStatementsCache();
    var expectReflectProxy = !isJava24MrLayerLoaded();

    try (var conn = ds.getConnection();
         var stmt = conn.createStatement();
         var pstmt = conn.prepareStatement("select * from actor where first_name = ?");
         var cstmt = conn.prepareCall("select * from actor where first_name = ?")) {

        pstmt.setString(1, "CHRISTIAN");
        var meta = conn.getMetaData();
        try (var rs = pstmt.executeQuery()) {
            assertEquals(expectReflectProxy, Proxy.isProxyClass(conn.getClass()));
            assertEquals(expectReflectProxy, Proxy.isProxyClass(stmt.getClass()));
            assertEquals(expectReflectProxy, Proxy.isProxyClass(pstmt.getClass()));
            assertEquals(expectReflectProxy, Proxy.isProxyClass(cstmt.getClass()));
            assertEquals(expectReflectProxy, Proxy.isProxyClass(meta.getClass()));
            assertEquals(expectReflectProxy, Proxy.isProxyClass(rs.getClass()));
        }
    }
}
```

Running `mvn clean package` executes all 64 tests twice on JDK 27: first against the `java10` reflective proxies in
`target/classes`, and then against the `java24` bytecode proxies loaded from `META-INF/versions/24/` inside the
packaged JAR.

There's one catch. The test checks that the proxies match the layer that actually loaded. If the JAR is missing
`Multi-Release: true` in its manifest, both runs can use the reflective proxies and still pass.

To catch this, add the following block inside `<configuration>` for the `test-mr-jar` execution only:

```xml
<systemPropertyVariables>
    <expect.mr>true</expect.mr>
</systemPropertyVariables>
```

Then add this assertion at the start of `testProxyImplementationMatchesActiveReleaseLayer()`:

```java
assertEquals(Boolean.getBoolean("expect.mr"), isJava24MrLayerLoaded());
```

`Boolean.getBoolean("expect.mr")` returns `false` in the first run because the property is unset. Only the second
run expects the Java 24 layer. Passing `-Dexpect.mr=true` on the Maven command line would affect both runs.

Running both executions on JDK 27 exercises both code paths. Verifying compatibility on an older Java 10 through 23
runtime remains a separate CI step.

## Measuring the Allocation Difference

Let's go back to the 500-row query and its 2,500 getter calls. Where does Vibur allocate memory when it forwards
a call like `rs.getInt(1)` to the driver?

In the reflective implementation, the JDK proxy boxes the `int` column index into an `Object[]` argument array, and
[`Method.invoke()`](https://github.com/vibur/vibur-dbcp/blob/28.0/src/main/java10/org/vibur/dbcp/proxy/JdbcReflectiveDispatch.java#L88-L99)
returns the result as a boxed `Integer`. How much of that allocation survives escape analysis depends on call-site
polymorphism and inlining depth at runtime.

In the Java 24 implementation, `JdbcBytecodeDispatch` inspects the JDBC interface methods via reflection once during
class initialisation and
[emits a direct `invokeinterface` instruction](https://github.com/vibur/vibur-dbcp/blob/28.0/src/main/java24/org/vibur/dbcp/proxy/JdbcBytecodeDispatch.java#L896-L908)
for `getInt(int)`. When `TRACE` logging is off and no custom method-invocation hooks are registered, the generated
bytecode pushes the primitive `int` directly onto the operand stack and returns a primitive `int`, with no `Object[]`
allocation and no boxing.

I ran both implementations on **Eclipse Temurin 27** (64-bit HotSpot with compressed OOPs). I used the same approach as
in the two Surefire runs above, putting `target/classes` on the classpath for the reflective proxies and the packaged
JAR for the generated proxies.

To isolate Vibur's proxy and pool overhead, I used a real `ViburDBCPDataSource` with a zero-allocating stub JDBC
driver and disabled idle validation, the pool reducer, and JMX. I warmed up the pool and all JDBC call sites,
then measured thread allocations with
[`ThreadMXBean.getThreadAllocatedBytes()`](https://docs.oracle.com/en/java/javase/24/docs/api/jdk.management/com/sun/management/ThreadMXBean.html).

The [Vibur 28.0 figures](https://github.com/vibur/vibur-dbcp/blob/28.0/README.md) below are bytes per query
using a cached `PreparedStatement` with 2 bound parameters and reading 5 columns per row.

| Rows retrieved | Reflective proxies | Generated proxies | Generated proxies with `includeQueryParameters=false` |
|---------------:|-------------------:|------------------:|----------------------------------------------------:|
| 1              |              688 B |             384 B |                                               256 B |
| 10             |            1,552 B |             384 B |                                               256 B |
| 100            |           10,192 B |             384 B |                                               256 B |
| 500            |           48,592 B |             384 B |                                               256 B |

Comparing the 1-row and 500-row runs highlights the per-row cost. Under the reflective proxies, reading the additional
499 rows allocates an extra 47,904 bytes, or **96 bytes per row**. Under the generated bytecode proxies, proxy
allocation stays flat at **384 bytes for the entire query** (or **256 bytes** when query-parameter capture for
diagnostics is disabled), adding **0 bytes per row**.

Equally important from a maintenance standpoint, all stateful proxy behaviour still lives in one place. Whether a future
fix touches transaction reset rules in `ConnectionProxyLogic.java` or row counting in `ResultSetProxyLogic.java`, the
change happens once under `src/main/java`, and a single `mvn package` run verifies it against both proxy
implementations.

---

I used Gemini Carbon and GPT-6.3 Astra to help prepare this article and to develop and validate
`JdbcBytecodeDispatch`. I critically reviewed all AI-generated text and decided independently whether to accept,
modify, or reject it.
