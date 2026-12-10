---
title: "The TornadoVM AI Connector: TornadoVM Docs and Examples Inside Claude, ChatGPT and Grok"
date: "2026-12-29"
description: "A free, read-only MCP server that gives Claude, ChatGPT, Grok and coding agents the TornadoVM docs and examples, so they write GPU Java with the real API."
authors:
  - "thanos-stratikopoulos"
image: "tornadovm-ai-connector.jpg"
categories:
  - "TornadoVM"
  - "AI"
  - "Tools"
related_posts:
  - "getting-started-with-tornadovm-8-2-0-sdkman-maven-jbang"
  - "the-tornadovm-programming-model-explained"
  - "getting-started-with-tornadovm-2-0"
  - "fast-start-up-for-gpu-java-tornadovm-leyden-graalvm-native-image"
canonical: "https://www.tornadovm.org/blogs/tornadovm-ai-connector-docs-and-examples-inside-claude-chatgpt-grok"
---

**The TornadoVM AI connector gives your AI assistant the TornadoVM documentation, API reference and runnable examples, so it ports your Java code to the GPU with the real TornadoVM API instead of a guess.** It is a free, read-only MCP server at `https://mcp.tornadovm.org/mcp`, and it works with Claude, ChatGPT, Grok and coding agents such as Claude Code.

Ask an assistant how to run a Java method on a GPU with TornadoVM, and without help it answers from whatever it saw in training: often an older release, an API that has since changed, or a plausible method that never existed. The connector lets the assistant look the answer up in the current release instead.

{{< gallery cols="1" caption="Adding the TornadoVM connector to Claude, ChatGPT and Grok" >}}
tornadovm-ai-connector-walkthrough.webp | | Animated walkthrough of adding the connector to Claude, ChatGPT and Grok, with each app's steps beside a mock of its settings
{{< /gallery >}}

## What the connector is

The connector is an [MCP](https://modelcontextprotocol.io/) (Model Context Protocol) server: a standard way for an AI app to call outside tools. Once you add it, the assistant decides when to use it, much as it decides when to search the web.

Behind it is an index of the TornadoVM 8.2.0 release and the TornadoVM benchmark suite, 2,919 documents in all:

| What | How many |
|---|---:|
| Runnable examples | 69 |
| Java → TornadoVM porting pairs: the same computation as plain Java and as TornadoVM | 23 |
| Library-task programs (cuBLAS, cuDNN, cuFFT, MLX, CLBlast and others) | 22 |
| API reference entries | 348 |
| Documentation sections | 270 |
| Unit tests, as usage examples | 2,130 |
| Release notes | 51 |
| Benchmark suite documentation | 6 |

Every result carries a link to its source on GitHub or Read the Docs, so you can check what the assistant read. The index is rebuilt from the release tag for each new TornadoVM version.

## Seven read-only tools

- `search`: ranked results across all of the above, filtered by API, library or feature.
- `fetch`: the full text of a result, with its source URL.
- `find_examples`: runnable code for one programming style: Loop Parallel (`@Parallel`, `@Reduce`), `KernelContext`, `TileContext` or a library task.
- `get_example`: an example's source, the command that runs it, and the APIs and features it uses.
- `get_porting_pair`: the same computation as sequential Java and as TornadoVM, with validation.
- `get_execution_api`: one part of the host API, such as task graphs, transfer modes, execution plans, grid schedulers, devices, CUDA graphs or profiling.
- `get_install`: install commands for an operating system and backend, and how to check the install.

## An example

We added the connector to Claude on a Free account and asked: *"How do I install TornadoVM 8.2.0 for Metal on macOS?"* Claude called `get_install` and answered from it: the Metal SDK is for Apple Silicon Macs, it runs on JDK 21 only because it is built with `--enable-preview`, and the quickest route is SDKMAN!:

```bash
sdk install tornadovm 8.2.0-jdk21-metal
tornado --devices
```

It also gave the manual download and the Maven coordinates, each matching the install guide for that release.

## Add it to your assistant

You need your own Claude, ChatGPT or Grok account. The connector itself needs no sign-up and no API key. The [TornadoVM AI connector page](https://www.tornadovm.org/ai-connector) has a walkthrough for each app; in short:

- **Claude** (every plan; the Free plan allows one custom connector): open **Plugins**, click **Add** → **Add custom connector**, paste the URL and click **Continue**, then **Add**. The first time Claude calls a tool, it asks you to allow it. On Team and Enterprise plans, an owner adds the connector for the organization first, and members then connect to it.
- **ChatGPT** (Business, Enterprise and Edu workspaces): open **Plugins**, click **+** → **Add custom MCP server**, enter the name and URL with no authentication, and create it as a plugin. On Business, only admins and owners can create it; on Enterprise and Edu, admins and owners can, and so can members an admin has given permission. If you can't, ask an admin to add it for the workspace. In a chat, type **@** and pick TornadoVM.
- **Grok**: go to **grok.com/connectors**, click **New Connector** → **Custom**, and add the URL. On Business and Enterprise plans an admin adds connectors.

Coding agents that run on your machine can then build and run the code they write against your own TornadoVM install. For Claude Code:

```bash
claude mcp add --transport http tornadovm https://mcp.tornadovm.org/mcp
```

For Cursor, VS Code and other clients that read an `mcpServers` file:

```json
{
  "mcpServers": {
    "tornadovm": { "url": "https://mcp.tornadovm.org/mcp" }
  }
}
```

## What the connector sees

Only the arguments of each tool call, such as a search query or an example name. The assistant writes those arguments, so they can include text from your conversation or a snippet of your code. The rest of the conversation and your files are not sent. It does not store queries, and it has no sign-in, cookies or tracking. It only returns text; it never runs code on your machine.

## Open source

The indexer and the server are on [GitHub](https://github.com/beehive-lab/tornadovm-mcp). If your assistant gets something wrong even with the connector, tell us in the [tornadovm-mcp issues](https://github.com/beehive-lab/tornadovm-mcp/issues): a missing example or an unclear page in the docs is usually the cause, and fixing it helps every assistant that uses the connector.

*Claude, ChatGPT and Grok are trademarks of Anthropic, OpenAI and xAI. TornadoVM is not affiliated with or endorsed by them.*
