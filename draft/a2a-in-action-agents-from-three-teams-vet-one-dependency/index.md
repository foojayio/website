---
title: "A2A in Action: Agents from Three Teams Vet One Dependency"
description: "An introduction to the Agent2Agent (A2A) protocol through a demo where security and legal team agents decide together whether a dependency may be added."
canonical: "https://hakdogan.medium.com/a2a-in-action-agents-from-three-teams-vet-one-dependency-7dccdce73484"
authors: ["huseyin-akdogan"]
image: "a2a-in-action-cover.jpg"
categories:
  - "AI"
  - "Java"
related_posts:
  - "lets-talk-about-mcp"
  - "spring-ai-langchain4j-three-stacks-one-test"
  - "best-practices-for-working-with-ai-agents-subagents-skills-and-mcp"
  - "not-a-lucid-web3-dream-anymore-x402-erc-8004-a2a-and-the-next-wave-of-ai-commerce"
---

_This article was first published on [my Medium blog](https://hakdogan.medium.com/a2a-in-action-agents-from-three-teams-vet-one-dependency-7dccdce73484)._

AI-assisted coding started with tools like GitHub Copilot, which completed the line you were typing, and
chat assistants like ChatGPT, which you could ask about your code. They became far more useful once
models could call tools: read a file, run the tests, query the issue tracker. At first every tool
integration was custom, until the **Model Context Protocol (MCP)**, introduced by Anthropic in
[November 2024][mcp], gave agents a standard way to reach tools and data.

The next gap soon became visible. More and more, what an agent needs is not a tool but another agent: one
built by another team or vendor, with its own rules, that may ask a question back. Each such
collaboration was again a custom integration.

Several protocols have been proposed to close this gap. Examples include IBM's
[Agent Communication Protocol (ACP)][acp], the community-driven [Agent Network Protocol (ANP)][anp],
which targets agents with decentralized identities on the open internet, and Google's
[Agent2Agent (A2A)][a2a] protocol. Of these, A2A has become the most widely adopted. One important reason
is governance: Google introduced A2A in April 2025 and donated it to the [Linux Foundation][lf] two
months later, so no single vendor controls the protocol. IBM went as far as
[merging ACP into A2A][acp-merge] instead of maintaining a competing standard. Another reason is
familiarity: A2A is built on HTTP, JSON-RPC and Server-Sent Events, technologies developers already know,
and it has official SDKs for Python, Java, JavaScript, Go and .NET.

[mcp]: https://www.anthropic.com/news/model-context-protocol
[acp]: https://www.ibm.com/think/topics/agent-communication-protocol
[anp]: https://www.agent-network-protocol.com/
[a2a]: https://a2a-protocol.org/latest/
[lf]: https://linuxfoundation.org/press/linux-foundation-launches-the-agent2agent-protocol-project-to-enable-secure-intelligent-communication-between-ai-agents
[acp-merge]: https://lfaidata.foundation/communityblog/2025/08/29/acp-joins-forces-with-a2a-under-the-linux-foundations-lf-ai-data/

This article introduces A2A through a concrete example. Instead of a "hello world" agent, I will build a
small system in which agents owned by three different teams answer, together, a question that comes up
routinely in software development: *"Can I add this dependency to my project?"* The complete code is
[on GitHub][repo], and you can run it with Docker Compose and a local Ollama.

[repo]: https://github.com/hakdogan/a2a-in-action

## What is A2A?

A2A is an open protocol that lets independent AI agents discover each other, delegate work, follow its
progress, exchange questions and answers, and receive results, without exposing how they work inside.
It does not care which framework, language or model an agent uses. If two agents speak A2A, they can
work together.

### The problem

Getting agents built by different teams or vendors to work together raises the same questions every time.

The first is discovery. Before an agent can ask another agent for help, it has to know that the other
agent exists, where to reach it and what it is able to do. Without a common way to describe this, the
knowledge ends up hard-coded in the caller, and every change on the other side breaks it.

The second is long-running work. Asking an agent is not like calling a function that returns in
milliseconds. A task can take seconds or minutes, and the caller should be able to see progress instead
of waiting blindly or polling an endpoint that someone invented for the occasion.

The third is conversation. An agent often cannot finish a task with the information it was given. It
needs to pause, ask its caller a question and continue with the answer, without losing the work it has
already done. Ordinary request and response APIs have no natural place for this.

The fourth is opacity. Teams do not want to expose their prompts, tools, policies or data to every agent
that calls them. The caller should receive a result and the reasoning behind it, not the internals that
produced it.

The last is heterogeneity. One agent is a Python service, another is a Spring application, and a third is
a commercial product. They share no code, no framework and no runtime. The only thing they have in common
is the network.

Without a standard, each pair of agents handles these questions in its own way, and the number of
integrations grows with every new agent. A2A answers them once, for everyone.

### How A2A answers them

A2A does this with a small set of concepts.

#### Agent Card

An Agent Card is a JSON document that an agent publishes at `/.well-known/agent-card.json`. It says who
the agent is, who runs it, which skills it offers, where to reach it and what it supports, for example
streaming. The card is the agent's public contract: a caller reads it instead of hard-coding what it
knows about the agent. This addresses **discovery**. Because the card describes skills rather than
implementation, it also keeps the agent **opaque**.

#### Task

A task is a unit of work that an agent does for a client. It has an id, a context id and a state that
moves through a lifecycle: `submitted → working → completed`, or `failed`, `rejected` and `canceled`.
Because the task outlives a single request, the client can follow it while it runs, which addresses
**long-running work**. Two states pause the task until the client responds: `input-required` and
`auth-required`. The agent asks its question, the client answers with the same task id, and the agent
continues where it left off. This addresses **conversation**.

#### Message and Parts

Clients and agents talk by exchanging messages, and every message is made of parts. A part carries text,
structured JSON data or a file, sent inline or by URL; the SDKs model these as `TextPart`, `DataPart` and
`FilePart`. The same message can carry a sentence for a human and data for a program. Because the format
does not depend on any language or framework, this addresses **heterogeneity**.

#### Artifact

An artifact is the result of a task, and it is made of parts as well. It carries what the caller asked
for, the decision and the reasoning behind it, while the prompts, tools and policies that produced them
stay inside. This addresses **opacity**.

#### Transport

A2A runs over HTTP with JSON-RPC, and it also defines gRPC and HTTP+JSON bindings. Any language that can
speak HTTP can implement an agent or a client, which addresses **heterogeneity**. Streaming uses
Server-Sent Events, so the client receives status updates while the task runs instead of polling.
Together with tasks, this addresses **long-running work**.

### Isn't MCP enough?

MCP is an open protocol that connects LLM applications to external data sources and tools. A server
exposes tools, each described by a name and a schema for its arguments, and the model in the host
application decides when to call them. A reader who knows MCP may ask why another team's agent cannot
simply be one more MCP server.

Technically it could. The current [MCP specification][mcp-spec] already covers much of the same ground.
The difference is in who decides. In MCP, the server is a capability of the host: the host's model plans
the work, picks the tool, fills in its arguments and interprets the result. To use another team's work
this way, the caller has to understand that team's domain well enough to drive its tools. In A2A, the
caller hands over a goal instead. It says what it needs, and the other agent decides how to get there
with its own model, tools and rules. Each decision stays with the team that owns it: that team can change
how it decides without breaking its callers, and the callers need no knowledge of its domain. Agent
Cards, tasks and artifacts are built around this kind of delegation.

The two protocols work at different levels, so they are complementary: MCP connects an agent to its
tools, and A2A connects agents to each other. A security team's agent, for example, could use MCP
internally to reach a vulnerability database, while it talks to other teams over A2A.

[mcp-spec]: https://modelcontextprotocol.io/specification/2026-07-28

## The scenario

Adding a dependency has side effects that are easy to miss at first glance. It brings in code the team
has most likely never read, often together with transitive dependencies nobody chose. Any of it may have
known vulnerabilities, and its license may come with obligations that depend on how the product is
shipped. The security and legal teams each have their own rules for these questions.

I designed the scenario around this situation to show A2A at work. A developer asks an assistant whether
a library they need can be added to their project. To give the right answer, the assistant passes the
question to two agents, one owned by the security team and the other by the legal team, and combines
their answers into a single decision.

The agents are built by different teams, in different languages or frameworks, on different release
cycles. The scenario touches every problem listed above: the developer's assistant has to **discover**
the right agents, wait for a scan that can be **long-running**, relay a possible **question** from the
legal team's agent, and combine decisions made by rules it is not allowed to see.

![The three agents, with the team that owns each one, its stack, and what it decides.](agents.png)

A developer asks the **Dev Assistant** from a terminal. The Dev Assistant knows nothing about security or
licenses. What it knows is where to find agents that can answer such questions. It reads their cards and,
with the help of an LLM, decides which of them to ask, while every one of them must still approve. It
asks the chosen agents in parallel and combines their answers. The strictest decision wins: one
`REJECTED` rejects the artifact.

The **Security Agent** resolves the dependency tree with [deps.dev](https://deps.dev), looks up every
package in [OSV.dev](https://osv.dev), and checks CISA's
[Known Exploited Vulnerabilities catalog](https://www.cisa.gov/known-exploited-vulnerabilities-catalog),
all through their public APIs.

The **License Agent** reads the license from deps.dev and applies the legal team's rules from its own
policy file. Some licenses, such as LGPL, depend on whether the software is distributed to customers, so
for those the agent *asks*.

Two design choices are worth stating up front:

1. **Policies decide, LLMs explain.** Every decision in this system is deterministic and comes from a
   policy file. LLMs are used for routing and for prose. An approval should not depend on a model's mood.
2. **Not every agent needs an LLM.** An A2A agent is anything that speaks the protocol. The License Agent
   is plain rule-based Java, and nobody calling it can tell.

To expand on the second point a little: A2A defines how agents talk, not how they think. The License
Agent has no model at all: it is plain Java that looks the license up in a policy file. It still
publishes an Agent Card, accepts tasks and asks follow-up questions, so to the Dev Assistant it looks
exactly like the Security Agent, which does use an LLM.

## Implementation: the demo project

The repository contains one directory per agent, a generic A2A command-line client and a Compose file
that starts everything. Ollama runs on the host and serves `qwen3:8b` to the two agents that use an LLM.

```text
a2a-in-action/
├── dev-assistant/    Quarkus: A2A server for the CLI, A2A client of the other agents
├── security-agent/   Python: OSV.dev scan, streaming, security-policy.yaml
├── license-agent/    Spring Boot: rule-based, input-required, license-policy.yml
├── a2a-cli/          Generic A2A client; knows nothing about dependencies
└── compose.yaml
```

To run it:

```bash
ollama pull qwen3:8b
docker compose up --build -d
docker compose run --rm cli "Can I add org.apache.logging.log4j:log4j-core:2.14.1?"
```

The last command prints output similar to the following:

```text
Connected to Dev Assistant (Developer Experience Team)

  … Discovering agents
  … Asking Security Agent and License Agent about org.apache.logging.log4j:log4j-core:2.14.1
  … [Security Agent] Resolving dependencies of org.apache.logging.log4j:log4j-core:2.14.1
  … [Security Agent] Scanned 1/3: org.apache.logging.log4j:log4j-core:2.14.1
  … [Security Agent] Scanned 2/3: org.apache.logging.log4j:log4j-api:2.14.1
  … [Security Agent] Scanned 3/3: org.osgi:org.osgi.core:4.3.1

org.apache.logging.log4j:log4j-core:2.14.1  →  REJECTED
  Security Agent  REJECTED
  License Agent   APPROVED

The Security Agent rejected the artifact due to critical vulnerabilities CVE-2021-45046 and
CVE-2021-44228, which allow remote code injection. The License Agent approved it as it is licensed
under Apache-2.0. Suggested upgrade: 2.25.4 or later. The overall decision is to reject the artifact.
```

As you can see in the output above, the Security Agent reported its progress while it scanned the
artifact and its transitive dependencies. It rejected the version because of Log4Shell (CVE-2021-44228)
and a related vulnerability, while the License Agent approved the Apache-2.0 license. The Dev Assistant
applied the strictest decision, so the overall answer was `REJECTED`, with a suggested upgrade. Keep in
mind that your output may differ slightly: the summary is written by an LLM, and the suggested version
follows the current OSV data.

The CLI has no special knowledge of this system. It reads the Dev Assistant's card, sends the question as
an A2A message and prints what streams back, so any A2A client can take its place. The [A2A
Inspector][a2a-inspector], a browser-based tool from the A2A project, is one example: point it at
`http://localhost:8000` to see the Dev Assistant's card, check it against the specification and send it
messages directly.

[a2a-inspector]: https://github.com/a2aproject/a2a-inspector

The end-to-end architecture looks like this:

![The CLI talks A2A to the Dev Assistant, which talks A2A to the Security Agent and the License Agent. Each agent keeps its own policy file and calls public data sources over plain HTTPS.](architecture.png)

The rest of this section follows one request through the system, one A2A concept at a time.

### Step 1: Publishing an Agent Card

Every agent starts by describing itself. In the Dev Assistant, a CDI producer builds the card with the
a2a-java SDK:

```java
@Produces
@PublicAgentCard
AgentCard agentCard() {
    return AgentCard.builder()
            .name("Dev Assistant")
            .description("""
                    Answers "can I add this dependency?" by asking the agents of the teams \
                    that own the relevant policies, and combining their decisions.""")
            .provider(new AgentProvider("Developer Experience Team", publicUrl))
            .version("1.0.0")
            .supportedInterfaces(List.of(new AgentInterface("JSONRPC", publicUrl)))
            .capabilities(AgentCapabilities.builder().streaming(true).pushNotifications(false).build())
            .defaultInputModes(List.of("text/plain"))
            .defaultOutputModes(List.of("application/json", "text/plain"))
            .skills(List.of(AgentSkill.builder()
                    .id("check-dependency")
                    .name("Check a new dependency")
                    .description("""
                            Decides whether a Maven artifact may be added to a project, consulting \
                            every team agent whose policy applies.""")
                    .tags(List.of("dependency", "maven", "approval"))
                    .examples(List.of("Can I add org.apache.logging.log4j:log4j-core:2.14.1?"))
                    .build()))
            .build();
}
```

The Security Agent declares the same kind of card in Python, and the License Agent in Spring. Whatever
the code behind it, every card is served as JSON at the same well-known path. Here is the License
Agent's card, trimmed:

```json
{
  "name": "License Agent",
  "description": "Legal team's agent. Decides whether the license of a Maven artifact complies with company policy.",
  "provider": { "organization": "Legal Team", "url": "http://license-agent:8002" },
  "version": "1.0.0",
  "capabilities": { "streaming": false, "pushNotifications": false },
  "skills": [
    {
      "id": "assess-artifact-license",
      "name": "Assess artifact license",
      "tags": ["license", "legal", "compliance", "maven", "dependency"],
      "examples": ["org.mariadb.jdbc:mariadb-java-client:3.5.1"]
    }
  ],
  "supportedInterfaces": [
    { "protocolBinding": "JSONRPC", "url": "http://license-agent:8002/", "protocolVersion": "1.0" }
  ]
}
```

Compare `streaming: true` on the Dev Assistant's card with `streaming: false` here. Clients read this
field and adapt: the Dev Assistant streams its requests to the Security Agent and sends plain requests
to the License Agent.

### Step 2: Discovery instead of integration

The only thing the Dev Assistant is configured with is a list of card URLs:

```yaml
REMOTE_AGENTS: http://security-agent:8001,http://license-agent:8002
```

On every request it fetches those cards and hands their descriptions and skills to an LLM, which returns
the Maven coordinate and the agents to ask:

```java
@RegisterAiService
interface Planner {

    record Plan(String coordinate, List<String> agents) {}

    @SystemMessage("""
            You route dependency approval requests to agents owned by other teams.
            Extract the Maven coordinate (groupId:artifactId:version) the developer asks about.
            Then choose every agent from the list whose skills are needed to decide whether
            the artifact may be added to a project. Use the agent names exactly as listed.
            """)
    @UserMessage("""
            Available agents:
            {agents}

            Developer request:
            {request}
            """)
    Plan plan(String request, String agents);
}
```

The Dev Assistant contains no dependency, class or code specific to the security or license agents. If
the security team renames its skill, adds a new one or rewrites the whole agent in Go, the Dev Assistant
keeps working as long as the card still describes what the agent does.

Choosing the agents is itself a decision, though, and here an LLM makes it. Its choice decides whom to
ask, but it cannot remove anyone from the approval: every configured agent is a required approver, and
one that the LLM does not pick, or whose card cannot be fetched, counts as `CONDITIONAL`. A wrong choice
can cost a manual check, never an approval.

Two caveats apply. The list of card URLs is still configuration: A2A does not define a registry, and
larger setups keep their cards in a catalog. And a card is input from another team: its descriptions go
straight into the planner's prompt, where a carelessly or maliciously written one can steer the model
like an instruction. In this demo, such a card can make the planner skip an approver, which the rule
above turns into `CONDITIONAL`, but it cannot bring in an artifact the developer did not mention: when the
request contains a full coordinate, the Dev Assistant uses it as written, and otherwise it accepts the
planner's coordinate only if every part of it is a word the developer typed. That still leaves one
opening: in a free-text request that names two versions, the card can steer the planner to the other one.
The safest request is therefore a full coordinate.

### Step 3: Delegating, and streaming progress back

The Dev Assistant is an A2A **server** for the developer's CLI and an A2A **client** of the other two
agents. It sends each agent a message with two parts: a `DataPart` with the coordinate, for machines, and
a `TextPart`, for anyone reading the logs.

```java
var message = Message.builder()
        .role(Message.Role.ROLE_USER)
        .parts(new DataPart(Map.of("coordinate", coordinate)), new TextPart("Assess " + coordinate))
        .build();
```

Scanning a dependency tree takes a while, so the Security Agent streams its progress. In Python, with
the a2a-sdk's `TaskUpdater`:

```python
await updater.start_work(_text(updater, f"Resolving dependencies of {coordinate}"))
...
async def progress(done: int, total: int, package: str) -> None:
    await updater.update_status(
        TaskState.TASK_STATE_WORKING, _text(updater, f"Scanned {done}/{total}: {package}")
    )
```

The Dev Assistant forwards each of those updates into **its own** task, so the developer sees progress
from an agent they never talk to directly:

```text
  … Discovering agents
  … Asking Security Agent and License Agent about org.mariadb.jdbc:mariadb-java-client:3.5.1
  … [Security Agent] Resolving dependencies of org.mariadb.jdbc:mariadb-java-client:3.5.1
  … [Security Agent] Scanned 1/11: org.mariadb.jdbc:mariadb-java-client:3.5.1
  …
  … [Security Agent] Scanned 11/11: org.slf4j:slf4j-api:2.0.7
```

The License Agent does not stream (spring-ai-a2a 0.4 does not support it yet), and its card says so.
The client SDK falls back to a blocking call by itself. Nothing else changes.

### Step 4: When an agent needs to ask: `input-required`

MariaDB's JDBC driver is licensed under LGPL-2.1-or-later. Whether the legal team allows it depends on
how the developer's software is shipped: to customers, or only as an internal service. The License Agent
cannot know that, because all it receives is a Maven coordinate. A plain REST API would return an error
or a special status code. In A2A, the task simply pauses and asks:

```java
emitter.requiresInput(text(emitter, """
        %s is licensed under %s. Is the software that will use it distributed to customers \
        (shipped as a product or installed on their machines), or is it an internal service only? \
        Answer "distributed" or "internal".""".formatted(question.coordinate(), question.license())));
```

The License Agent's task is now `input-required`. But the developer is not talking to the License Agent.
So the Dev Assistant does the same thing one level up: it puts its **own** task into `input-required`,
with the remote agent's question, and remembers which remote task it belongs to.

```java
pending.put(taskId, check);
var question = check.questions().getFirst();
emitter.requiresInput(text(emitter, "[%s] %s".formatted(question.agent().name(), question.text())));
```

The developer answers in the CLI. That answer arrives at the Dev Assistant as a new message for the same
task id. The Dev Assistant then continues the License Agent's **original** task by sending the answer with
the remote task id and context id, instead of starting a new task:

```java
var message = A2A.createUserTextMessage(answer, question.contextId(), question.taskId());
var reply = send(question.agent(), message, emitter);
```

From the terminal it looks like this:

```text
? [License Agent] org.mariadb.jdbc:mariadb-java-client:3.5.1 is licensed under LGPL-2.1-or-later. Is the
software that will use it distributed to customers (shipped as a product or installed on their machines),
or is it an internal service only? Answer "distributed" or "internal".
> distributed
  … Passing your answer to License Agent

org.mariadb.jdbc:mariadb-java-client:3.5.1  →  CONDITIONAL
  Security Agent  CONDITIONAL
  License Agent   CONDITIONAL
```

Answer `internal` instead and the License Agent approves the license. The overall decision stays
`CONDITIONAL`, though, because the Security Agent found vulnerabilities and suggests an upgrade. Notice
who carried the question: the Dev Assistant passed it to the developer and the answer back without
understanding either. The CLI never connects to the License Agent; it only talks to the Dev Assistant. To
the CLI, the Dev Assistant is just another agent, and whatever agents stand behind it can change without
the CLI noticing.

Of everything A2A standardizes, this is the hardest to add to ordinary request-response APIs after the
fact. A task that can stop, ask a question and resume with its state intact needs a task id, a waiting
state, a way to deliver the question and a way to route the answer back. With plain APIs, every team
would invent its own version, and the Dev Assistant would need glue code for each one.

### Step 5: Results as artifacts

Each agent returns its decision as an artifact with two parts: structured data for the caller and text
for people. The Dev Assistant reads only the `DataPart`, so the prose can change freely:

```java
static Optional<Map<?, ?>> dataOf(Task task) {
    return Stream.ofNullable(task.artifacts())
            .flatMap(List::stream)
            .flatMap(artifact -> artifact.parts().stream())
            .filter(DataPart.class::isInstance)
            .map(DataPart.class::cast)
            .map(DataPart::data)
            .filter(Map.class::isInstance)
            .<Map<?, ?>>map(Map.class::cast)
            .filter(data -> data.containsKey("decision"))
            .findFirst();
}
```

The overall decision is the strictest one, which falls out of the enum order:

```java
/// Declared from best to worst, so the overall decision is the maximum.
enum Decision { APPROVED, CONDITIONAL, REJECTED }
```

An agent that fails or returns no decision counts as `CONDITIONAL`: a missing answer must never turn into
an approval.

The `decision`, `reason` and `suggestion` fields are this demo's convention, not part of A2A: the
protocol standardizes the envelope, not the business payload.

### Step 6: Changing a policy without telling anyone

Each team's rules live in a file only its own agent reads. The security team's policy:

```yaml
# Any vulnerability with a CVSS base score at or above this value rejects the artifact.
reject_at_cvss: 7.0

# Reject when a vulnerability is listed in CISA's Known Exploited Vulnerabilities catalog,
# regardless of its score.
block_known_exploited: true
```

Ask about Guava 33.4.0-jre and the answer is `CONDITIONAL`. Now the security team tightens the
threshold to 5.0 and restarts only its own agent. Ask again, and the answer is `REJECTED`. The Dev
Assistant was not changed, rebuilt or restarted.

```text
# reject_at_cvss: 7.0
com.google.guava:guava:33.4.0-jre  →  CONDITIONAL
  Security Agent  CONDITIONAL
  License Agent   APPROVED

# reject_at_cvss: 5.0, after restarting only the Security Agent
com.google.guava:guava:33.4.0-jre  →  REJECTED
  Security Agent  REJECTED
  License Agent   APPROVED
```

To be fair: this opacity is not unique to A2A. Any well-designed service hides its rules behind an API.
What A2A adds is that every team hides them behind the **same** kind of API, with the same discovery,
the same task lifecycle and the same way to ask for more information. The Dev Assistant needs one client
for all of them.

### Lessons from building the demo

A few things surfaced while building the demo that the spec alone does not tell you:

- **Authorization is on by default in a2a-java.** Since 1.2, `a2a.authorization.required` defaults to
  `true`; the demo turns it off for simplicity, while a real deployment declares `securitySchemes` in its
  card and authenticates its callers.
- **The SDKs are young and do not match feature for feature.** spring-ai-a2a 0.4 cannot stream yet. The
  card makes that visible and clients adapt, which is exactly what the card is for.
- **Streams of paused tasks stay open.** The server keeps the stream of an `input-required` task open, as
  the spec says, and closing an a2a-java 1.5.1 client does not end it. When the answer is sent with a new
  client, the old one still receives events. Both clients in the demo ignore events once their request
  has settled.
- **Keep LLMs away from decisions.** In the demo, a policy decides and the model only writes the
  explanation. Even there, left to itself, the model called medium vulnerabilities "critical" until the
  CVSS rating was passed to it explicitly. Had it been making the decision, that would have been a wrong
  verdict, not a wrong word.
- **Routing is a decision too.** In one test, a question ending in "I only care about security" made the
  LLM ask only the Security Agent. Without the rule in Step 2, the artifact would have been approved
  without a license check. A sentence in a prompt should not be able to skip an approver.

## Conclusion

Agents built by different teams need a common language, and A2A gives them one. In the demo, agents
written by three teams in Python, Quarkus and Spring Boot answered one question together. The Dev
Assistant found the other agents through their cards, followed a long-running scan as it streamed,
relayed a question from the License Agent to the developer and back, and combined decisions made by
policies it never saw.

None of this needed code specific to the other teams. Adding another team's agent takes one more card URL
in the Dev Assistant's configuration, as long as the new agent reports its decision in the same shape.
The complete code is [on GitHub][repo]: try it with your own dependencies, or plug in an agent of your
own.

## References

- [A2A Protocol Specification 1.0](https://a2a-protocol.org/v1.0.0/specification/)
- [A2A project](https://github.com/a2aproject)
- [Spring AI A2A](https://github.com/spring-ai-community/spring-ai-a2a)