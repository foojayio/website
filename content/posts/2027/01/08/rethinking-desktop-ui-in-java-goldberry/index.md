---
title: "Rethinking Desktop UI in Java: Introducing the Goldberry Framework"
date: "2027-01-08"
description: "How Goldberry combines Java 25, KDL, CSS and native rendering for desktop apps, with GPU examples and benchmarks across six UI frameworks."
authors:
  - "nick-gritsenko"
image: "goldberry-showcase.jpg"
categories:
  - "Java Core"
  - "Project Panama"
  - "Performance"
related_posts:
  - "interview-with-liban-bande-gonzalez-skinning-javafx-applications"
  - "java-isnt-slow-three-versions-of-an-io-uring-read"
  - "lottie4j-1-5-0-from-3-to-60-frames-per-second"
---

*What does it take to build a Java desktop application that scrolls smoothly through 10,000 services, can be tested without a display, and ships as a single executable?*

## 1. Why I started Goldberry

Think of a desktop application written in Java. Did an IDE come to mind? It can index a project, update a test report and let you edit a file while both jobs are still running.

So why, in 2026, do I still hesitate when someone asks which Java UI toolkit to use for a new desktop application?

I can put a useful tool together quickly in Swing, with AWT handling the window and input. Then I want a table whose rows have a status badge and a small chart, with a dark theme and sensible keyboard navigation. Before long I’m writing custom cell renderers, measuring text and working out which parts of a cell I need to repaint. SWT gives me native controls, which is a real advantage until I want the same custom design on three operating systems.

JavaFX gets closer to the way I want to work. I like having properties, FXML and stylesheets. In the applications I was building, though, I wasn’t happy with how long some updates took to appear. I’ll show what I mean with a test runner that switches to a failure report and a monitoring tool that has to scroll through 10,000 services.

I wanted to keep writing Java. I also wanted to change a screen’s appearance without touching its event handlers, run a UI test in a build without opening a window, and give someone an executable they could launch without installing a JDK.

That combination is why I started [Goldberry](https://goldberry.dev/).

## 2. What I borrowed from other frameworks

Compose Desktop and Dear ImGui both let me describe a screen in terms of the state I have now. They make quite different choices about what survives the next update. Imagine that a background job changes a status badge while I’m typing in a filter box. I’d like to describe the new badge and leave the caret, text selection and scroll position alone.

Flutter’s distinction between widgets, elements and render objects gave me a way to do that. A description can be short-lived even when the thing it describes has been on screen for hours. From the web I took CSS for styling and flexbox for layout. From game development I borrowed the habit of asking exactly what has to happen on the next frame.

For the lower layers, I wanted to use existing native engines for tasks such as text shaping and rasterization. Two relatively recent additions to Java helped. The [Foreign Function & Memory API](https://www.oracle.com/java/technologies/javase/22-relnote-issues.html) became final in JDK 22 and the [Class-File API](https://docs.oracle.com/en/java/javase/24/migrate/significant-changes-jdk-24.html) in JDK 24. Goldberry uses the first to talk to native libraries and the second to prepare model bindings at build time. The framework itself targets Java 25 and newer.

## 3. How Goldberry turns application state into a frame

Goldberry is a desktop UI framework for Java 25 and newer. Its Java layer owns the component model, application-facing API, events, and coordination of UI updates. Specialized native libraries handle windowing, layout, text shaping, and rasterization.

Here’s how the [rendering stack](https://goldberry.dev/docs/overview/architecture.html) divides the work.

| Component | Responsibility |
|---|---|
| Java UI layer | Components, state, actions, and coordination of updates |
| Foreign Function & Memory API | Native calls, memory descriptions, and callbacks |
| SDL3 | Windows, input, and platform integration |
| Yoga | Flexbox layout and geometry |
| HarfBuzz | Text shaping |
| Blend2D | CPU rasterization of ordinary 2D UI |

Changing a color can require just a repaint. Changing a caption can make the text wrap, increase the height of a row and move every row below it. The framework has to decide which of those jobs to do for each update.

### A declarative interface with persistent state

Consider the filter field again. A **widget** describes how it should look now. An **element** keeps its place in the tree and holds on to state between builds. A **render object** remembers the geometry and painting information.

When Goldberry matches a new widget to an existing element by type and key, it can reuse the element. That’s how a screen can describe the filter field again without asking the user to start typing from scratch.

### Java, KDL, and CSS

Goldberry separates application behavior, screen structure, and appearance. Java contains models, actions, and custom components. KDL describes a widget tree and names the values and actions it uses. CSS supplies styling rules, themes, and visual states. Developers can also construct the widget tree directly in Java.

[KDL](https://kdl.dev/#overview) is a general-purpose document language. A document is a tree of named nodes. Each node can have positional arguments, named properties and children. KDL defines the syntax. Goldberry decides which names mean “make a button” or “call this Java method.”

Suppose a network connection fails. I want a Retry button, and I already have a Java method that can reconnect. I can expose it on a registered `@Model` or `@Actions` object.

```java
@Action("app.retry")
void retry() {
    retryConnection();
}
```

In KDL I can use that action by name.

```kdl
button "Retry" class="retry" press="app.retry"
```

Here `button` is the node name and `"Retry"` is its first argument, which becomes the label. The `class` property selects a CSS class. The `press` property names the Java action. KDL itself never executes Java code.

To put a message above the button, I can nest both nodes inside a `column`.

```kdl
column {
    text "Connection failed"
    button "Retry" class="retry" press="app.retry"
}
```

The nesting shows the structure of the screen without a chain of constructor calls or matching XML tags. A control can fit on one line, and a larger component remains a tree that can be read from the outside in. Goldberry’s [markup guide](https://github.com/DigitalSmile/goldberry/blob/v2026.3/book/src/guide/markup.md) describes the supported nodes and connections.

A CSS rule changes the button’s background on hover.

```css
button.retry:hover {
    background: #34495e;
}
```

Goldberry supports a subset of CSS, including selectors, cascade layers, custom properties, and inheritance. Markup and stylesheets can reload while the application runs. I can change spacing or color, see the result, and leave the action’s Java implementation alone. The [concept guide](https://goldberry.dev/docs/overview/concept.html) describes the styling and reload model.

### Binding ordinary Java models

Goldberry’s application model uses annotations such as `@Model`, `@Bind`, and `@Action`. Application values can remain ordinary Java fields, with the binding machinery connecting them to controls. The [application guide](https://goldberry.dev/docs/applications.html) explains the separation between values, actions, views, and the application lifecycle.

The implementation differs between deployment modes. On the JVM, an unwoven model is discovered reflectively. Changes are detected after a markup-dispatched action, at the beginning of each frame for the objects returned by `Application.models()`, or through an explicit `Models.refresh(model)` call. Use an explicit refresh for updates outside those paths, for example when handling the result of a background operation.

For Native Image, a build step transforms compiled classes using the JDK Class-File API. Assignments to bound fields are rewritten to notify their bindings, and generated binding tables remove reflection from that path. The [binding guide](https://goldberry.dev/docs/ahead-of-time-binding.html) explains which field writes the build step can intercept.

For example, `items.add(item)` changes a list’s contents without writing to the `items` field. A build step that watches assignments won’t see that call as a field write.

{{< gallery cols="1" >}}
goldberry-binding.webp | Figure 1. The same model source, two binding paths. The animation follows a field change through JVM refresh and through woven notification. | Binding paths for reflective detection on an unwoven JVM model and direct notifications after build-time weaving.
{{< /gallery >}}

### Native interoperability through FFM

Even the Retry button needs a layout engine to size it, a text engine to turn the label into positioned glyphs and a rasterizer to draw them. Yoga, HarfBuzz and Blend2D already do those jobs. How much native glue code would I have to maintain to use them from Java?

The [Foreign Function & Memory API](https://docs.oracle.com/en/java/javase/25/core/foreign-function-and-memory-api.html) (FFM) lets Java call native functions, describe native memory and supply callbacks to native code. Two things convinced me to use it.

The first reason for choosing FFM is where the binding code can live. Goldberry can describe a native function’s signature and [call it through a Java method handle](https://docs.oracle.com/en/java/javase/25/core/calling-c-library-function-foreign-function-and-memory-api.html). The framework does not need a conventional JNI bridge function for every operation it wants to expose. The native libraries and Goldberry’s native support code still exist. FFM makes the connection to their C-compatible interfaces expressible in Java.

The second reason is control over memory and ownership. A [`MemorySegment`](https://docs.oracle.com/en/java/javase/25/core/memory-segments-and-arenas.html) represents a region of memory, a `MemoryLayout` describes how data is arranged, and an `Arena` manages the lifetime of allocations associated with it. These concepts let the binding layer make memory sizes, layouts, and allocation lifetimes explicit. Goldberry wraps native resources so ordinary application code works with widgets, geometry, and state.

That still requires care. Closing an arena does not automatically call a library’s object destructor. A callback must remain valid while native code can invoke it. A pointer returned by a library may be borrowed or owned, and the wrapper must respect that contract. FFM helps express the boundary. The framework remains responsible for getting these lifetimes right.

I also chose to write the FFM declarations by hand. A generated binding for an entire library header can expose hundreds of functions that the UI never calls. Keeping only the declarations Goldberry uses makes it easier to review each function alongside the Java wrapper that owns its resources. The [binding decision record](https://github.com/DigitalSmile/goldberry/blob/v2026.3/book/src/adr/0010-hand-written-ffm-bindings.md) explains that choice and the removal of the separate jextract toolchain dependency.

Hand-written declarations need verification. Goldberry’s compiled native library reports the sizes, alignments, and field offsets of the structures the framework binds. Tests compare those values with the Java `MemoryLayout` declarations on the actual target. This catches a wrong layout before it becomes an unrelated-looking crash later. It does not replace reviewing a native function’s behavior when upgrading a dependency.

The cost still depends on how the API is used. Calling a native function once with an array of points and crossing the boundary for every point are both possible with FFM. They’re very different ways to draw the same line.

### Why rasterize the UI on the CPU?

One reason I chose Blend2D is that the same code can paint a window on my desktop and an image in a test. The second is that a lot of desktop UI spends most of its time standing still.

When I move the pointer over Retry, the button changes color. The rest of the dialog can stay as it is. If the backend preserves the previous buffer, Goldberry can repaint just the damaged region. Scroll a table and almost the entire viewport may change. Now the size of the surface, the cost of painting a row and the work shared among Blend2D’s raster threads all matter.

## 4. GPU rendering and the `canvas3d` widget

What if the dialog sits next to a 3D model that the user can rotate? I still want the buttons, text and menus to look exactly as they do in the rest of the application. I’d also like to leave the model’s geometry and shaders on the GPU.

The optional `goldberry-gpu` module lets the window use Metal, Vulkan or Direct3D 12. Blend2D still paints the ordinary widgets on the CPU. Goldberry uploads the changed pixels to a texture and can combine them with GPU layers in paint order. That’s how a label can appear on top of a rotating model.

{{< gallery cols="1" >}}
goldberry-cpu-gpu.webp | Figure 2. Ordinary widgets are rasterized by Blend2D on the CPU. The optional GPU path uploads UI pixels and combines them with GPU content before display. | CPU widget rendering followed by either CPU presentation or optional GPU upload, composition, and display.
{{< /gallery >}}

The [GPU example](https://goldberry.dev/docs/components/gpu.html) in the Showcase puts two copies of the same cube side by side. Leave the mouse alone for a moment. The left cube keeps spinning. The right one waits for you to move a slider.

{{< gallery cols="1" >}}
goldberry-gpu-cubes.jpg | Figure 3. The two canvases use different redraw policies. The label in the lower left is an ordinary UI element painted over the 3D view. | Goldberry GPU demo with a continuously rotating cube on the left and a second cube controlled by a slider on the right.
{{< /gallery >}}

[Source image](https://github.com/DigitalSmile/goldberry/blob/v2026.3/book/src/images/gallery-gpu.png).

Here’s the KDL for the continuous version.

```kdl
canvas3d renderer="cube" continuous=#true depth="d16"
```

The application registers a `Canvas3dRenderer` under the name `cube`. The stylesheet sizes the canvas, and `depth="d16"` requests a 16-bit depth buffer. In `init` the renderer creates its resources. Goldberry calls `resize` when the target size changes and `render` to record the drawing commands for a frame. The renderer frees its resources in `dispose`.

For a model viewer I’d leave out `continuous=#true`. Goldberry draws the initial view and reuses it until the size or the canvas’s `revision` changes. The slider changes the viewing angle and advances that revision. When I release the slider, Goldberry reuses the last image of the right cube while the left one keeps spinning.

You can inspect `Window.presentation()` to see which path the window took. Try launching with `-Dgoldberry.gpu=off`. The regular controls still work, and the canvas shows a notice explaining why the 3D view is unavailable.

## 5. Shipping and testing a Goldberry application

### What goes into the distribution?

There are two ways I might send you an application. If you already have Java 25, a ZIP containing the JARs, native libraries and launch scripts will do. If you just want to double-click an executable, I need a native build for your platform.

Goldberry’s Gradle plugin, `dev.goldberry.application`, works alongside Gradle’s `application` plugin. It selects the Goldberry bill of materials (BOM), defaults the Java toolchain to 25, chooses the host’s native libraries for local runs and supplies the launch flags. I still specify the main class, the toolkit dependency and the targets I want to ship.

This example uses the **2026.4-SNAPSHOT development build**. Its [setup guide](https://github.com/DigitalSmile/goldberry/blob/f0b452f78e60b951c5f91c2741b082938e3ef334/docs/snapshot/goldberry-gradle-plugin.md) describes how to resolve it. The plugin is awaiting its first release on the Gradle Plugin Portal. The getting-started example later in this article uses the released toolkit without this plugin.

```groovy
plugins {
    id 'application'
    id 'dev.goldberry.application' version '2026.4-SNAPSHOT'
}

dependencies {
    implementation 'dev.goldberry:goldberry'
}

application {
    mainModule = 'com.example.hello'
    mainClass = 'com.example.hello.Hello'
}

goldberry {
    targets = ['linux-x64', 'windows-x64', 'macos-aarch64']
}
```

The `targets` setting controls which native libraries go into the distribution. Local `run` and test tasks continue to use the host’s libraries. The supported target identifiers are `linux-x64`, `linux-aarch64`, `macos-aarch64`, and `windows-x64`.

I can then use the usual Gradle distribution tasks alongside the plugin’s native build tasks.

| Task | Result |
|---|---|
| `./gradlew run` | Launches the application locally with the host natives and required flags |
| `./gradlew distZip` | Packages the application, dependencies, selected natives, and launch scripts into a ZIP |
| `./gradlew distTar` | Produces the equivalent TAR distribution |
| `./gradlew installDist` | Creates an unpacked distribution under `build/install/` |
| `./gradlew nativeCompile` | Builds a native executable for the current host |
| `./gradlew nativeRun` | Builds and runs that native executable |

A JVM distribution still requires JDK 25 on the destination machine. Its launch scripts and native dependencies are packaged, but the JVM itself is not bundled.

For a standalone executable, `nativeCompile` prepares the woven application, includes KDL and CSS resources, registers selected native-library resources, and invokes GraalVM Native Image. The build machine needs GraalVM for JDK 25 and the appropriate native linker. The resulting executable can run without a separately installed JVM. The [native-build guide](https://goldberry.dev/docs/native.html) describes the underlying requirements, including foreign-call metadata.

A single JVM archive can carry native libraries for several platforms. A native executable targets one platform. The development plugin’s `goldberryBuildTargets` task can build the local target, dispatch the same pushed commit to configured GitHub Actions runners for the other targets and collect the executables. [Verification on live hosted runners](https://github.com/DigitalSmile/goldberry/blob/f0b452f78e60b951c5f91c2741b082938e3ef334/docs/gradle-plugin-plan.md#collect-executables-from-live-runners) is still part of the release work.

### UI that can be tested without opening a window

Rendering into memory creates a useful development tool. Goldberry’s public `Offscreen` API supports frame capture and interaction sessions, including input routing and a virtual clock. Tests can inspect the resulting state and layout as well as the image. The [testing guide](https://goldberry.dev/docs/guide/testing.html) distinguishes the public API from the project’s internal test fixtures.

For example, given a screen with a Save button and a model that counts saves, I can send a click through the UI and check that the handler ran exactly once.

```java
@Test
void savesFromUi() {
    var off = Offscreen.of(640, 480);
    try (var ui = off.session(screen)) {
        ui.click("save");
        assertEquals(1, model.saves());
    }
}
```

Reproducibility still requires controlled inputs. Fonts, viewport size, scale, data, time, and randomness all influence the result. Image comparisons may need a small tolerance for rasterization differences. Native focus behavior and other operating-system integrations still need tests in a real desktop session.

## 6. Two workloads, six UI stacks

How long does it take for a test runner to show me that a test failed? And how often does a monitoring window stall as I scroll down the list looking for the service that caused it?

I tried both tasks with Swing, JavaFX, SWT, Compose Desktop, Dear ImGui through Java bindings, and Goldberry. The runs used JDK 25 with FlatLaf 3.6.1 for Swing, OpenJFX 25, SWT 3.130.0 on GTK, Compose Multiplatform 1.9.1 with Kotlin 2.2.20, imgui-java 1.89.0 with GLFW/OpenGL 3, and Goldberry 2026.3. The next two figures are mockups of the tasks.

### A test finishes. What changes on screen?

The counter says `37 / 100`. One more test finishes, so the UI has to show `38 / 100`. A single digit changes. How much work can that possibly take?

Now suppose the test fails. This time the progress panel gives way to a test name, an error message and a Retry button. The framework may have to create controls, measure text and lay out a new part of the screen before it can paint anything.

{{< gallery cols="1" >}}
benchmark-test-panel-mockup.jpg | Figure 4. Two separate test-panel operations. The labels and values illustrate the task. The recorded boundary is a press followed by an observed pixel change in Xvfb. | Before-and-after mockups of a test counter update and a transition to a failed-test view.
{{< /gallery >}}

The table covers 120 measurements per operation. The timer starts with a press and stops when the observed pixels change in the Xvfb virtual display. That includes the UI work between those events. A physical keyboard, mouse and monitor are outside the measurement. The median is p50. At p95, 95% of observations are at or below the given time. Lower is better.

| Implementation | Counter p50, ms | Counter p95, ms | Failure view p50, ms | Failure view p95, ms |
|---|---:|---:|---:|---:|
| Swing | 10.3 | 18.6 | 10.9 | 17.5 |
| JavaFX | 14.9 | 16.5 | 20.5 | 26.7 |
| SWT | 16.1 | 17.3 | 17.7 | 20.1 |
| Compose Desktop | 4.0 | 7.7 | 6.6 | 12.4 |
| Dear ImGui | 2.0 | 3.4 | 3.0 | 3.5 |
| Goldberry | 2.8 | 4.1 | 4.7 | 6.7 |

Dear ImGui was quickest on both operations. Goldberry came next, with a p95 of 4.1 ms for the counter and 6.7 ms for the failure view. For JavaFX, the failure view took 20.5 ms at the median and 26.7 ms at p95.

One implementation detail is worth knowing before you compare the columns. Swing switches to a card it has already built, and SWT selects an existing child in a stack. JavaFX builds the failure view when the test fails and replaces the center of the layout. Goldberry builds a column and replaces a bound slot. Compose changes state, and Dear ImGui describes the visible branch on its next pass through the frame loop. In other words, some of the applications paid part of the cost before I pressed the button.

### Scroll through 10,000 services

Picture a service that was healthy a minute ago. The status badge is still green, but the line beside it has started to climb. As I scroll, I want to be able to spot that row.

The [monitoring specification](https://github.com/DigitalSmile/ui-bench/blob/c96872b124d0aecf32c25f49e0879ff2e476967a/spec/SPEC.md) gives each service an icon, a name, a status badge and a 60-point sparkline. Names include Latin and Cyrillic text and the occasional emoji. The window measures 1280 × 800 logical pixels, with a row height of 36 pixels.

The list is virtualized. There are 10,000 services in memory, but the interface only needs to build or paint the rows in and around the viewport. The screen also has a live filter and a theme switch. I measured scrolling separately.

{{< gallery cols="1" >}}
benchmark-monitoring-mockup.jpg | Figure 5. A schematic view of the monitoring workload, based on the shared specification. The displayed names and chart values are illustrative. | Monitoring mockup with a filter, theme toggle, service names, status badges, sparklines, and annotations showing the workload dimensions.
{{< /gallery >}}

See the [shared specification](https://github.com/DigitalSmile/ui-bench/blob/c96872b124d0aecf32c25f49e0879ff2e476967a/spec/SPEC.md).

You can find the code for the monitoring benchmark in [DigitalSmile/ui-bench](https://github.com/DigitalSmile/ui-bench). Look at how each one handles a row. Swing uses a list cell renderer, JavaFX reuses list cells and SWT uses an owner-drawn virtual table. Compose has a `LazyColumn`, Dear ImGui uses its list clipper, and Goldberry combines a KDL header with Java-built rows and CSS.

The run included three ten-second scrolling passes per implementation. The interval in the table is the time between consecutive `FRAME` timestamps. I’m especially interested in p99, the point above which the slowest one percent of intervals fall. A long pause can be conspicuous even when the median looks good.

| Implementation | FRAME p50, ms | FRAME p95, ms | FRAME p99, ms | Process RSS, MiB |
|---|---:|---:|---:|---:|
| Swing | 4.3 | 14.3 | 30.2 | 293 |
| JavaFX | 16.1 | 32.5 | 96.2 | 447 |
| SWT | 67.9 | 236.0 | 248.8 | 187 |
| Compose Desktop | 23.2 | 55.0 | 90.1 | 594 |
| Dear ImGui | 12.1 | 16.5 | 22.2 | 255 |
| Goldberry | 3.6 | 5.9 | 10.6 | 331 |

Goldberry’s p99 was 10.6 ms. Swing’s was 30.2 ms and JavaFX’s was 96.2 ms. Memory tells a different story. The Goldberry process used 331 MiB of resident memory (RSS), more than Swing, SWT or Dear ImGui and less than JavaFX or Compose. RSS includes memory outside the Java heap.

A 60 Hz monitor refreshes roughly every 16.7 ms. It’s tempting to compare that number directly with the table. Each implementation emits its `FRAME` marker at a point in its own update loop, though, and those points can differ. A callback can run before a frame reaches the display. That’s why I’ve kept the intervals in milliseconds instead of converting them to screen FPS.

### How long until the application opens?

For startup I used the [Goldberry Showcase](https://goldberry.dev/#showcase), the interactive gallery of widgets and complete screens. The table shows the median time from process launch to the first displayed frame in four configurations.

| Goldberry launch mode | Median startup, ms |
|---|---:|
| JVM, cold launch | 1,980 |
| JVM with JDK 25 AOT cache | 1,340 |
| Native Image with GPU | 519 |
| Native Image without GPU | 365 |

The JDK 25 AOT cache cut 640 ms from the median JVM launch. Both native builds opened in under a second. The native build with the GPU enabled took 154 ms longer to show its first frame than the CPU-only build.

## 7. Three applications built with Goldberry

### Deploy Orc — when is a deployment finished?

All three Helm upgrades have finished. Can I deploy to staging?

Look at the middle column of the screenshot. Only three of six pods are ready. The API has both replicas, the worker has one, and the web application has none. If this screen just said “Deployment complete,” I’d be making a release decision on the wrong information.

{{< gallery cols="1" >}}
deploy-orc-rollout.jpg | Figure 6. The billing release is still rolling out in development. The demo uses simulated GitLab, Kubernetes and Grafana data. | Deploy Orc showing three completed Helm upgrades, three of six Kubernetes pods ready and a queued health check.
{{< /gallery >}}

Deploy Orc is a macOS application for coordinating a release across environments. I choose the order, in this case development, staging and production. The application triggers the GitLab jobs for `billing-api`, `billing-worker` and `billing-web`, follows their Kubernetes rollouts and waits for the health checks.

Once all the pods are ready, there’s a five-minute observation period. I can inspect the HTTP 5xx rate, traffic, CPU, memory and alerts while it runs. When development passes, the app asks for approval to move to staging.

{{< gallery cols="1" >}}
deploy-orc-staging.jpg | Figure 7. The next action is now mine. “Open gate to staging” starts the staging jobs. Production still requires a separate decision. | Deploy Orc with every development check complete, the Open gate to staging button enabled, and production still closed.
{{< /gallery >}}

I like that I can tell at a glance when to put the window aside. While pods are starting, I can read the logs or wait. Once the gate appears, waiting another five minutes won’t move the release forward.

### Gwent Showcase — two points behind, five cards left

In this single-player tavern card game, I’m playing against Zyvik. He’s thinking. I’m looking at my hand and wondering how much I’m willing to spend to win the first round.

{{< gallery cols="1" >}}
gwent-round-one.jpg | Figure 8. My two rows are worth 8 and 22. The totals on the right put me two points behind Zyvik. | Gwent Showcase in round one. The player has five cards in hand and 30 points across two rows. Zyvik has 32 points.
{{< /gallery >}}

On my turn I can play one card or pass and keep the rest for the next round. Once we both pass, the player with the higher total across both rows wins the round. The first to win two rounds takes the match.

The play log on the left tells me why the board has just changed. Zyvik used Stockpile, and a Volunteer appeared on his side. The row totals tell me what that means for the score. I can make my next decision without counting the cards on the table again.

The difference between the board and the match becomes obvious at the end. The board has cleared, but I still want to know how close I came.

{{< gallery cols="1" >}}
gwent-result.jpg | Figure 9. Zyvik won both rounds. The second was much closer than the first. | The match result shows losses of 39 to 63 and 13 to 18, a final score of zero rounds to two, and a Play Again button.
{{< /gallery >}}

This is an unofficial fan work and is not approved/endorsed by CD PROJEKT RED.

### Goldberry Showcase — browsing without interrupting playback

Open **Demos → Lookalike** in the [Showcase](https://goldberry.dev/#showcase). Start “Midnight Arcade” by Kilowatt Kids in the Night Drive playlist. The player highlights the third row. The same track appears in the bottom bar and the panel on the right, with “Glasshouse” next in the queue.

{{< gallery cols="1" >}}
showcase-player.jpg | Figure 10. The music player combines standard rows, buttons, icons and sliders with a single stylesheet. | The Night Drive playlist in the Goldberry Showcase. Midnight Arcade is highlighted in the list and appears in the bottom player bar and the Now Playing panel.
{{< /gallery >}}

Now open **Weekly Finds**. The list changes, but “Midnight Arcade” keeps playing and “Glasshouse” is still next. The interesting part of the [Java code](https://github.com/DigitalSmile/goldberry/blob/v2026.3/example/src/main/java/dev/goldberry/example/ui/lookalike/player/Session.java) is a pair of fields on the `Session` record. The playlist I’m looking at is `viewing`. The playlist that supplies the next track is `queue`. Opening a playlist changes the first and leaves the second alone. Give them a single field called `selectedPlaylist` and browsing can accidentally change what plays next.

A clock simulates playback in this demo. Its [view code](https://github.com/DigitalSmile/goldberry/tree/v2026.3/example/src/main/java/dev/goldberry/example/ui/lookalike) builds the sidebar, playlist and optional Now Playing panel above the player bar. Close that panel and the list has more room, while the track and playback position survive the layout change.

For the opposite problem, try **Content → Markdown**. Here I *want* two views to share one value. Type a heading on the left and the preview changes on the right. Tick a task in the preview and the edit goes back into the Markdown source.

{{< gallery cols="1" >}}
showcase-markdown.jpg | Figure 11. One document feeds both panes. You can also open the larger scrolling example below the editor. | Goldberry’s Markdown example showing editable text on the left and the same document rendered with headings, emphasis and mathematics on the right.
{{< /gallery >}}

## 8. How to try Goldberry

### Run the Showcase

The quickest route is the [Showcase download on goldberry.dev](https://goldberry.dev/#downloads). The [2026.3 release](https://github.com/DigitalSmile/goldberry/releases/tag/v2026.3) provides native executables for **Windows x64, Linux x64 and macOS on Apple silicon**. Run the `.exe` on Windows, or unpack the `.tar.gz` archive and launch the executable on Linux or macOS. You don’t need to install Java for these builds.

Press **Ctrl+K** and search for **Lookalike**, **Markdown** or **GPU**. I’d start with the playlist experiment above, then switch between the light and dark themes and try the controls with the keyboard.

### Run the Showcase from source

The toolkit also ships native libraries for **Linux ARM64**. On that platform you can build the Showcase from source. You’ll need Git, JDK 25, CMake 3.28 or newer, Ninja and a C/C++ toolchain. The [build guide](https://goldberry.dev/docs/contributing/building.html) lists the platform dependencies.

```sh
git clone --depth 1 --branch v2026.3 https://github.com/DigitalSmile/goldberry.git
cd goldberry
./gradlew :natives:checkToolchain
./gradlew :natives:cmakeBuild
./gradlew run
```

The toolchain check tells you which tools or development headers are missing. On Windows, use `gradlew.bat` from the x64 Native Tools Command Prompt for Visual Studio 2022.

### Build a small Java application

For your own project, the [first Java application guide](https://goldberry.dev/docs/getting-started/first-java-application.html) walks through a six-file counter. It uses Gradle’s standard `application` plugin, the `dev.goldberry:goldberry-bom:2026.3` platform, `dev.goldberry:goldberry` and the native libraries for the target systems. You can use the published dependencies without building Goldberry from source.

With a Gradle wrapper in the project, run `./gradlew run`. Click **Press me** twice, then **Reset**. The label should go from “Pressed 0 times” to “Pressed 2 times” and back to zero. Now change the label of the Reset button in `hello.kdl`, keeping `press="counter.reset"`, and run it again. You’ve changed the UI without editing the Java action.

If you’re setting up your own launcher, the modular example uses `--enable-native-access=dev.goldberry.natives`. On macOS, also pass `-XstartOnFirstThread`. The guide’s Gradle build supplies these flags.

### Check the fit for your users

The [platform requirements](https://goldberry.dev/docs/getting-started/requirements.html) cover Linux x64 and ARM64 with glibc 2.28 or newer on X11 or Wayland, macOS on Apple silicon and Windows x64. Goldberry 2026.3 has no native builds for Intel Macs or Windows on ARM. The embedded web view is unavailable on Wayland.

One [limitation](https://goldberry.dev/docs/overview/limitations.html) is especially important for a public-facing application. Goldberry records widget roles and accessible names in a semantics tree, but 2026.3 has no bridge from that tree to platform screen readers on any supported system. If your users rely on a screen reader, that’s a blocker.

## 9. What comes next?

- **[Kotlin support](https://github.com/DigitalSmile/goldberry/blob/f0b452f78e60b951c5f91c2741b082938e3ef334/docs/goldberry-kotlin-support-implementation-plan.md).** I want to start with Kotlin models and actions behind the same KDL and CSS files Java applications use today. An optional Kotlin DSL would let developers describe widgets in Kotlin as well.
- **[Cross-platform Gradle builds](https://github.com/DigitalSmile/goldberry/blob/f0b452f78e60b951c5f91c2741b082938e3ef334/docs/gradle-plugin-plan.md).** The goal is to select the targets once and collect a tested executable for each platform from a single Gradle invocation. The next steps are to verify the workflow on hosted runners and publish the application plugin.
- **[More widgets](https://github.com/DigitalSmile/goldberry/blob/f0b452f78e60b951c5f91c2741b082938e3ef334/docs/widget-expansion-plan.md).** A number field that accepts typed values and keyboard steps would give a property grid a useful editor. I’d also like to turn the Showcase search you opened with Ctrl+K into a reusable command palette.
- **[Performance](https://github.com/DigitalSmile/goldberry/blob/f0b452f78e60b951c5f91c2741b082938e3ef334/docs/goldberry-performance-experimental-plan.md).** How much startup time could we save by preparing KDL and CSS at build time? Which calls across the Java/native boundary are worth batching? I want to measure those changes against startup time, slow frames and memory use.

Further plans include [IDE support](https://github.com/DigitalSmile/goldberry/blob/f0b452f78e60b951c5f91c2741b082938e3ef334/docs/ide-plugin-plan.md) for navigating from a KDL action to its Java method, and an optional [AWT-free PDF reader](https://github.com/DigitalSmile/goldberry/blob/f0b452f78e60b951c5f91c2741b082938e3ef334/docs/pdf-engine-plan.md).

If you try Goldberry, pick one screen from your own application. Choose the one with the awkward interaction, like a background refresh while someone is halfway through typing a filter. Does the caret stay put? Does the table keep its scroll position? If something goes wrong, please [open an issue](https://github.com/DigitalSmile/goldberry/issues) with a small example, the steps to reproduce it and the platform you ran it on.
