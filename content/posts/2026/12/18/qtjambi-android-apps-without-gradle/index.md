---
title: "Building Android Apps from Plain Jars: Qt for Java Without Gradle"
date: "2026-12-18"
description: "QtJambi 6.12.1 turns the jars of a Java or Kotlin Qt app into a signed Android APK or App Bundle, with just the Android SDK. How it works and when it fits."
authors:
  - "peter-droste"
image: "qtjambi-6-12-1.jpg"
categories:
  - "Java Core"
  - "Kotlin"
  - "Developer Tools"
related_posts:
  - "cap-in-the-pocket-developing-java-applications-on-your-phone"
  - "will-openjfx-be-merged-into-openjdk-it-would-be-a-perfect-match-with-java-on-mobile"
  - "the-javafx-revival"
---

If you have ever tried to get a Java desktop application onto Android, you know the drill: create an Android Studio project, wire up the Android Gradle plugin, copy your code into the right source set, and hope your dependencies survive the trip. For a UI written with Qt, it gets worse. Qt's native libraries, plugins and QML modules all have to land in the right places of the APK.

[QtJambi](https://www.qtjambi.io/) makes the Qt framework available to Java and Kotlin: widgets, QML/Quick, multimedia, networking, SQL, 3D and more. The same code runs on Windows, macOS, Linux and Android. With version 6.12.1, the QtJambi deployer can build the Android app itself. You hand it your jars and it returns a signed APK, or an Android App Bundle (AAB) for Google Play.

You need the Android SDK. You don't need Gradle, Android Studio or the NDK.

## The application

Nothing in the code is Android-specific. A QtJambi application is a regular Java program with a `main` method:

```java
package com.example.hello;

import io.qt.widgets.*;

public class Main {
    public static void main(String[] args) {
        QApplication.initialize(args);
        QMessageBox.information(null, "QtJambi", "Hello World!");
        QApplication.shutdown();
    }
}
```

Or in Kotlin:

```kotlin
package com.example.hello

import io.qt.widgets.*

fun main(args: Array<String>) {
    QApplication.initialize(args)
    QMessageBox.information(null, "QtJambi", "Hello World!")
    QApplication.shutdown()
}
```

You compile and package it however you like, with Maven, Gradle or plain `javac`. The result is a jar, and the same jar also runs on the desktop.

One detail for Kotlin: a top-level `main` in `Main.kt` ends up in the class `com.example.hello.MainKt`, so that's the main class you give the deployer below.

## What you need

* **The Android SDK** with *build-tools* and a *platform*. If you don't use Android Studio, `sdkmanager` installs them:
  `sdkmanager "build-tools;35.0.0" "platforms;android-35"`.
  The deployer finds the SDK via `--android-sdk`, `ANDROID_HOME`, `ANDROID_SDK_ROOT` or Android Studio's default location.
* **QtJambi** from Maven Central: `io.qtjambi:qtjambi`, the modules you use and their native components for Android, such as `io.qtjambi:qtjambi-native-android-arm64`. For building, you also need the deployer `io.qtjambi:qtjambi-deployer` and, for creating the Qt bundles, `io.qtjambi:qtjambi-deployer-native-android-arm64`.
* **Qt for Android**, installed with the Qt installer, and packaged as jar bundles once:

  ```bash
  java -Djava.library.path=<Qt libraries of this computer> \
       -p qtjambi-6.12.1.jar:qtjambi-deployer-6.12.1.jar \
       -cp qtjambi-deployer-native-android-arm64-6.12.1.jar \
       -m qtjambi.deployer qt \
       --platform=android-arm64 \
       --dir=qt-bundles
  ```

  This writes `qt-lib-core-native-android-arm64-6.12.1.jar` and friends from your local Qt installation into the directory `qt-bundles`. If the deployer doesn't find your Qt for Android installation, point it there with `--qtdir`, e.g. `--qtdir=<Qt>/6.12.1/android_arm64_v8a`.

All commands in this article use the Linux and macOS syntax. On Windows, separate the entries of `-p`, `-cp` and `--class-path` with `;` instead of `:`, and continue lines with `^` (cmd) or `` ` `` (PowerShell) instead of `\`.

## Building the APK

One deployer call creates the app:

```bash
java -Djava.library.path=<Qt libraries of this computer> \
     -p qtjambi-6.12.1.jar:qtjambi-deployer-6.12.1.jar \
     -m qtjambi.deployer app \
     --platform=android-arm64 \
     --application=HelloQt \
     --main-class=com.example.hello.Main \
     --class-path=hello.jar:qtjambi-6.12.1.jar:qtjambi-native-android-arm64-6.12.1.jar \
     --qt-bundles=qt-bundles \
     --dir=out
```

The same call on Windows (cmd):

```bat
java -Djava.library.path=<Qt libraries of this computer> ^
     -p qtjambi-6.12.1.jar;qtjambi-deployer-6.12.1.jar ^
     -m qtjambi.deployer app ^
     --platform=android-arm64 ^
     --application=HelloQt ^
     --main-class=com.example.hello.Main ^
     --class-path=hello.jar;qtjambi-6.12.1.jar;qtjambi-native-android-arm64-6.12.1.jar ^
     --qt-bundles=qt-bundles ^
     --dir=out
```

For the Kotlin version, pass `--main-class=com.example.hello.MainKt` and add the Kotlin standard library (`kotlin-stdlib`) to `--class-path`.

The result is `out/HelloQt.apk`, ready for `adb install`. When the app starts, QtJambi calls your `main` method.

The build runs on Windows, macOS or Linux. Several platforms separated by commas, such as `--platform=android-arm64,android-x64`, produce one app for all of them. Each platform needs its own Qt bundles in the bundle directory (run the `qt` command once more with `--platform=android-x64` and `qtjambi-deployer-native-android-x64`) and its own QtJambi native jar on the class path, here `qtjambi-native-android-x64-6.12.1.jar`.

## What happens inside

The deployer does the work that the Android Gradle plugin usually does, using the tools of the Android SDK:

1. **Manifest:** it writes an `AndroidManifest.xml` with Qt's activity, the package name, versions, SDK levels and permissions. If you pass your own manifest with `--android-manifest`, the deployer completes it, and your entries win. You can still declare intent filters, deep links or screen orientation yourself.
2. **Resources:** it compiles and links them with `aapt2`. Your own resources (launcher icons in several densities, adaptive icons, translated strings) are overlaid with `--android-res`.
3. **Bytecode:** it converts your jars, the QtJambi jars and Qt's Android classes to DEX with `d8`.
4. **Native libraries:** this is the interesting part, covered in the next section.
5. **Signing:** it signs the app with `apksigner`. Without a keystore, it uses the debug key `~/.android/debug.keystore`, like Android Studio. For releases, you pass your keystore, and passwords can come from environment variables or files (`--android-ks-pass=env:KS_PASS`).

## Packing only what the app needs

A complete Qt for Android installation is large, and most apps use a small part of it. The deployer therefore doesn't pack whole bundles. It starts from the native libraries on your class path, the QtJambi modules you actually use, and follows their dependencies. The app gets only the Qt libraries those need, the Qt plugins belonging to them, and the Java part of the used bundles.

For QML applications, the deployer reads the `import` statements of the `.qml` files on the class path and the `qmldir` files of the modules, and packs only the QML modules involved. The Qt Quick Controls style *Material* is always included, because Qt uses it on Android.

If something is loaded dynamically and the analysis can't see it, you add it explicitly with `--qt-modules=...` or `--qml-imports=...`.

## App Bundles for Google Play

Google Play takes Android App Bundles instead of APKs. Add `--android-format=aab` and the deployer creates `HelloQt.aab`. For Play, the bundle has to be signed with your upload key, so add your keystore to the call:

```bash
     --android-format=aab \
     --android-keystore=upload.jks \
     --android-key-alias=upload \
     --android-ks-pass=env:KS_PASS \
     --android-key-pass=env:KEY_PASS \
     --android-bundletool=bundletool-all-1.18.3.jar
```

The passwords use *apksigner*'s syntax: `env:<variable>`, `file:<file>` or `pass:<password>`. Without a keystore, the bundle is signed with the debug key, which is fine for testing with bundletool but is rejected by Play. Play then builds and signs the APKs for each device.

App bundles are built by Google's *bundletool*. It isn't part of the Android SDK and is published in Google's Maven repository (`com.android.tools.build:bundletool`), not on Maven Central, and on [its GitHub releases page](https://github.com/google/bundletool/releases). You pass the jar with `--android-bundletool`, or put it on the deployer's class path; the deployer's POM lists it as an optional dependency, so you add it to your build only if you create bundles.

## Inside a Maven or Gradle build

Gradle is not required, but you don't have to give it up either. The deployer is a normal Java program, so it fits into any build:

* **Maven:** `maven-dependency-plugin` computes the app's class path, and `exec-maven-plugin` runs the deployer in the `package` phase. `mvn package` produces the APK, and `mvn package -Dandroid.format=aab` the bundle.
* **Gradle:** the deployer gets its own configuration, so it doesn't end up in the app. A `JavaExec` task runs it after the jar task, in plain Java Gradle without the Android plugin.

Both builds are documented in full, ready to copy, in [Deploying on Android](https://github.com/OmixVisualization/qtjambi/blob/v6.12.1/www/How-to-deploy-QtJambi-applications.md#deploying-on-android).

## When this makes sense, and when it doesn't

This approach fits well if:

* you have a Qt application in Java or Kotlin for the desktop and want it on Android with the same code base;
* your build is Maven-based, or you don't want an Android Gradle setup next to your desktop build;
* you build in CI and want a reproducible command line instead of an IDE project.

It is not the right tool if:

* you want a UI made of native Android views or Jetpack Compose. A QtJambi app draws its UI with Qt (Widgets or QML), inside Qt's activity;
* you depend heavily on AndroidX libraries and Android-specific Gradle features such as build variants or resource shrinking.

Some constraints to know:

* the minimum API level is 28, as for Qt for Android 6.8 and later;
* the Qt libraries have to come from your own Qt for Android installation;
* the native libraries are extracted at installation, because QtJambi loads them from the file system (`extractNativeLibs`). Keep that setting if you bring your own manifest.

## Try it

* [QtJambi 6.12.1 release notes](https://github.com/OmixVisualization/qtjambi/releases/tag/v6.12.1)
* [What's new in QtJambi 6.12.1](https://github.com/OmixVisualization/qtjambi/blob/v6.12.1/www/Whats-New.md), including faster native calls and native function pointers without JNA
* [Deploying QtJambi apps on Android](https://github.com/OmixVisualization/qtjambi/blob/v6.12.1/www/How-to-deploy-QtJambi-applications.md#deploying-on-android), with the complete Maven and Gradle builds

QtJambi is open source. Feedback, bug reports and questions are welcome on [GitHub](https://github.com/OmixVisualization/qtjambi/issues).
