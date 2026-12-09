---
title: "Shipping a Java app as .deb for AMD64 and ARM64 (Raspberry Pi) with a single build"
date: "2026-12-22"
description: "Ship a Java app as a self-contained .deb for both AMD64 and ARM64 from a single mvn package, using jlink, jpackage, Podman and QEMU."
authors:
  - "jurrie-overgoor"
image: "jlink-jpackage-amd64-arm64.jpg"
categories:
  - "Java Core"
  - "DevOps"
  - "Arm"
  - "Raspberry Pi"
related_posts:
  - "using-jlink-to-create-smaller-docker-images-for-your-spring-boot-java-application"
  - "creating-executables-for-javafx-applications"
  - "melodymatrix-v1-0-0-released-shipping-a-javafx-app-with-jdeploy-github-actions-and-auto-update"
  - "building-java-containers-without-a-dockerfile-azul-zulu-and-paketo-buildpacks"
  - "using-the-azul-zulu-docker-official-images-from-simple-pull-to-lean-container"
---

How do you ship a Java application to someone who just wants to *run* it? For most of us the answer is still
"install a JDK, download the jar, type `java -jar`". It works, but it pushes a chore onto your users: pick a JDK,
pick the right version, keep it updated, and write a start script.

The JDK has offered something better for years. **jlink** builds a trimmed Java runtime that holds only the modules
your application needs. **jpackage** wraps that runtime and your jar into a native installer: a `.deb`, `.rpm`,
`.msi` or `.dmg`. Both have been in the JDK since Java 9 and Java 16 respectively, but I rarely see them used outside
the desktop and JavaFX world. That's a pity, because they work just as well for a headless server process.

This article walks through how I package one of my side projects, xremote-proxy, as a self-contained `.deb` that
installs as a systemd service. It also covers the part that took me the longest to work out: one `mvn package` on my
AMD64 laptop produces the package for **both AMD64 and ARM64**, without using an ARM machine in the process.

## The application: xremote-proxy

The reason for all this is somewhat niche. For the purpose of this article, it suffices to say that I have a Java application called xremote-proxy that I want to run on a Raspberry Pi.
It should "just work", meaning `sudo apt install ./xremote-proxy_0.0.7_arm64.deb`. No installing a JDK first, no need for custom start scripts.
It should be a [systemd](https://systemd.io/) service that starts after a reboot.

But beware: a Raspberry Pi doesn't have the same processor architecture as a regular laptop! A Pi's CPU is [ARM64](https://en.wikipedia.org/wiki/AArch64) (or [ARM32](https://en.wikipedia.org/wiki/ARM_architecture_family#AArch32) for some models), while my laptop's CPU is [AMD64](https://en.wikipedia.org/wiki/X86-64).
The installer should be available for AMD64 and for ARM64.

<details>
<summary>Still want to know what the Java application does? Click here! (Warning: music-nerd stuff 😀)</summary>
<hr/>

I'm in a band, and when we do shows we sometimes bring our own lighting equipment.
These lights are controlled by [DMX](https://en.wikipedia.org/wiki/DMX512). There's a Raspberry Pi hanging in the lighting rig. It's connected to the lights via DMX and runs the [QLC+](https://www.qlcplus.org/) lighting software.
That software thus runs the light show. But just looping a static light show isn't enough. We need a way to flash lights, or to toggle different loops. This can be done by sending [OSC](https://opensoundcontrol.stanford.edu/) messages to QLC+.

Our audio engineer uses a [Behringer WING](https://www.behringer.com/en/products/0603-AEV) digital mixing console. And on stage is a [Behringer X32](https://www.behringer.com/en/products/0603-ADP).
Both have user-assignable buttons. The WING has [a dedicated API called WAPI](https://x32ram.com/wapi). The X32 sends out OSC messages (but _different_ OSC messages than those of QLC+).
I wrote [xremote-proxy](https://github.com/Jurrie/xremote-proxy), which translates WAPI/OSC messages coming from the WING/X32 to OSC messages going to QLC+, and vice versa.
I install xremote-proxy on the Raspberry Pi, and communication to the WING and X32 is via Wi-Fi.
The result is that our audio engineer can control the light show from his console, so he can do both lights and sound.

```mermaid
graph LR
    subgraph foh["Front of house"]
        WING["Behringer WING"]
    end
    subgraph stage["On stage"]
        X32["Behringer X32"]
    end
    subgraph pi["Raspberry Pi"]
        PROXY["xremote-proxy"]
        QLC["QLC+"]
    end
    LIGHTS["Lights"]
    WING <-->|"WAPI<br/>over Wi-Fi"| PROXY
    X32 <-->|"OSC<br/>over Wi-Fi"| PROXY
    PROXY <-->|OSC| QLC
    QLC -->|DMX| LIGHTS
```

...And now back to Java!
<hr/>
</details>

## Step 1: jlink - a runtime with only what you need

We'll start with creating a runtime with [jlink](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jlink.html).
A full JDK is a few hundred megabytes, and most of that is tooling and modules your application never touches.
`jlink` takes a set of modules and links them, along with everything they depend on, into a standalone runtime
image: a directory with a `bin/java` and nothing else you don't need.

| | Size |
|---|---|
| Full JDK (`eclipse-temurin:25-jdk`) | 301 MB |
| jlinked runtime for xremote-proxy (`java.base,java.instrument`) | 56 MB |

<!-- 56 MB measured with Temurin 25.0.4 on amd64 and the jlink flags below. -->

So the runtime is less than a fifth of the full JDK.

### Which modules do I need? jdeps knows!

xremote-proxy is not a modular application: there is no `module-info.java`, just a fat jar built with the
`maven-assembly-plugin`. That's fine for jlink, but it means you have to tell it which JDK modules to include.
You could guess that - and it's a good way to get a `NoClassDefFoundError` on the one code path you
didn't test. The JDK ships a tool that works it out for you: [`jdeps`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jdeps.html).

```bash
jdeps --print-module-deps --ignore-missing-deps target/xremote-proxy-0.0.7.jar
```

The output is:
```
java.base,java.instrument
```

`--print-module-deps` prints exactly the comma-separated list that `jlink --add-modules` wants.
`--ignore-missing-deps` stops jdeps from failing on optional dependencies that aren't on the classpath, which
happens a lot with logging frameworks.

{{< tip >}}
Run jdeps as part of the build, rather than pasting its output into your build file once. Then the module list
can't go stale when you add a dependency. You'll see how [later in this article](#generating-the-module-list-during-the-build).
{{< /tip >}}

#### Ignoring certain modules

But wait...? My application depends on `java.instrument`?! That's the module for Java agents, and I'm not writing one.
If you run jdeps with `-verbose:class`, it tells you why it thinks so:

```
jdeps --ignore-missing-deps -verbose:class target/xremote-proxy-0.0.7.jar
```

The output is (abbreviated):
```
...
   org.slf4j.agent.AgentPremain                       -> java.lang.instrument.ClassFileTransformer          java.instrument
   org.slf4j.agent.AgentPremain                       -> java.lang.instrument.Instrumentation               java.instrument
   org.slf4j.instrumentation.LogTransformer           -> java.lang.instrument.ClassFileTransformer          java.instrument
...
```

So the dependency on `java.instrument` comes from SLF4J's agent classes in `slf4j-ext`, which my OSC library
`javaosc-core` pulls in. xremote-proxy doesn't use those classes, but jdeps looks at every class in the fat jar,
not just the ones used at runtime.

Of course, I could filter out this dependency with Maven.
For a more fine-grained filter, I could use jdeps' `-include` option. It takes a regex of the classes to analyse, and a
negative lookahead turns it into an exclude:

```
jdeps --print-module-deps --ignore-missing-deps \
  -include '^(?!org\.slf4j\.agent\.|org\.slf4j\.instrumentation\.).*' \
  target/xremote-proxy-0.0.7.jar
```

I decided not to. If dependency `javaosc-core` claims it needs transitive dependency `slf4j-ext`, I'm not going to risk breaking something by excluding it.
Every class I exclude by hand is a case I have to test when that dependency changes.
Besides, `java.instrument` adds less than 100 KB to the runtime. So having the module included at the expense of 100 KB seems the best choice.

{{< tip >}}
Verify the output of jdeps. Use `-verbose:class` to see why it includes a module, and then decide whether that
module is worth filtering out.
{{< /tip >}}

### Generating the module list during the build

I let Maven run `jdeps` in the `package` phase, right after the fat jar is built, with the `exec-maven-plugin`:

```xml
<plugin>
	<groupId>org.codehaus.mojo</groupId>
	<artifactId>exec-maven-plugin</artifactId>
	<executions>
		<execution>
			<id>create-modules.txt</id>
			<phase>package</phase>
			<goals>
				<goal>exec</goal>
			</goals>
			<configuration>
				<executable>jdeps</executable>
				<arguments>
					<argument>--print-module-deps</argument>
					<argument>--ignore-missing-deps</argument>
					<argument>${project.build.directory}/${project.artifactId}-${project.version}.jar</argument>
				</arguments>
				<outputFile>${project.basedir}/modules.txt</outputFile>
			</configuration>
		</execution>
	</executions>
</plugin>
```

Note that `modules.txt` goes into the project directory, not into `target/`, and that it's under version control.
That's on purpose. I do not want extra modules included without my knowing.
When a new dependency needs an extra JDK module, the file changes, and I see it in `git status`.

{{< caution >}}
jdeps only sees what is in the bytecode. A module that your code reaches only at runtime, through
`Class.forName("…")` or a `ServiceLoader` provider, doesn't show up. Common examples are `jdk.charsets`,
`jdk.localedata` and `jdk.zipfs`. Because `modules.txt` is regenerated on every build, add such modules in the
jlink command instead, for example `--add-modules $(cat modules.txt),jdk.localedata`. And test your application on
the jlinked runtime, not only on your full JDK.
{{< /caution >}}

### The jlink command

Now that we have our list of required modules, we can use `jlink` to build a runtime with just those modules included.
The `jlink` command is:

```bash
jlink \
  --add-modules $(cat modules.txt) \
  --strip-debug \
  --compress zip-0 \
  --no-header-files \
  --no-man-pages \
  --output /home/jurrie/xremote-proxy/target/jlink-jre
```

What the flags do:

- `--strip-debug` removes debug attributes from the class files. You still get stack traces with line numbers
  for *your* code, because that lives in your jar, not in the runtime.
- `--no-header-files` and `--no-man-pages` drop the C headers for JNI development and the man pages. These are not required during runtime, so this is a quick and easy way to save a few bytes.
- `--compress zip-0` selects "no compression" for compressing resources. The resulting .deb is compressed anyway, so compressing twice gains little and [will lead to a higher startup time](https://bugs.openjdk.org/browse/JDK-8157991).

Note that you can also specify `--generate-cds-archive` to generate [Class Data Sharing](https://docs.oracle.com/en/java/javase/25/vm/class-data-sharing.html) archives.
This will make your application start up faster. For `xremote-proxy` I didn't see spectacular results, so I left it out.

## Step 2: jpackage - from jar to native installer

Alright, we have our custom runtime! Now we can package it up together with our fat jar to make an installer.

`jpackage` takes your application (one or more jars) and a runtime image, and builds a platform-native package
from them. On Linux that's `deb` or `rpm`, on Windows `exe` or `msi`, on macOS `pkg` or `dmg`. You can also ask
for an `app-image`, which is the unpacked directory layout without an installer around it.

This is the call that builds the `.deb`:

```bash
jpackage \
  --type deb \
  --runtime-image /home/jurrie/xremote-proxy/target/jlink-jre \
  --name "xremote-proxy" \
  --app-version "0.0.7" \
  --vendor "Jurrie Overgoor" \
  --description "Converts OSC messages between X32 and QLC+" \
  --about-url "https://github.com/Jurrie/xremote-proxy/" \
  --license-file /home/jurrie/xremote-proxy/LICENSE \
  --linux-deb-maintainer "xremote-proxy@jurr.org" \
  --input /home/jurrie/xremote-proxy/jpackage-input \
  --main-jar "xremote-proxy-0.0.7.jar" \
  --resource-dir /home/jurrie/xremote-proxy/jpackage-resources \
  --dest /home/jurrie/xremote-proxy/target/output
```

The important options:

- `--runtime-image` points at the jlinked runtime from the previous step. Without it, jpackage runs jlink itself
  with a default module set. Giving it your own runtime keeps you in control.
- `--input` is a directory whose *whole contents* are copied into the package, and `--main-jar` says which jar in
  there to launch. Remember the "whole contents" part, because it comes back in the next section.
- `--resource-dir` lets you override the templates jpackage uses for the package. More on that below.

After `apt install`, this is what ends up on disk:

```
/opt/xremote-proxy/
├── bin/xremote-proxy       ← native launcher generated by jpackage
├── lib/app/                ← your jar(s), xremote-proxy.cfg (launcher config)
├── lib/libapplauncher.so   ← native part of the launcher
├── lib/runtime/            ← the jlinked JRE
└── share/doc/copyright     ← from --license-file
```

The launcher in `bin/` is a small native executable. It starts the bundled runtime with your jar on the class path,
so there's no shell script and no dependence on a system-wide `java`.

## Gotcha: a systemd service in a jpackage .deb

jpackage is clearly designed for desktop applications. However, since JDK 19 jpackage has a `--launcher-as-service` option.
It puts a systemd unit for the launcher into the package, under `/lib/systemd/system/`
where it belongs. It also generates a `postinst` that enables and starts the service, and a `prerm` that stops and
disables it. You can still bring your own unit: put a file named `<package name>-<launcher name>.service` in
`--resource-dir`, and jpackage uses that instead of its default template. Run jpackage with `--verbose` and it
tells you the exact file name for every resource you can override.

I tried it on xremote-proxy, but it didn't do what I needed, so I stayed with my own scripts. Three things put me off:

- **The service name is fixed.** It's always `<package name>-<launcher name>`, so mine became
  `xremote-proxy-xremote-proxy.service`. There's no option to change it, and anyone who had a `systemctl edit`
  override for the old name would lose it on upgrade.
- **Installing without a running systemd fails.** The generated `postinst` runs `systemctl enable --now`. In a
  container or a chroot, the `enable` works but the start doesn't, and `set -e` turns that into a failed install:
  I got a package stuck as `half-configured`. That matters if you install the package while building a container
  image or a Raspberry Pi SD-card image. `dh_installsystemd`'s scripts, and mine, check for
  `/run/systemd/system` before they start anything.
- **An upgrade turns the service back on.** The generated `prerm` disables the service on upgrade and `postinst`
  enables it again, so a user who had deliberately disabled it finds it running after the next `apt upgrade`.

If none of that bothers you, for example because your package only ever lands on a running machine, try
`--launcher-as-service` first. It's a lot less code to maintain.

But I'm stubborn, and want to have this service exactly the way I like it. Making xremote-proxy a proper service took some tricks.

### 1. Smuggle the unit file in through `--input`

Everything in `--input` ends up in `/opt/xremote-proxy/lib/app/`. So the unit file goes in there next to the jar:

```ini
[Unit]
Description=xremote-proxy
After=network.target

[Service]
ExecStart=/opt/xremote-proxy/bin/xremote-proxy
WorkingDirectory=/opt/xremote-proxy

[Install]
WantedBy=multi-user.target
```

### 2. Copy it into place with my own `postinst`, remove it with `postrm`

Sadly, the default scripts do not provide any hooks for you to hook your own scripts into. So I resorted to overwriting the default scripts.

jpackage generates Debian maintainer scripts from internal templates, but if a file with the same name exists in
`--resource-dir`, it uses yours instead. So I ship the following files: `postinst`, `postrm` and `prerm`.

The snippets below show only the interesting part of each script. The complete scripts, which start with
`#!/bin/sh` and `set -e` like every maintainer script, are in the
[`debian/` folder of the repository](https://github.com/Jurrie/xremote-proxy/tree/xremote-proxy-0.0.7/debian).

My `postinst` copies the unit file to where systemd looks for it, and then does what `dh_installsystemd` would normally generate: enable the service and start it.

```bash
if [ "$1" = "configure" ] || \
	[ "$1" = "abort-upgrade" ] || \
	[ "$1" = "abort-deconfigure" ] || \
	[ "$1" = "abort-remove" ]
then
	# jpackage can't put the unit file in the right place inside the .deb,
	# so copy it here. Copy, not move: postinst can run more than once
	# (dpkg-reconfigure, error recovery). A moved file is gone the second time.
	cp /opt/xremote-proxy/lib/app/xremote-proxy.service /lib/systemd/system/

	deb-systemd-helper unmask 'xremote-proxy.service' >/dev/null || true
	if deb-systemd-helper --quiet was-enabled 'xremote-proxy.service'; then
		deb-systemd-helper enable 'xremote-proxy.service' >/dev/null || true
	else
		deb-systemd-helper update-state 'xremote-proxy.service' >/dev/null || true
	fi

	if [ -z "${DPKG_ROOT:-}" ] && [ -d /run/systemd/system ]; then
		systemctl --system daemon-reload >/dev/null || true
		deb-systemd-invoke start 'xremote-proxy.service' >/dev/null || true
	fi
fi
```

My `postrm` removes the unit file again, then masks the service on `remove` and purges it on `purge`.

One detail in `postrm` matters more than it looks: use `rm -f`, not `rm`. The scripts run with `set -e`, so if
the unit file is already gone for whatever reason, a plain `rm` fails the whole script, and dpkg leaves the
package half-removed.

```bash
if [ "$1" = "remove" ]; then
	rm -f /lib/systemd/system/xremote-proxy.service
fi
```
{{< warning >}}
Once you override files in `--resource-dir`, such as `postinst` or `prerm`, jpackage's own version is no longer used.
If you also need what jpackage normally puts in there, such as desktop integration, copy that part of its template
into yours.
{{< /warning >}}

### 3. Stop the service before its files disappear with `prerm`

The jpackage default `prerm` script does nothing for a service it didn't create. So on `apt remove`, dpkg deleted `/opt/xremote-proxy` while the JVM kept running
from the deleted files, and systemd saw a unit that was "not-found" but still active, until the next reboot.

The fix is a `prerm` that stops the service before dpkg removes anything. It does that on `upgrade` too, because
my `postinst` only *starts* the service, and starting an already running service does nothing. Without the stop,
the old version would keep running after an upgrade.

```bash
if [ -z "${DPKG_ROOT:-}" ] && \
	{ [ "$1" = remove ] || [ "$1" = upgrade ]; } && \
	[ -d /run/systemd/system ]
then
	deb-systemd-invoke stop 'xremote-proxy.service' >/dev/null || true
fi
```

Like the other scripts, it goes into `--resource-dir`, where it replaces jpackage's default `prerm`.

## And now for ARM64!

So far so good! We built an installer containing our custom runtime and application.
But if you try to run the packaged binaries on the Raspberry Pi it will not work.
The problem? They are built for AMD64. And the Raspberry Pi needs ARM64.

### The problem: jlink and jpackage don't cross-compile

- **jpackage only builds for the platform it runs on.** It has no `--target-platform` option. The native launcher
  it puts in `bin/` is compiled for the host's OS and CPU.
- **jlink can, in theory, link a runtime for another platform**, if you point `--module-path` at that platform's
  `jmods`. But you'd still need jpackage to run on ARM64, so that doesn't help much.
- I don't want a Raspberry Pi as a build server, and I don't want to run my release on two machines.

What I *do* want is to run an ARM64 JDK on my AMD64 laptop. That's what QEMU is for.

### The trick: Podman and QEMU in a multi-stage build

[QEMU user-mode emulation](https://www.qemu.org/docs/master/user/main.html) can run a single Linux binary built
for another CPU. Combined with the kernel's `binfmt_misc` feature, it does this transparently: the kernel sees an
ARM64 ELF binary and hands it to `qemu-aarch64` without you noticing. On Debian or Ubuntu, one package sets it all
up:

```bash
sudo apt install podman qemu-user-binfmt
```

`qemu-user-binfmt` registers its binfmt handlers with the *fix-binary* flag, so they also work inside containers.

For older systems (Ubuntu Noble and older) the package is called `qemu-user-static`.

You can check if it works with:

```bash
podman run --rm --platform \
  linux/arm64 docker.io/library/eclipse-temurin:25-jdk-noble uname -m
# aarch64
```

That's a real ARM64 Temurin image, running on an AMD64 machine.

Now the build. The Dockerfile itself knows nothing about architectures. It has two stages: a `builder` stage
that runs jlink and jpackage, and an `output` stage that starts `FROM scratch` and holds only the resulting
`.deb`. The trick is in how Podman is called:

```bash
podman build . --file target/Dockerfile \
  --platform linux/amd64,linux/arm64 \
  --output type=local,dest=target/
```

With two platforms, Podman runs the whole Dockerfile twice: once natively, and once with the `linux/arm64`
variant of every base image, which runs through QEMU without any further help.

```mermaid
graph LR
    JAR["target/xremote-proxy-0.0.7.jar<br/>modules.txt"] --> A
    JAR --> B
    subgraph "podman build --platform linux/amd64,linux/arm64"
        subgraph "linux/amd64"
            A["builder<br/>jlink → jpackage"] --> SA["output<br/>FROM scratch"]
        end
        subgraph "linux/arm64"
            B["builder (via QEMU)<br/>jlink → jpackage"] --> SB["output<br/>FROM scratch"]
        end
    end
    SA --> D1[target/xremote-proxy_0.0.7_amd64.deb]
    SB --> D2[target/xremote-proxy_0.0.7_arm64.deb]
```

The builder stage:

```dockerfile
FROM docker.io/library/eclipse-temurin:${maven.compiler.target}-jdk-noble AS builder

# jpackage needs fakeroot to build a .deb
RUN apt-get update && apt-get install -y fakeroot && apt-get clean

WORKDIR /work

COPY /modules.txt /work/modules.txt
RUN /opt/java/openjdk/bin/jlink \
  --add-modules $(cat /work/modules.txt) \
  --strip-debug \
  --compress zip-0 \
  --no-header-files \
  --no-man-pages \
  --output /work/jlink-jre

COPY /target/${project.build.finalName}.jar /work/jpackage-input/
COPY /debian/${project.artifactId}.service /work/jpackage-input/
COPY LICENSE /work/
COPY /debian/postinst /work/jpackage-resources/
COPY /debian/prerm /work/jpackage-resources/
COPY /debian/postrm /work/jpackage-resources/

RUN /opt/java/openjdk/bin/jpackage \
  --type deb \
  --runtime-image /work/jlink-jre \
  --name "${project.name}" \
  --app-version "${project.version}" \
  --about-url "${project.url}" \
  # … the other options from the jpackage section above …
  --dest "/work/output"
```

There's no `--platform` on the `FROM` line, and that's on purpose: the platform comes from the command line. The
`${…}` placeholders are filled in by Maven, as you'll see in [the next section](#1-maven-resources-plugin-filter-the-dockerfile). That includes the JDK version of
the base image, which is the same `maven.compiler.target` the code is compiled for, so the bundled runtime can
never fall behind the compiler.

And the output stage:

```dockerfile
FROM scratch AS output
COPY --from=builder /work/output/ .
```

The `FROM scratch` stage is never meant to become an image you run. Together with `--output type=local`, it's how
you get files *out* of a build: Podman copies the contents of that final stage to `target/` on the host. The
AMD64 and ARM64 packages have different file names, so both runs land next to each other, and you end up with
`xremote-proxy_0.0.7_amd64.deb` and `xremote-proxy_0.0.7_arm64.deb` next to your jar.

{{< note >}}
The ARM64 run really does use an ARM64 `jlink` and `jpackage` under emulation, so the runtime and the native
launcher are built exactly as they would be on a Raspberry Pi. You're not depending on any cross-compilation
support in the JDK tools.
{{< /note >}}

## Wiring it into Maven

Of course, being a Java program, I want to use a Java build tool to package it all up. I don't want to remember a `podman` command line, so Maven runs it.
I use three plugins for this: `org.apache.maven.plugins:maven-resources-plugin`, `org.codehaus.mojo:exec-maven-plugin` and `org.codehaus.mojo:build-helper-maven-plugin`.

### 1. `maven-resources-plugin`: filter the Dockerfile
You may have noticed `${project.version}` and friends in the Dockerfile. The
`maven-resources-plugin` copies the Dockerfile into `target/` and fills in those values, so version numbers and
names have one source of truth: the POM.

```xml
<plugin>
	<groupId>org.apache.maven.plugins</groupId>
	<artifactId>maven-resources-plugin</artifactId>
	<executions>
		<execution>
			<id>filter-docker-file</id>
			<phase>generate-resources</phase>
			<goals>
				<goal>copy-resources</goal>
			</goals>
			<configuration>
				<outputDirectory>${project.build.directory}/</outputDirectory>
				<escapeString>\</escapeString>
				<resources>
					<resource>
						<directory>${project.basedir}</directory>
						<includes>
							<include>Dockerfile</include>
						</includes>
						<filtering>true</filtering>
					</resource>
				</resources>
			</configuration>
		</execution>
	</executions>
</plugin>
```

{{< caution >}}
Maven filtering replaces *every* `${…}` it recognises, including shell variables in your `RUN` lines if they happen to match a Maven property.
Set `<escapeString>\</escapeString>` on `maven-resources-plugin` and write `\${…}` to avoid this.
{{< /caution >}}

### 2. `exec-maven-plugin`: run Podman in the `package` phase
After the assembly plugin has built the fat jar and jdeps has written `modules.txt` we can run the `podman` command.
Since both the executions of `jdeps` and `podman` are in the same `exec-maven-plugin` and bound to the same phase, Maven runs them
in the order they appear in the POM: jdeps first, Podman second.

```xml
<plugin>
	<groupId>org.codehaus.mojo</groupId>
	<artifactId>exec-maven-plugin</artifactId>
	<executions>
		<!-- Execution of jdeps here - omitted for brevity -->

		<execution>
			<id>create-deb-packages</id>
			<phase>package</phase>
			<goals>
				<goal>exec</goal>
			</goals>
			<configuration>
				<!-- Requires: sudo apt install podman qemu-user-binfmt -->
				<executable>podman</executable>
				<arguments>
					<argument>build</argument>
					<argument>.</argument>
					<argument>--file</argument>
					<argument>${project.build.directory}/Dockerfile</argument>
					<argument>--platform</argument>
					<argument>linux/amd64,linux/arm64</argument>
					<argument>--output</argument>
					<argument>type=local,dest=${project.build.directory}/</argument>
				</arguments>
				<useMavenLogger>true</useMavenLogger>
			</configuration>
		</execution>
	</executions>
</plugin>
```

### 3. `build-helper-maven-plugin`: attach the packages as build artifacts
When the `.deb` files are built, I want to treat them like any other artifact.
In my release profile they get GPG-signed and uploaded to GitHub Releases along with the jar.
I add the `.deb` files (with classifiers `amd64` and `arm64`) to the build with the `build-helper-maven-plugin`.

```xml
<plugin>
	<groupId>org.codehaus.mojo</groupId>
	<artifactId>build-helper-maven-plugin</artifactId>
	<executions>
		<execution>
			<id>add-deb-packages-as-artifact</id>
			<phase>package</phase>
			<goals>
				<goal>attach-artifact</goal>
			</goals>
			<configuration>
				<artifacts>
					<artifact>
						<file>${project.build.directory}/${project.artifactId}_${project.version}_amd64.deb</file>
						<type>deb</type>
						<classifier>amd64</classifier>
					</artifact>
					<artifact>
						<file>${project.build.directory}/${project.artifactId}_${project.version}_arm64.deb</file>
						<type>deb</type>
						<classifier>arm64</classifier>
					</artifact>
				</artifacts>
			</configuration>
		</execution>
	</executions>
</plugin>
```

The result: `mvn package` builds the jar and both Debian packages, and `mvn release:prepare release:perform` ships
all three.

## Results, trade-offs and other architectures

We now have an installer for both AMD64 and ARM64!

| Artifact | Size |
|---|---|
| `xremote-proxy-0.0.7.jar` (fat jar) | 773 KB |
| `xremote-proxy_0.0.7_amd64.deb` | 14.7 MB |
| `xremote-proxy_0.0.7_arm64.deb` | 14.0 MB |

About 14 MB for something whose own code fits in well under a megabyte sounds like a lot, until you remember it
replaces "first install a JDK". The full JDK is many times bigger.

To be honest about the trade-offs:

- **Emulation is slow.**
  A complete `mvn clean package` with both packages takes about 1 minute 41 seconds on my laptop, and most of that is the ARM64 run.
  Running a `mvn clean package` for just AMD64 takes about 30 seconds total; running just for ARM64 takes about 1 minute 15 seconds!
  Of course, if you do not want the installers to be built during development you could use a profile. Or build with `mvn package -Dexec.skip`.
- **The build machine needs Podman and `qemu-user-binfmt`.**
  Without the binfmt registration the ARM64 run fails with a terse `exec format error`.
- **You ship a JRE, so you ship its security updates too.**
  A jlinked runtime doesn't update itself with `apt upgrade`.
  When a JDK update comes out, you need a new release. Use an LTS base image and rebuild regularly.

### Want more platforms?
This trick applies to other architectures as well!
Since the Eclipse Temurin base image is also built for `ppc64le`, `s390x` and `riscv64`, we can use those targets to create installers for those architectures as well.
Just supply the correct arguments for `--platform` in the `exec-maven-plugin` and you're set.
And if you want to build for all platforms, replace `--platform XYZ` with `--all-platforms`.

## Conclusion

jlink and jpackage turn "here's a jar, good luck" into "here's a package, `apt install` it". That's just as useful
for a small headless service on a Raspberry Pi as for a desktop app. jpackage can't target another architecture, and
that turns out to be a solvable problem: run the real ARM64 JDK under QEMU, let one `podman build` run the same
Dockerfile for both platforms, and let Maven take care of the rest.

All the code is in the [xremote-proxy repository on GitHub](https://github.com/Jurrie/xremote-proxy): look at the
`Dockerfile`, the `debian/` folder, and the `exec-maven-plugin` section of the `pom.xml`.
