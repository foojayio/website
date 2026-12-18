---
title: "JavaFX Links of December 2026"
date: "2026-12-31"
description: "Here are the JavaFX LinksOfTheMonth of December 2026. You can find the weekly lists on jfx-central.com."
canonical: "https://webtechie.be/post/javafx-links-of-december-2026/"
authors:
  - "frankdelporte"
image: "jfxcentral.jpg"
categories:
  - "JavaFX"
related_posts:
  - "javafx-links-of-november-2026"
  - "javafx-links-of-october-2026"
  - "javafx-links-of-september-2026"
  - "javafx-links-of-august-2026"
---

Here are the JavaFX LinksOfTheMonth of December 2026. You can find the weekly lists on [jfx-central.com](https://www.jfx-central.com/links). Did we miss anything? Is there anything you want to have included in one of the next overviews? Let us know via [links@jfx-central.com](mailto:links@jfx-central.com).

This is the last JavaFX LinksOfTheMonth overview of 2026. Thank you to everyone who built, shared and wrote about JavaFX this year, and to all of you who sent in links. We're looking forward to many more amazing JavaFX projects in 2027!

## Core

* From the mailing list:
  * [OpenJFX 25u: GStreamer updated to 1.28.8 (8395994) integrated](https://www.mail-archive.com/openjfx-dev@openjdk.org/msg31200.html): The media stack in the JavaFX 25 update release now ships GStreamer 1.28.8.
  * [OpenJFX 21u: fix for JVM crash when copying with a focused WebView that has no selection (8391779) integrated](https://www.mail-archive.com/openjfx-dev@openjdk.org/msg31220.html): The backport to the JavaFX 21 update release fixes a crash triggered by the copy key event on a focused WebView without a selection.
  * [[jfx25u] Integrated: 8378510: Provide media support for libavcodec version 62](https://www.mail-archive.com/openjfx-dev@openjdk.org/msg31289.html): The backport adding JavaFX Media support for FFmpeg's libavcodec 62 has been integrated into the OpenJFX 25 update line.
  * [[jfx21u] Integrated: 8378510: Provide media support for libavcodec version 62](https://www.mail-archive.com/openjfx-dev@openjdk.org/msg31294.html): The same libavcodec 62 media support has been integrated into the OpenJFX 21 update line.
  * [[jfx21u] Integrated: 8338701: Provide media support for libavcodec version 61](https://www.mail-archive.com/openjfx-dev@openjdk.org/msg31291.html): Media support for libavcodec 61 has been integrated into the OpenJFX 21 update line.
  * [WebView crash fix backported to JavaFX 25u: "8364680: HelloWebView demo crashes when msn webpage is scrolled"](https://www.mail-archive.com/openjfx-dev@openjdk.org/msg31307.html): The fix was integrated into the jfx25u update release branch. It was also integrated into jfx21u ([message](https://www.mail-archive.com/openjfx-dev@openjdk.org/msg31308.html)).
  * [Integrated: 8396922: RichTextArea caret blink Timeline is never stopped](https://www.mail-archive.com/openjfx-dev@openjdk.org/msg31362.html): Fix merged into OpenJFX for a `RichTextArea` caret blink `Timeline` that was never stopped, which caused continuous pulses and a memory leak.
  * [Integrated: 8387727: Hover state is not cleared when cursor moves onto window buttons of extended stage](https://www.mail-archive.com/openjfx-dev@openjdk.org/msg31375.html): Fix merged into OpenJFX so the hover state is now cleared when the cursor moves onto the window buttons of an extended stage.
  * [Integrated: 8397225: Pulse logger throws NPE and breaks applications](https://www.mail-archive.com/openjfx-dev@openjdk.org/msg31387.html): The fix for the Pulse logger throwing a NullPointerException that could break applications has been integrated into OpenJFX.

## Applications

* [**incredible-ishu** showed on Reddit](https://www.reddit.com/r/JavaFX/comments/1y7l5ur/javafx_desktop_ui_for_a_fromscratch_bittorrent/) the JavaFX desktop UI of PeerNexus, a BitTorrent client written from scratch in Java 21. The GUI has a live speed graph, a piece map, a peer list, a file browser, a log viewer and a system tray icon, and the same process can also run headless with a REST API and WebSocket stats stream, or from a CLI or terminal UI. The author asks how others drive frequently updating charts and grids from a background session without refreshing too often. [Source on GitHub](https://github.com/Utkarsh-patel26/PeerNexus).
* **Adrian De Leon** published [I built a keyboard-driven code editor in JavaFX, and AI has been key to building it](https://www.adeleon.dev/blog/editora/), about Editora, an open-source programmer's editor on JDK 25, JavaFX 27 and RichTextFX. Every action is a command reachable from a palette or one of five keymaps, with language servers, step debugging over DAP, Git tooling and a Project Map that shows code as columns and cards. The second half covers how it is built with Claude Code and the checks that keep the code in shape. [Source on GitHub](https://github.com/adriandeleon/Editora).
* **Max Xiong** is building [DataCollie](https://bsky.app/profile/maxiong.bsky.social/post/3n3p4gbsv5s2c), an AI-native data workbench: "_Everyone is talking about Rust. I'm building an AI-native data workbench with Java and JavaFX._" His other recent messages show more screenshots of his progress: [AI provider settings](https://bsky.app/profile/maxiong.bsky.social/post/3n2yhfkzbvc2a), [data access permission levels for the built-in AI agent](https://bsky.app/profile/maxiong.bsky.social/post/3n3hloone2c2g), and a [redesigned Settings UI](https://bsky.app/profile/maxiong.bsky.social/post/3n3mp64m45k2v).
* **Pedro Duque Vieira** shared [a video demo](https://www.linkedin.com/feed/update/urn:li:activity:7533574047134060544/) on LinkedIn of the latest developments in Komet (IKE – Integrated Knowledge Exchange), a Java and JavaFX application developed as part of the U.S. FDA's SHIELD initiative. Generative AI is integrated into its workflows: users can generate structured content using natural language, review AI-generated content and proposed changes before publishing, and keep refining the data with the AI assistant. "_One of the most interesting challenges from a software engineering and UX perspective is integrating AI into complex workflows while keeping the user in control._"
* **Helal Anwar** shared [an update on Graded Attendance](https://www.linkedin.com/posts/helal-anwar-94571016b_java-javafx-springboot-ugcPost-7535971867233525760-6V6c/) on LinkedIn: after two years of development ([GitHub](https://github.com/24F3004969/GradedAttendance)), this JavaFX education management application is used at the author's coaching centre to manage about 100 students. A Spring Boot backend is now being built to make it more scalable, connected, and accessible across multiple devices.
* **Clemens Lanthaler** released version 2.2.0 of [PhotoSlide](https://github.com/lanthale/PhotoSlide), with a reworked search index, face recognition with OpenCV and ONNX Runtime, in-place reading of Apple Photos, Windows Photos, and Linux photo store libraries, Quick Develop, German as an additional UI language, and lower memory usage. The editor functionality has been transferred from LightZone with the help of AI and is now feature complete as an editing tool. Note that the app is not signed for Apple or Microsoft. Clemens also updated the LibRawFX and LibHeifFX libraries, see "Components, Libraries, Tools" below.
* **Clemens Lanthaler** also shared [JeditFX](https://github.com/lanthale/JeditFX), a vibe-coded proof of concept to find out how well Java and JavaFX are suited for a text editor that can open files far larger than the available memory, even above 100 GB. Editing works up to about 2.1 billion lines (the `int` limit). Native installers (not signed) are created with GraalVM native image, [StaticFX](https://github.com/HebiRobotics/StaticFX), and `jpackage`.
* **Adam Carroll** released new versions of his two open source JavaFX applications after a multi-year hiatus. Both now run on Java 25 and JavaFX 27, and come as installable bundles built with `jpackage`. The Mac builds are for Apple Silicon and notarised with Apple.
  * [Santulator 1.4.0](https://github.com/Santulator/santulator/releases): An open source application for running Secret Santa draws for your friends or work colleagues.
  * [VocabHunter 2.4.0](https://github.com/VocabHunter/VocabHunter/releases): An open source tool designed to help you to learn a foreign language.
* **Frank Delporte** published [Learning to play music with MelodyMatrix: never lose your place in the score](https://webtechie.be/post/learning-to-play-music-with-melodymatrix-never-lose-your-place-in-the-score/): an overview of the different views in MelodyMatrix, built on his open source SheetMusic4J library, that show where you are in the score: a staff highlighting the played notes, a Learn Strip scrolling under a fixed cursor, a full-page Sheet Music view, and a 3D Fly-Over view. Songs can also be slowed down to play along.

## Components, Libraries, Tools

* **Michael Gasche** created [autumo UI FX](https://www.jfx-central.com/libraries/autumouifx), the free, open-source library that we added to JFX Central in November as the replacement for the commercial autumo UI. This rapid JavaFX development framework provides the application shell — lifecycle, installer, i18n (PO gettext), user settings and recent files — so that an application is mostly the code that is actually specific to it. You can [find it on GitHub](https://github.com/autumoswitzerland/autumo-ui-fx).
* **Frank Delporte** released [Lottie4J 1.5.0](https://webtechie.be/post/lottie4j-1.5.0-from-3-to-60-frames-per-second/), a new version of the Java and JavaFX library to render Lottie animations. "_This release has no new file features and no API changes, it is all about speed. One of the test animations went from below 3 frames per second to a smooth 60._"
* **xdsswar** shared [a JavaFX PDF viewer built with JuxPDF](https://www.reddit.com/r/JavaFX/comments/1yetwlu/javafx_pdf_viewer_using_juxpdf/) on Reddit. The source code is available in the [jux-pdf-viewer repository on GitHub](https://github.com/xdsswar/jux-pdf-viewer). Seems "yet another PDF viewer for JavaFX" is a returning topic here ;-)
* **lazystone** shared [a CSS layout manager for JavaFX and Swing](https://www.reddit.com/r/foojay/comments/1yed7dg/css_layout_manager_for_javafx_and_swingand/) on Reddit: Hopje is a Java port of the Taffy layout engine, so components can be laid out with standard CSS. It is covered by the same tests as the original, and the author states that AI was used quite a lot in the port. The source code is available on [GitLab](https://gitlab.com/fx-labs/hopje), and release 0.16.1.0 is available on Maven Central.
* **Clemens Lanthaler** shared updates on two libraries:
  * [LibRawFX](https://github.com/lanthale/LibRawFX): updated to LibRaw 0.22.3, with direct extraction of embedded previews from RAW files for much faster browsing of large folders, a new 16-bit development interface, a ProPhoto color mode, and several speed and settings fixes.
  * [LibHeifFX](https://github.com/lanthale/LibHeifFX): version 1.5.0 updates to libheif 1.23.7 and supports 16-bit/HDR images, image sequences, and auxiliary images. It now ships platform-specific JARs, and `--enable-preview` is no longer needed as FFM is final since JDK 22.
* **ThreeSixty404**, the author of MaterialFX, shared [LibreFX, a distribution of OpenJFX 27](https://www.reddit.com/r/JavaFX/comments/1ygnz6w/there_is_a_new_javafx_in_town/) on Reddit, with changes OpenJFX does not have (yet). Version 27.3 is on Maven Central. Text now looks like native GTK 4 and DirectWrite text, with shaping, kerning, and variable fonts. On Linux it runs natively on Wayland through the GTK 4 glass from Thiago Sayão's jfx-wayland, and `StageStyle.EXTENDED` windows get rounded corners and a shadow. Module names and packages are the same as OpenJFX, only the Maven group changes. Feedback from macOS users is welcome.
* **Dirk Lemmermann** published [AnimatorFX](https://dlsc-software-consulting-gmbh.github.io/AnimatorFX/): a free, open source (Apache 2.0) motion design tool for JavaFX, with a visual editor to create animations and a lightweight `AnimationView` player to run them in your own application. It also imports and exports Lottie files, powered by [Lottie4J](https://lottie4j.com/).
* **ToeOk0815** shared on Reddit [OpenCascade / JavaFX Binding](https://github.com/skfcz/occjfx): an FMM-based binding between OpenCascade and Java, which also contains a viewer solution for JavaFX. Discussed in [this Reddit post](https://www.reddit.com/r/JavaFX/comments/1yj1oue/opencascade_javafx_binding/).

## Podcasts, Videos, Books

* **OddEstimate1627** shared on Reddit a video of [JavaOne 2013's Duke chess demo rebuilt for mobile](https://www.reddit.com/r/JavaFX/comments/1yji70l/javaone_2013s_duke_chess_demo_rebuilt_for_mobile/): an AI-assisted recreation of the original JavaOne 2013 chess demo, made while getting close to releasing the MobileFX library (Compose and iOS skins for JavaFX with mobile targets). It uses the original Duke Chess models and animations from OpenJDK, with the missing shaders for mesh skinning in JavaFX 3D figured out by an agent. It's fully playable and hooked up to the Calvin 6.1.1 Java chess engine using the Vector API. The video shows it running on JavaFX 27.0.1 as a GraalVM 25.6 Native Image on Windows, macOS, a Raspberry Pi, Android, and iOS.

## Tutorials

* **Sombriks** published [STate-Oriented REactivity with JavaFX Samples](https://sombriks.com.br/blog/0104-state-oriented-reactivity-with-javafx/): a reactivity technique called "STORE", demonstrated with a button counter, a login form backed by property-based models, and a debounced remote data service, including TestFX examples.
* **Adrian De Leon** published [Making the Build Enforce the Rules When an AI Writes Most of Your Java](https://foojay.io/today/build-enforced-rules-for-ai-written-java/) on Foojay: how Editora, an open-source JavaFX editor largely written with Claude Code, turns its key rules into build checks, including NullAway null-checking, architecture tests, and performance budgets.

## Miscellaneous

* **Dirk Lemmermann** shared [the Maven Central "Insights" numbers](https://bsky.app/profile/dlemmermann.bsky.social/post/3n45wo7io4s2d) for everything published open source via `com.dlsc` on Bluesky: "_Are these numbers good? I got no sense of the numbers popular frameworks have._"

## JFX Central

* The links of November got bundled in a [monthly overview on Foojay](https://foojay.io/today/javafx-links-of-november-2026/).
* New content on JFX Central:
  * Showcase: [Editora](https://www.jfx-central.com/showcases/editora): A keyboard-driven, open-source programmer's editor with language servers, a debugger and a spatial code map.
  * Libraries: [FxPilot](https://www.jfx-central.com/libraries/fxpilot): Lets AI agents inspect, drive and test a running JavaFX application through MCP.
