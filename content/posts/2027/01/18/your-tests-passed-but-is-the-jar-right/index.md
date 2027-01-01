---
title: "Your Tests Passed, but Is the JAR Right?"
date: "2027-01-18"
description: "Five mistakes that made it into real library releases on Maven Central, and how to catch them in your own JAR before publishing."
authors:
  - "sepuri-sai-krishna"
image: "header.jpg"
categories:
  - "Maven"
  - "Developer Tools"
related_posts:
  - "multi-release-jar-single-maven-module"
  - "how-to-publish-a-java-maven-project-to-the-maven-central-repository"
  - "how-to-release-a-java-module-with-jreleaser-to-maven-central-with-github-actions"
  - "trading-maintenance-branches-build-complexity"
---

In a normal Maven build, unit tests run against the classes in `target/classes`. But your users don't get that folder. They get the JAR, which is packaged after the tests have passed.

That leaves room for mistakes. The code can be perfectly fine while the JAR itself is missing something or contains something it shouldn't.

And once a release is published to Maven Central, you can't replace it. You have to publish a new version.

Here are five examples from real library releases. I'll show what went wrong and how you can check for the same problems in your own JAR. The commands use tools that come with the JDK, Linux or macOS. On Windows, you can use Git Bash for `unzip`, `file` and `grep`.

## 1. A small update that suddenly needs a newer Java

[junrar 7.5.6](https://github.com/junrar/junrar/issues/218) looked like a small update, but its classes required Java 17. The previous version worked with Java 8. The issue was fixed in 7.5.7.

Something similar happened with [jersey-common 4.0.1](https://github.com/eclipse-ee4j/jersey/issues/6064). According to the report, at least some classes required Java 21 instead of Java 17. Version 4.0.2 fixed it.

Neither change was intentional. In the Jersey report, a contributor explained that the result depended on which JDK was used to build the release.

You can check the Java version required by a class inside your JAR:

```bash
javap -v -cp my-library.jar com.example.MyClass
```

Look for `major version` in the output:

- 52 means Java 8
- 55 means Java 11
- 61 means Java 17
- 65 means Java 21

In Maven, set `maven.compiler.release` to a fixed version, such as 8. Your classes then get that version, whichever JDK runs the build. Unlike `source` and `target`, it also stops you from using Java classes that the older version doesn't have.

Also, don't check just one class. Classes in the same JAR can have different versions.

## 2. The module file is missing

[HikariCP 6.3.1](https://github.com/brettwooldridge/HikariCP/issues/2342) was published without its `module-info.class`. As a result, projects using Java modules could no longer compile and reported:

`module not found: com.zaxxer.hikari`

The problem was fixed in 6.3.2.

Here's how to check your JAR:

```bash
jar --describe-module --file my-library.jar
```

Run the command against both your previous release and the new one.

If the new JAR reports `No module descriptor found. Derived automatic module.`, it no longer contains a module descriptor. Java will derive an automatic module name from the JAR filename instead, unless the manifest sets `Automatic-Module-Name`. That name might not match what users have in their module declarations.

If you see `No root module descriptor, specify --release` instead, the module file is there, but only for newer Java versions. Add `--release` and the number shown in the output to see it.

## 3. A multi-release JAR with no versioned classes

[Guava 33.7.0](https://github.com/google/guava/issues/8614) had `Multi-Release: true` in its manifest, but there were no files under `META-INF/versions`.

The module file had moved to another location, but the manifest entry was left behind. This was enough to cause compiler failures with JDK 9 and 10.0.1. The Guava team released 33.7.1 to fix it.

You can check for this with:

```bash
unzip -p my-library.jar META-INF/MANIFEST.MF
jar tf my-library.jar
```

The manifest entry and the versioned files should agree. If the manifest says `Multi-Release: true`, there should be files under `META-INF/versions`.

The reverse is also a problem. If those files exist but the manifest entry is missing, Java will simply ignore them.

## 4. A Windows library with a Linux filename

jansi 2.4.1 included a Windows ARM library named `libjansi.so`. Its neighbouring files used the expected `.dll` extension.

Someone spotted the incorrectly named file [in Maven 3.9.8](https://issues.apache.org/jira/browse/MNG-8170). A missing section in the build configuration was identified as the likely cause. One of the maintainers noted that it didn't really seem to affect how Maven ran. But if your code looks for a `.dll`, it won't find a file with the wrong ending. The name was fixed in jansi 2.4.2.

You can unpack your JAR and check what each native library actually contains:

```bash
file native/Windows/arm64/libdemo.so
```

The filename doesn't tell you what the file is. The output does:

- `PE32` indicates a Windows binary.
- `ELF` indicates a Linux binary.
- `Mach-O` indicates a macOS binary.

This is worth checking for every native library you package.

## 5. A Linux library that needs a newer glibc

After [jffi 1.3.10](https://github.com/jnr/jffi/issues/138) was released, CentOS 7 users started seeing this error:

`version 'GLIBC_2.27' not found`

A maintainer explained that the Linux binaries were now being built on GitHub Actions using a newer Linux environment.

The problem is that a binary built against a newer glibc can require symbols that older Linux systems don't have. The library may work perfectly on the build machine and still fail for users.

You can find the newest glibc version referenced by a native library:

```bash
grep -ao 'GLIBC_[0-9.]*' libdemo.so | sort -Vu | tail -1
```

Compare the result with your previous release.

Some requirements have a name instead of a number, so this command doesn't show them. You can list them with:

```bash
grep -ao 'GLIBC_ABI_[A-Z0-9_]*' libdemo.so | sort -u
```

For example, `GLIBC_ABI_DT_RELR` means the library needs glibc 2.36 or newer, even if the first command shows an older version. If you see a name that your previous release didn't have, the new library may no longer load on some older systems.

## What these problems have in common

In all five cases, the problem wasn't the Java code itself. It was something about the packaged release that the unit tests didn't catch.

Three of these problems are especially easy to miss if you only inspect the new JAR. You need to compare it with the previous release.

There's nothing wrong with requiring Java 17. The problem is accidentally raising the requirement in what was supposed to be a small update.

Before publishing, make two checks:

1. Inspect the finished JAR, not just `target/classes`.
2. Compare it with the previous release.

## Let the build check it for you

It's easy to forget these checks when preparing a release. That's why I built a small open source tool called [jarsound](https://github.com/Diafyx/jarsound).

It checks for all five problems during `mvn verify` and automatically finds your previous release on Maven Central. If it can't find or download that release, it says so in the build log and skips the comparison.

```xml
<plugin>
  <groupId>io.github.diafyx</groupId>
  <artifactId>jarsound-maven-plugin</artifactId>
  <version>0.1.0</version>
  <executions>
    <execution>
      <goals>
        <goal>check</goal>
      </goals>
    </execution>
  </executions>
</plugin>
```

For example, if a small update suddenly requires Java 17, the output looks like this:

```
QUESTION java-version  demo/Demo.class
  This class needs Java 17. The last release needed Java 8. That is a change in a small update (1.0.0 to 1.0.1).
  Why: Users on Java 8 get an UnsupportedClassVersionError when this class is used.
  Fix: If you did not plan this, build with --release 8.
```

The plugin needs Java 17 and Maven 3.9 to run, but the JAR it checks can be for any Java version.

Clear mistakes fail the build. Cases that might be intentional are reported as warnings instead, so they don't block the release.

The tool is currently at version 0.1.0, so there are probably still some rough edges.

It doesn't check API compatibility. That's what tools like [japicmp](https://github.com/siom79/japicmp) are for. It also doesn't check how all the JARs in an application work together. [JarHC](https://github.com/smarkwal/jarhc) covers that area.

I built jarsound with help from an AI coding assistant. The repository includes the tests and the code that makes the test JARs.

If you find something jarsound reports incorrectly, please [open an issue](https://github.com/Diafyx/jarsound/issues/new/choose). False alarms are bugs too.

And if you've come across a sixth example of this kind of packaging mistake, I'd like to hear about it.
