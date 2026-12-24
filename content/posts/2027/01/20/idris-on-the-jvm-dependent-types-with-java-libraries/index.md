---
title: "Idris on the JVM: Dependent Types With Your Java Libraries"
date: "2027-01-20"
description: "Idris JVM compiles Idris 2, a dependently typed language, to Java bytecode. Version 0.8.8 generates Java bindings and builds with Maven."
authors:
  - "marimuthu-madasamy"
image: "idris-on-the-jvm.jpg"
categories:
  - "JVM"
  - "Maven"
  - "Performance"
  - "Release Notes"
related_posts:
  - "java-class-file-api-hello-world"
  - "btrace-3-classfile-api"
  - "java-aot-cache-java-24-to-28"
---

[Idris 2](https://www.idris-lang.org/) is a purely functional language with dependent types. [Idris JVM](https://github.com/mmhelloworld/idris-jvm)
is a backend for it that compiles Idris to Java bytecode. The compiler itself is written in Idris and runs on the JVM
too, so the whole toolchain needs nothing but Java.

Version 0.8.8 was released in December 2026. This article shows what it looks like from the Java side:

- a Maven build that needs no Idris installation
- calling Java libraries from Idris without writing any binding code
- how tail calls and unboxed values are compiled to bytecode, and how fast the result is
- a Spring Boot application written in Idris

All the code in this article is in the [idris-jvm-ffi-example repository](https://github.com/mmhelloworld/idris-jvm-ffi-example)
and in the [idris-spring-boot repository](https://github.com/mmhelloworld/idris-spring-boot).

## Dependent types in one example

In a dependently typed language, a type can mention a value. The standard example is a vector that has its length in
its type. With that, a function that takes the first element can demand a vector that is not empty:

```idris
module Main

import Data.Vect

-- The length is part of the type, so `first` cannot be called on an empty vector.
first : Vect (S n) a -> a
first (x :: _) = x

languages : Vect 3 String
languages = ["Java", "Kotlin", "Idris"]

main : IO ()
main = do
  putStrLn (first languages)
  -- The result has exactly as many elements as both arguments.
  printLn (zip languages [1995, 2011, 2007])
```

`S n` means "one more than some number `n`", so `Vect (S n) a` is a vector with at least one element. The program
prints:

```
Java
[("Java", 1995), ("Kotlin", 2011), ("Idris", 2007)]
```

Calling `first` with an empty vector is not an exception at run time. It does not compile:

```
Error: While processing right hand side of main. When unifying:
    Vect 0 String
and:
    Vect (S ?n) String
Mismatch between: 0 and S ?n.
```

The same idea scales up: a positive number, a non-empty string, a sorted list or a valid state transition can each be
a type, and the compiler checks them.

## A Maven project

The [idris-maven-plugin](https://github.com/mmhelloworld/idris-maven-plugin) is on Maven Central. It downloads the
Idris compiler that matches the runtime dependency of the project, so the only requirements are Java 21 or later and
Maven 3.9 or later.

This is the complete `pom.xml` of the example. Apache Commons Lang is there as an ordinary Java dependency that the
Idris code is going to call:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <groupId>io.github.mmhelloworld</groupId>
    <artifactId>idris-jvm-ffi-example</artifactId>
    <version>0.1.0-SNAPSHOT</version>
    <packaging>jar</packaging>

    <properties>
        <idris.version>0.8.8</idris.version>
        <idris-maven-plugin.version>0.1.0</idris-maven-plugin.version>
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
    </properties>

    <dependencies>
        <!-- The Idris compiler version is derived from this runtime dependency. -->
        <dependency>
            <groupId>io.github.mmhelloworld</groupId>
            <artifactId>idris-jvm-runtime</artifactId>
            <version>${idris.version}</version>
        </dependency>
        <!-- A plain Java library: its classes are imported from Idris. -->
        <dependency>
            <groupId>org.apache.commons</groupId>
            <artifactId>commons-lang3</artifactId>
            <version>3.18.0</version>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <plugin>
                <groupId>io.github.mmhelloworld</groupId>
                <artifactId>idris-maven-plugin</artifactId>
                <version>${idris-maven-plugin.version}</version>
                <executions>
                    <execution>
                        <goals>
                            <goal>compile</goal>
                        </goals>
                    </execution>
                </executions>
            </plugin>
        </plugins>
    </build>
</project>
```

An Idris project also has a package file, here `ffi-example.ipkg`. It names the source directory, the main module, and
with `jvmimports` the Java classes that the program wants to use:

```
package ffi-example

sourcedir = "src"
main = Main
executable = ffi-example

jvmimports = "org/apache/commons/lang3/StringUtils, java/util/ArrayList, java/util/HashMap"
```

## Calling Java without writing bindings

Until this release, every Java method called from Idris needed a hand-written foreign function declaration. Now the
compiler reads the classes named in `jvmimports` and generates the Idris declarations while it builds. Each Java
package becomes an Idris module and each class a namespace in it: `org.apache.commons.lang3` is imported as
`Org.Apache.Commons.Lang3`, and `java.util` as `Java.Util`.

This is `src/Main.idr`:

```idris
module Main

import Org.Apache.Commons.Lang3
import Java.Util

main : IO ()
main = do
  -- Static methods on a library class
  putStrLn !(StringUtils.capitalize "idris on the jvm")
  putStrLn !(StringUtils.abbreviate "a dependently typed language for the jvm" 24)

  -- Java overloads keep one name. The first overload is the bare `center`;
  -- the others are in namespaces named by arity: Center3 pads with a Char.
  putStrLn !(StringUtils.Center3.center "idris" 15 '*')

  -- Generics: an ArrayList String gives a String back from `get`, no casts.
  xs <- the (IO (ArrayList String)) ArrayList.new
  for_ ["pear", "apple", "fig"] $ \fruit => ArrayList.add xs fruit
  -- An Idris function where Java expects a Comparator
  ArrayList.sort xs (\a, b => if a < b then -1 else if a > b then 1 else 0)
  first <- ArrayList.get xs 0
  putStrLn ("sorted first: " ++ first)
  printLn !(ArrayList.size xs)

  -- Map.get is known to return null, so it comes back as Maybe: a miss is a value.
  stock <- the (IO (HashMap String Int)) HashMap.new
  _ <- HashMap.put stock "apple" 3
  Just n <- HashMap.get stock "apple"
    | Nothing => putStrLn "apple: missing"
  putStrLn ("apple: " ++ show n)
  Nothing <- HashMap.get stock "durian"
    | Just _ => putStrLn "durian: unexpected"
  putStrLn "durian: not stocked"
```

A few notes for readers who have not seen Idris:

- A Java call has a side effect, so it is an `IO` action. `!(...)` runs an action in the middle of an expression, and
  `x <- action` binds its result.
- `the (IO (ArrayList String)) ArrayList.new` says which type the new list has; `the` is a type annotation.
- `HashMap.get` returns `Maybe v`. The compiler makes the program handle both `Just` and `Nothing`, so a missing key
  cannot turn into a `NullPointerException` later.
- The generator does this for methods it knows can return null: those with a `@Nullable` or `@CheckForNull`
  annotation, and a list of JDK methods, which have no annotations, such as `get`, `put` and `remove` of `Map` and
  `poll` and `peek` of queues and deques. Any other Java method that returns null still gives a null to the Idris
  program, so check the documentation of the library for those.

Build and run it:

```bash
mvn compile
mvn idris:run
```

```
Idris on the jvm
a dependently typed l...
*****idris*****
sorted first: apple
3
apple: 3
durian: not stocked
```

The plugin passes the classpath of the project's dependencies to the compiler, which is how it finds `StringUtils`.
Only the methods that the program uses are generated. The
[documentation on generating bindings](https://idris-jvm.readthedocs.io/en/latest/ffi/generating-bindings.html) has
the details, including how to list what a class offers.

## What the bytecode looks like

Functional programs use recursion where Java uses loops, and the JVM does not remove tail calls. A backend for a
functional language has to do that itself, and a method cannot be larger than 64 KB of bytecode, which limits how much
can be put into one loop. Idris JVM now compiles tail calls in three ways.

**A function that calls itself** in tail position becomes a loop.

**Two functions that call each other**, where one of them is small, are fused: the small one is inlined into the
other, and what is left is a function that calls itself. Take this pair:

```idris
mutual
  isEven : Nat -> Bool
  isEven Z = True
  isEven (S k) = isOdd k

  isOdd : Nat -> Bool
  isOdd Z = False
  isOdd (S k) = isEven k
```

`isOdd` is compiled to a single `while (true)` loop that contains the body of `isEven`. There is no method call left
and nothing is allocated for the calls.

**Larger groups** of functions call each other directly as ordinary Java methods and pass a depth counter along. Only
when the depth passes a fixed limit does a call return a frame object to a trampoline loop, which continues from
there. Most call chains never get that deep, so they run at the speed of plain method calls, and deep ones cannot
overflow the stack.

The [tail call documentation](https://idris-jvm.readthedocs.io/en/latest/tail-call-optimization/index.html) shows the
decompiled Java for each case.

The other big change is boxing. The backend infers JVM types for the untyped intermediate code it receives, and it now
declares those types on constructor fields and method parameters. An `Int` field is an `int` field in the generated
class, not an `Object` holding an `Integer`.

## Performance

The Idris compiler is about 300 modules of Idris, and it can compile itself. That makes a convenient benchmark: the
JVM-hosted compiler building its own sources, against the standard Idris compiler, which runs on Chez Scheme, building
its own.

On GitHub's hosted Ubuntu runners, with both compilers running serially, the last three runs gave these elapsed times
in seconds:

| Run | Chez | JVM, Java 21 | JVM, Java 26 | Java 21 / Chez | Java 26 / Chez |
|---|---:|---:|---:|---:|---:|
| 22 Dec, pull request | 218.9 | 201.3 | 190.4 | 0.92 | 0.87 |
| 22 Dec, main | 255.2 | 249.1 | 229.5 | 0.98 | 0.90 |
| 23 Dec, main | 214.2 | 190.9 | 179.4 | 0.89 | 0.84 |

So the JVM-hosted compiler builds itself as fast as the Chez-hosted one, and usually slightly faster. The Java 26
column is the same compiler with its classes generated for Java 26, where pattern matching reads the constructor of a
value from a field instead of calling a method.

Some notes to read these numbers fairly:

- It is one workload, a build of several minutes, where the JIT has time to warm up. Checking a single small file
  still pays the JVM's start-up time.
- These are elapsed times. The JVM used more CPU time in total, about 313 seconds against 214 in the latest run,
  because garbage collection and JIT compilation run on other threads.
- Peak memory on my laptop was about 3.4 GB for the JVM compiler, which runs with a fixed 3 GB heap, and about 4.3 GB
  for Chez, where code generation is a second large process.

The JVM compiler can also typecheck independent modules in parallel:

```bash
idris2 --build myproject.ipkg --jobs 4
```

With 4 workers on my laptop the build takes about 93 seconds, against about 163 seconds for the serial Chez build on
the same machine.

The comparison runs as a [GitHub Actions workflow](https://github.com/mmhelloworld/idris-jvm/actions/workflows/performance.yml)
on every change, so the numbers can be checked and followed over time.

## Spring Boot in Idris

[idris-spring-boot](https://github.com/mmhelloworld/idris-spring-boot) is a library for writing Spring Boot
applications in Idris. It builds with the same Maven plugin together with the `spring-boot-maven-plugin`, and the
result is a normal executable Spring Boot jar.

An application is a list of routes. This is part of the example in the repository:

```idris
0 PositiveId : Bits64 -> Type
PositiveId n = So (n > 0)

findEmployee : Subset Bits64 PositiveId -> SpringIO Employee
findEmployee employeeId = do
    employees <- primIO $ readIORef store
    case find (\employee => employee.id == employeeId.fst) employees of
        Just employee => pure employee
        Nothing => throw (notFound "Employee \{show employeeId.fst} not found")

main : IO ()
main = Spring.Boot.run
    [ get ("employees" / end) listEmployees
    , get ("employees" / capture (Subset Bits64 PositiveId) "id") findEmployee
    , post ("employees" / end) createEmployee
    ]
```

`Subset Bits64 PositiveId` is a number together with a proof that it is positive. The library checks the path
variable when the request arrives. The handler only runs when the check passed, and inside it the value has the
proof attached, so no code further down has to check again.

A request that fails the check gets an RFC 9457 problem detail, and the handler is never called:

```bash
curl localhost:8080/employees/abc
```

```json
{"type":"urn:idris-spring-boot:validation","title":"Bad Request","status":400,
 "detail":"Request validation failed",
 "errors":[{"in":"path","name":"id",
            "expected":"a non-negative 64-bit integer (a positive id)","detail":"got 'abc'"}]}
```

Request bodies work the same way, and all the errors of a body are collected into one response. The library also
derives an OpenAPI document from the routes.

## Editor support

There is an [IntelliJ IDEA plugin for Idris](https://github.com/mmhelloworld/idris-intellij). It knows about the Java
side: completion after `ArrayList.` offers the methods of the Java class, and choosing one that the program has not
used yet generates its binding in the background.

{{< gallery cols="1" >}}
intellij-java-completion.webp | IntelliJ IDEA completing a method of java.util.ArrayList in an Idris file, then showing the generated Idris binding | Animated recording of code completion on ArrayList in an Idris file, followed by the generated binding
{{< /gallery >}}

Idris is designed for writing programs together with the compiler: you write a type, and the editor does part of the
work from it. Below, the case split action replaces a variable of type `Shape` with one clause for each of its
constructors, `Circle` and `Rectangle`.

{{< gallery cols="1" >}}
intellij-case-split.webp | IntelliJ IDEA splitting an Idris function clause into one clause for each constructor of the Shape type | Animated recording of the case split action turning one Shape clause into a Circle clause and a Rectangle clause
{{< /gallery >}}

The plugin can also search for an expression that fits a hole, shows compiler errors in the editor, navigates to
definitions, and debugs Idris programs. The
[IDE support page](https://idris-jvm.readthedocs.io/en/latest/general/ide-support.html) shows each feature with a
short recording.

## Where to go from here

- Clone the [example project](https://github.com/mmhelloworld/idris-jvm-ffi-example) and run `mvn compile` and
  `mvn idris:run`.
- Read the [Idris JVM documentation](https://idris-jvm.readthedocs.io/en/latest/), which covers installation without
  Maven, calling Idris from Java, and troubleshooting.
- Learn the language from the [Idris 2 documentation](https://idris2.readthedocs.io/en/latest/). Everything there
  applies to the JVM backend.
- The [release notes for 0.8.8](https://github.com/mmhelloworld/idris-jvm/releases/tag/v0.8.8) list everything that
  changed.
