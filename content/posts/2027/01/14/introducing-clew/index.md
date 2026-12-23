---
title: "Meet Clew: A Spring Boot Framework for MCP Servers That Survive a Crash"
date: "2027-01-14"
description: "Turn Spring beans into tools for AI agents, ask the user questions mid-call, and run long tasks that another server can finish if one dies."
authors:
  - "james-carman"
image: "clew-hero.jpg"
categories:
  - "Spring"
  - "AI"
  - "Library"
related_posts:
  - "understanding-mcp-through-raw-stdio-communication"
  - "how-we-built-a-java-ai-agent-by-connecting-the-dots-the-ecosystem-already-had"
  - "local-ai-with-spring-building-privacy-first-agents-using-ollama"
---

If you have a Spring Boot application, you already have most of what an AI agent needs: services
that look things up, place orders and set up customers. The
[Model Context Protocol](https://modelcontextprotocol.io) (MCP) is how agents such as Claude call
that code. What's missing is the layer in between, and I've been building one.

[Clew](https://github.com/jwcarman/clew) is an open-source (Apache 2.0) Spring Boot framework for
writing MCP servers. You annotate a method on a bean, and it becomes a tool an agent can call. The
part I care about most is what happens when things go wrong: a tool can record its work as it
goes, so if a server dies halfway through a job, another one picks it up where it stopped.

This article is a tour, using a small coffee roaster as the example.

{{< note >}}
Clew is at 0.x, so its API may still change before 1.0. It needs Java 25 and Spring Boot 4, and it
speaks MCP 2026-07-28 and nothing older, so your client must speak that version too. Claude Code
and MCP Inspector both do.
{{< /note >}}

## Setup

Import the BOM and add one starter:

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>org.jwcarman.clew</groupId>
      <artifactId>clew-bom</artifactId>
      <version>0.5.0</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>

<dependencies>
  <dependency>
    <groupId>org.jwcarman.clew</groupId>
    <artifactId>clew-streamable-http-spring-boot-starter</artifactId>
  </dependency>
  <dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-validation</artifactId>
  </dependency>
</dependencies>
```

That serves MCP over HTTP at `/mcp`. If you'd rather have the client launch your server as a
subprocess, use `clew-stdio-spring-boot-starter` instead. Your handlers stay the same.

## Your first tool

A tool is a public method on a Spring bean:

```java
public record Coffee(String id, String name, Roast roast, BigDecimal price) {}

@Component
public class CoffeeTools {

  private final Catalog catalog;

  public CoffeeTools(Catalog catalog) {
    this.catalog = catalog;
  }

  @ClewTool(description = "Finds coffees by roast", readOnly = Hint.TRUE)
  public List<Coffee> findCoffees(
      @Schema(description = "How dark the roast is") Roast roast,
      @Schema(description = "The most to pay for a bag, in dollars")
          @Positive Optional<BigDecimal> maxPrice) {
    return catalog.find(roast, maxPrice);
  }
}
```

An agent sees a tool named `find_coffees`. Clew generates its input schema from the signature:

- `Roast` is an enum, so its constants are the only values allowed.
- `maxPrice` is optional because its type is `Optional`. The Java type alone decides that.
- `@Positive` goes into the schema, and a call with a negative price is refused before your method
  runs.

The returned records are sent as structured data, with an output schema to match.

An agent chooses tools by reading their descriptions, so Clew requires them. Leave one out and the
application won't start, and the error names the parameter to fix. I'd rather hear about it then
than wonder later why the agent keeps ignoring a tool.

## Asking the user a question

Agents shouldn't guess how many bags of coffee you want. A tool can stop and ask, using a record as
the form:

```java
public record OrderForm(
    @Schema(title = "Bags") @Min(1) @Max(12) int bags) {}

@ClewTool(description = "Orders a coffee, after asking the user how much they want")
public String orderCoffee(
    @Schema(description = "A coffee id from find_coffees") String coffeeId,
    ClewToolContext ctx) {

  Coffee coffee = ctx.step("look-up", Coffee.class, () -> catalog.get(coffeeId));

  OrderForm form = ctx.elicit("order",
      "How much %s would you like?".formatted(coffee.name()), OrderForm.class).orElseThrow();

  String orderId = ctx.stepWithKey("place-order", String.class,
      key -> orders.placeOrder(coffee, form.bags(), key.value()));

  return "Order %s: %d bags of %s".formatted(orderId, form.bags(), coffee.name());
}
```

It reads like a blocking call, but no thread waits for the user. When the tool asks its question,
the request ends. The client gets the form, along with an encrypted token that records the steps
finished so far. When the user answers, the client sends the token back, and the method runs again
from the top. Finished steps return their recorded results instead of running again, so the method
arrives back at the question, this time with an answer.

The server keeps no session, so the answer can go to a different server from the one that asked. To
allow that, give every server the same `clew.encryption.active-key`.

## Surviving a crash

Now for something riskier. Setting up a wholesale customer takes a while, and one of the steps
charges a card:

```java
@ClewTask
@ClewTool(description = "Sets up a new wholesale customer")
public String onboardCustomer(
    @Schema(description = "The company's name") String company,
    ClewToolContext ctx) {

  String account = ctx.step("create-account", String.class,
      () -> backend.createAccount(company));

  String receipt = ctx.stepWithKey("charge-card", String.class,
      key -> backend.charge(account, key.value()));

  String site = ctx.step("create-storefront", String.class,
      () -> backend.createStore(account));

  ctx.step("send-welcome", String.class,
      () -> backend.sendWelcome(company, site));

  return "%s is ready at %s (receipt %s)".formatted(company, site, receipt);
}
```

`@ClewTask` makes this a long-running task. A client that supports MCP tasks gets a task id
straight away and polls for the result, so there's no connection to hold open. For any other
client, it runs as an ordinary call.

By default, tasks live in memory. To share them between servers, add `clew-task-redis` and Spring
Boot's Redis starter. There is a JDBC store too, for PostgreSQL, MySQL, MariaDB and H2.

I ran two copies of this on one Redis, with stand-ins for the billing and storefront systems, and
killed the first with `kill -9` while it was creating the storefront. This is what it had printed:

```
start create account
done  create account
start charge card [TCUbLf-AVywMUMk210XztA/1/charge-card]
done  charge card [TCUbLf-AVywMUMk210XztA/1/charge-card]
start create storefront
```

And this is the second server, about 25 seconds later (log line shortened):

```
Task mUoPSCvH (tool 'onboard_customer') is taken over by node 0cf20f301c232c13
start create storefront
done  create storefront
start send welcome
done  send welcome
```

The card was charged once, and the client got its answer. Here's how it works:

```mermaid
sequenceDiagram
    participant C as Client
    participant A as Server 1
    participant R as Redis
    participant B as Server 2
    C->>A: onboard_customer
    A-->>C: task id
    A->>R: account created
    A->>R: card charged
    Note over A: killed during the storefront step
    C->>B: is it done yet?
    B->>R: take over the expired lease
    R-->>B: the finished steps
    Note over B: resumes at the storefront step
    C->>B: is it done yet?
    B-->>C: Fernhollow Coffee is ready
```

The server running a task holds a 30-second lease on it and keeps renewing the lease while it
works. Once the lease has run out, the next server the client polls takes the task over. It runs the
method from the top, and the finished steps return their recorded results.

You can watch the same idea on video, with Claude Code as the client:

{{< youtube id="TtuBecxl7ZE" title="Killing a Clew server in the middle of a task" >}}

### What if it dies during the charge?

Then that step runs again. No framework can know whether a payment provider acted on a request
whose reply never arrived. That's what `stepWithKey` is for: the key, shown in brackets in the log
above, is the same each time the step runs. Pass it to your provider as the idempotency key, and
the provider can recognize the repeat.

The other steps can run twice too. The example uses a key only for the charge, but in a real
application I'd do the same for the account, the storefront and the welcome email, or make sure
each one is safe to repeat.

For the same reason, keep side effects inside steps. Code outside them runs again on every replay.

## More than tools

MCP servers can offer more than tools, and most of it is one annotation away. This class serves
tasting notes as resources, completes coffee ids as the user types, and offers a prompt:

```java
@Component
public class CoffeeGuide {

  private final Catalog catalog;

  public CoffeeGuide(Catalog catalog) {
    this.catalog = catalog;
  }

  @ClewResourceTemplate(
      uriTemplate = "coffee://{id}/notes",
      description = "Tasting notes for a coffee",
      mimeType = "text/markdown")
  public String notes(@Schema(description = "The coffee's id") String id) {
    return catalog.notes(id);   // null means "not found"
  }

  @ClewCompletion(resourceTemplate = "coffee://{id}/notes", argument = "id")
  public List<String> ids(String id) {
    return catalog.idsStartingWith(id);
  }

  @ClewPrompt(description = "Suggests a coffee for a mood")
  public String recommend(@Schema(description = "How the drinker feels") String mood) {
    return "Suggest one of our coffees for someone who feels " + mood + ".";
  }
}
```

Three newer parts of MCP are covered too:

- **[Skills](https://jwcarman.org/clew/guides/skills/)** are instructions an agent loads when it
  needs them. Put a `SKILL.md` in `src/main/resources/skills/order-coffee/`, and your server ships
  its own guide to ordering coffee.
- **[Apps](https://jwcarman.org/clew/guides/apps/)** show a tool's result as an interactive HTML
  view, in clients that support them. Add `@ClewApp` to the tool and an HTML file to the classpath.
- **[Events](https://jwcarman.org/clew/guides/events/)** let clients poll for things that happened
  in your application. You publish a record with Spring's own `publishEvent`. This one is a beta,
  because the MCP extension behind it is too.

## It's still Spring

Where Spring already has a way to do something, Clew uses it. With Spring Security and
`@EnableMethodSecurity`, you guard a tool the way you'd guard any other bean:

```java
@ClewTool(description = "Deletes an order")
@PreAuthorize("hasAuthority('SCOPE_orders:write')")
public String deleteOrder(@Schema(description = "The order id") String id) { ... }
```

A caller without that authority doesn't just get refused. The tool is missing from their list, so
their agent never learns it exists. The `clew-oauth2` module makes the server an OAuth2 resource
server that checks JWTs meant for it.

Add Actuator and you get Micrometer metrics for each request, task and step, plus tracing spans if
you have a tracer. Clew servers also build as GraalVM native images.

## Try it

The quickest way needs only Docker and Claude Code. One command adds a demo server that uses nearly
everything described here:

```bash
claude mcp add --transport stdio clew-everything -- docker run -i --rm ghcr.io/jwcarman/clew-everything-stdio
```

Then have a look at:

- the [Getting Started guide](https://jwcarman.org/clew/guides/getting-started/);
- the [nine example applications](https://github.com/jwcarman/clew/tree/main/examples), including
  tasks on Redis and PostgreSQL, and OAuth2 with Keycloak;
- the [source on GitHub](https://github.com/jwcarman/clew).

As for the name: a *clew* is a ball of thread, like the one Ariadne gave Theseus so he could find
his way back out of the labyrinth. Each finished step is a knot in the thread, and a new server
follows it back to where the last one stopped.

Clew is young, and this is a good time to shape it. If you build something with it, or it gets in
your way, please tell me in the [GitHub issues](https://github.com/jwcarman/clew/issues).
