---
title: "Agentic Workflows in Java: Spring AI Agent vs LangChain4j Agentic"
date: "2027-01-11"
description: "Spring AI Agent and LangChain4j agentic implement the same reviewed workflow with human approval on Spring Boot 4.2, held to one shared test suite."
authors:
  - "nicolas-duminil"
image: "hero.jpg"
categories:
  - "AI"
  - "LangChain4j"
  - "Spring"
  - "Java"
related_posts:
  - "spring-ai-langchain4j-three-stacks-one-test"
  - "building-an-agentic-warehouse-management-system-part-2-java-and-spring-ai"
  - "building-token-budgets-for-spring-ai-the-problems-i-didnt-expect"
canonical: "https://www.simplex-software.fr/posts-archive/spring-ai-agent-vs-langchain4j-agentic/"
---

In December 2026, the Spring team published Spring AI Agent 0.8.0, the first agent API of the Spring AI project. LangChain4j has offered an agent module, `langchain4j-agentic`, for several releases already. Java developers now have two libraries, Spring AI Agent and `langchain4j-agentic`, that build agentic workflows on the Spring Boot runtime. `langchain4j-agentic` additionally runs on Quarkus, Micronaut, Helidon and vanilla Java.

This article compares Spring AI Agent and `langchain4j-agentic` by implementing one agentic workflow twice, once with each framework. Both implementations run on Spring Boot 4.2, call the same local model through Ollama, expose the same REST API and pass the same conformance test suite. The differences that the article reports therefore come from the two libraries and from the way each implementation uses them. The complete source code of the project is available on GitHub, in the repository [java-ai-agentic-rosetta](https://github.com/nicolasduminil/java-ai-agentic-rosetta).

The article first defines the vocabulary of agentic workflows. It then presents the use case, the structure of the project and the code shared by both implementations. It explains how each library works and walks through each implementation in detail. It closes with the test suite, the configuration and a discussion of the differences.

## The vocabulary of agentic workflows

A large language model receives a text and produces a text. The text sent to the model is called the prompt. An application that calls a model directly decides everything itself: which prompt to send, when to send it and what to do with the answer. By contrast, an agentic workflow delegates part of these decisions to the model and organizes several model calls into a process.

The following terms are used throughout the article with the meaning given here:

- An *agent* is a component that pursues a task by calling a model, possibly several times, with its own instructions. In this project, the writer agent writes a product note and the reviewer agent evaluates it.
- A *tool* is a Java method that the model is allowed to call. The application describes the method to the model with a name, a description and a JSON Schema of its parameters. When the model decides to use the tool, it answers with a tool call that names the method and provides its arguments. The application executes the method and sends the result back to the model, which then produces its answer. This cycle of model calls and tool executions is called the *tool calling loop*.
- *Structured output* is an answer of the model that follows a given schema, so that the application can convert it into a Java object. In the current project, the reviewer returns a `Review` record with a score and a feedback sentence.
- An *evaluator loop* is a workflow pattern in which a producer agent produces a result, an evaluator agent evaluates it, and the producer agent revises its result with the evaluation until a stop condition holds.
- *Human in the loop* is a workflow pattern in which the workflow pauses at a given step and waits for a decision taken by a person. The decision can arrive minutes or days later, in a separate HTTP request. The workflow must therefore suspend its run, keep its state somewhere, and resume from that state when the decision arrives.
- A *checkpoint* is a saved copy of the state of a run at a given step. A library that writes checkpoints can resume a run from the latest checkpoint without repeating the steps that precede it. Resuming without repeating these steps matters for agentic workflows, because every step that calls a model costs time and money.

## The two libraries

Spring AI Agent is an incubating project of the Spring team, published under the Maven group `org.springframework.experimental.ai`. Version 0.8.0 requires Spring AI 2.1.0 and therefore Spring Boot 4.2. Its central abstraction is a typed graph where the nodes of the graph are the steps of the workflow, and the edges decide which step follows. The library adds agents that walk such graphs, a context that gives each node access to the model and the tools, an interrupt node for human in the loop, and a feature that writes checkpoints.

`langchain4j-agentic` is a module of LangChain4j, published under the Maven group `dev.langchain4j` with a beta version number. This project uses version `1.24.1-beta34`, which accompanies LangChain4j 1.24.1. Its central abstraction is the agent service which consists in a Java interface whose methods carry annotations, and which the library implements at run time. The library composes such agents into workflows with annotations such as `@SequenceAgent` and `@LoopAgent`, and the agents exchange data through a shared state called the agentic scope.

The two libraries therefore express a workflow in two different programming models. Spring AI Agent builds a graph in Java code, with lambdas for the steps and predicates for the transitions. `langchain4j-agentic` declares the workflow with annotated interfaces and lets the library build the implementation.

## The use case

The project implements a reviewed product note with human approval. A client asks for a short note about a subject, for example a smart thermostat, and a product code, for example `X100`. The workflow then performs the following steps:

- A *writer agent* drafts a note of at most 80 words. Its instructions require it to call the tool `productSpec` with the product code and to quote the specification token returned by the tool. The tool returns `QX7731` for `X100` and `QX7732` for `X200`. These tokens are arbitrary strings that the model cannot know in advance, and the subjects that the tests send are free of any token, so in the tests a note that contains the token shows that the tool was called during the run and that its result reached the draft. In the Spring AI implementation the reviewer also receives the tool, so the token can reach the draft through the feedback of the reviewer, and the check therefore leaves open which agent called the tool.
- A *reviewer agent* scores the draft from 0 to 10 for clarity and accuracy and writes one sentence of feedback. It answers with structured output that the application converts into a `Review` record.
- A *review policy* then decides whether the loop stops. It accepts the draft when the draft quotes the specification token and the score reaches a threshold, or when the loop has reached its maximum number of iterations. When the policy rejects the draft, the writer drafts the note again with the feedback of the reviewer.
- When the loop stops, the run pauses and the service answers the first HTTP request with the draft and the status `AWAITING_APPROVAL`. A person reads the draft and sends a second HTTP request with the decision. The run resumes, records the decision and ends with the status `APPROVED` or `REJECTED`.

The following sequence diagram shows the two HTTP requests and the steps that each request triggers. The diagram is independent of the agent library.

{{< gallery cols="1" >}}
01-use-case.png | The use case: a reviewed product note with human approval
{{< /gallery >}}

The REST API consists of two endpoints:

| Request | Response |
|---|---|
| `POST /api/v1/reports` with the body `{"subject", "productCode"}` | `202 Accepted` with the body `{"runId", "status", "draft", "iterations"}` and the status `AWAITING_APPROVAL` |
| `POST /api/v1/reports/{runId}/approval` with the body `{"approved", "comment"}` | `200 OK` with the same body and the status `APPROVED` or `REJECTED` |

The endpoint `POST /api/v1/reports` answers `202 Accepted` because the work it starts is not finished and it waits for a decision. The endpoint `POST /api/v1/reports/{runId}/approval` answers `200 OK` because the run ends with the decision.

Every error response follows RFC 9457, which defines the Problem Details format for HTTP APIs. An invalid request receives `400 Bad Request`. A decision for a run that does not exist receives `404 Not Found`. A second decision for a run that was already decided receives `409 Conflict`.

The use case combines the two workflow patterns that both libraries support, the evaluator loop and human in the loop. It also exercises a tool, structured output and the suspension of a run between two HTTP requests. A comparison of the two libraries on this use case therefore covers most of what an agentic application needs.

## The structure of the project

The project is a Maven multi module build with a parent POM and three modules. The parent POM imports the bills of materials of Spring Boot 4.2.0, Spring AI 2.1.0 and LangChain4j 1.24.1, and fixes the version of Spring AI Agent to 0.8.0.

The module `agentic-common` holds everything that is independent of the agent library: the request and response records, the `ReportService` interface, the REST controller and its error handler, the review policy, the product catalogue, the prompts and the conformance test suite. Maven publishes the test suite as a test jar, so that both implementation modules can run it.

The module `agentic-spring-ai-boot` implements `ReportService` with Spring AI Agent. The module `agentic-langchain4j-boot` implements `ReportService` with `langchain4j-agentic`. Each implementation module is a Spring Boot application that scans the package of the shared module, so that the shared controller and error handler serve both implementations.

{{< gallery cols="1" >}}
02-module-layout.png | The modules of the project
{{< /gallery >}}

This layout follows a method called the Rosetta method, after the Rosetta Stone, which carries the same text in three scripts. One use case, one contract and one test suite are implemented with several libraries. Because the contract and the tests are shared, the implementations are comparable line by line, and a test that passes on both implementations demonstrates that both libraries fulfil the same contract.

## The shared module

The module `agentic-common` gathers the parts of the application that are independent of the agent library and that both implementations therefore share. These parts are:

- the contract that the client and the implementations agree on;
- the controller that exposes this contract over HTTP together with its error handler;
- the product catalogue that grounds the notes in official data;
- the review policy that decides when the loop stops;
- the prompts that both libraries send to the model.

### The contract

The contract consists of five small types. `ReportRequest` and `ApprovalRequest` are the request bodies. Their Jakarta Validation annotations make the controller reject a blank subject, a blank product code or a missing decision:

```java
public record ReportRequest(@NotBlank String subject,
    @NotBlank String productCode) {
}

public record ApprovalRequest(@NotNull Boolean approved,
    String comment) {
}
```

`ReportRun` is the response body of both endpoints, `ReportStatus` enumerates the three states of a run, and `Review` is the structured output of the reviewer:

```java
public record ReportRun(String runId, ReportStatus status,
    String draft, int iterations) {
}

public enum ReportStatus {
  AWAITING_APPROVAL, APPROVED, REJECTED
}

public record Review(int score, String feedback) {
}
```

`ReportService` is the interface that each implementation module implements. Its method `start` runs the workflow until the pause, and its method `decide` resumes the run with the decision:

```java
public interface ReportService {
  ReportRun start(ReportRequest request);

  ReportRun decide(String runId, ApprovalRequest approval);
}
```

Two exceptions, `RunNotFoundException` and `RunAlreadyCompletedException`, let the implementations report an unknown run and a run already decided.

### The controller and the error handler

`ReportController` maps the two endpoints to `ReportService`. It validates the request bodies with `@Valid` and answers `202 Accepted` for the start of a run:

```java
@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {
  private final ReportService reportService;

  public ReportController(ReportService reportService) {
    this.reportService = reportService;
  }

  @PostMapping
  public ResponseEntity<ReportRun> start(
      @Valid @RequestBody ReportRequest request) {
    return ResponseEntity.accepted()
        .body(reportService.start(request));
  }

  @PostMapping("/{runId}/approval")
  public ReportRun decide(@PathVariable String runId,
      @Valid @RequestBody ApprovalRequest approval) {
    return reportService.decide(runId, approval);
  }
}
```

`ReportExceptionHandler` extends the Spring class `ResponseEntityExceptionHandler`, which already converts validation errors and unreadable request bodies into Problem Details responses with the status 400. The project adds three handlers: one for `RunNotFoundException` with the status 404, one for `RunAlreadyCompletedException` with the status 409, and one for every other exception with the status 500. The handler for `Exception` logs the exception and returns a generic message, so that no internal detail reaches the client:

```java
@ExceptionHandler
ProblemDetail handleNotFound(RunNotFoundException ex) {
  return ProblemDetail.forStatusAndDetail(
      HttpStatus.NOT_FOUND, ex.getMessage());
}

@ExceptionHandler
ProblemDetail handleCompleted(RunAlreadyCompletedException ex) {
  return ProblemDetail.forStatusAndDetail(
      HttpStatus.CONFLICT, ex.getMessage());
}

@ExceptionHandler
ProblemDetail handleUnexpected(Exception ex) {
  logger.error("Unexpected error", ex);
  return ProblemDetail.forStatusAndDetail(
      HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected server error");
}
```

### The product catalogue

`ProductCatalog` is the deterministic data source behind the tool. It maps two product codes to their specification tokens, returns `UNKNOWN` for every other code, and tells whether a draft quotes the token of a product:

```java
public static String specificationOf(String productCode) {
  return SPECIFICATIONS.getOrDefault(
      productCode.strip().toUpperCase(Locale.ROOT), UNKNOWN);
}

public static boolean isQuotedIn(String draft, String productCode) {
  return draft != null && draft.toUpperCase(Locale.ROOT)
      .contains(specificationOf(productCode));
}
```

The method `isQuotedIn` is the grounding check of the project. A draft is grounded when it contains the token that only the tool provides, provided that the subject of the request is free of that token. A grounded draft therefore carries a result of the tool, whichever agent called it.

### The review policy

`ReviewPolicy` holds the stop condition of the evaluator loop. It is a Spring Boot configuration properties record bound to the prefix `report.review`, with a threshold of 7 and a maximum of 2 iterations by default:

```java
@ConfigurationProperties("report.review")
public record ReviewPolicy(@DefaultValue("7") int threshold,
    @DefaultValue("2") int maxIterations) {

  public boolean accepts(Review review, String draft,
      String productCode, int iterations) {
    var grounded = ProductCatalog.isQuotedIn(draft, productCode);
    return grounded && review.score() >= threshold
        || iterations >= maxIterations;
  }
}
```

The policy accepts a draft in two cases. The first case is a grounded draft whose score reaches the threshold. The second case is the last permitted iteration, whatever the draft and the score. The policy never accepts an ungrounded draft before the last iteration, even with a perfect score. This rule exists because a small model sometimes skips the tool and invents a token, and the reviewer cannot detect that the token is invented.

Both implementations keep, in addition, the latest grounded draft of the run. When the loop stops at its maximum on an ungrounded draft, the run publishes the latest grounded draft when one exists, and the latest draft otherwise. The policy and this retention rule are identical in both implementations, so the evaluator loop behaves identically on both libraries.

The maximum number of iterations is small because the model runs on a CPU. One model call takes about 13 seconds on the machine used here, and one iteration costs at least three model calls: the writer calls the model once to obtain the tool call, once to write the note, and the reviewer calls the model once.

### The prompts

`Prompts` holds the instructions of both agents. Both implementations send the same texts:

```java
public static final String WRITER = """
  Write a product note of at most 80 words about {{subject}} \
  for the product code {{productCode}}.
  Call the productSpec tool with the product code and quote \
  the specification token it returns, verbatim.
  Take into account this reviewer feedback, if any: {{feedback}}
  Answer with the note only.""";

public static final String REVIEWER = """
  Review the following product note. Score it from 0 to 10 \
  for clarity and accuracy and give one sentence of feedback.
  Answer only with JSON of the form \
  {"score": <integer from 0 to 10>, \
  "feedback": "<one sentence>"}.

  Note: {{draft}}""";
```

The placeholders use the double brace syntax of LangChain4j, which fills them from the agentic scope. The Spring AI implementation fills them with the methods `Prompts.writer` and `Prompts.reviewer`, which replace each placeholder with its value. The reviewer prompt asks for JSON explicitly, which helps a small model produce parseable output with both libraries. The constant `TOOL_DESCRIPTION` holds the description of the tool, which both implementations pass to their `@Tool` annotation.

The file `Prompts.java` of the project writes each instruction on a single line. The listing above breaks the longer instructions over several lines to keep them short, and ends each broken line with a backslash. In a Java text block, a backslash at the end of a line joins that line with the next one, so the listing and the file define the same strings.

## How Spring AI Agent works

Spring AI Agent organizes a workflow as a graph that an agent walks from one node to the next. The implementation relies on concepts like the graphs, the nodes and edges, the agents, the model execution context, the interrupts that pause a run and identify it, the checkpoints that save the state of a run, etc.

### Graphs, nodes and edges

Spring AI Agent builds on a small graph library, `spring-ai-graph`. A `Graph<I, O>` is a directed graph whose input type is `I` and whose output type is `O`. Every graph has two pseudo nodes, `start` and `end`. The value given to the graph leaves `start`, and the value that reaches `end` is the result of the graph. Cycles are allowed, which is how a graph expresses a loop.

A graph is walked by a *graph walker*. Spring AI Agent provides the `GraphWalker` class which instances execute graphs.

A node is a step with an input type and an output type. An edge connects a source node to a target node. The graph builder offers the following three kinds of edges:

- Unconditional edges where the output of the source node becomes the input of the target node unchanged.
- Transforming edges are unconditional edges that convert the output of the source node with a function before it reaches the target node. It connects nodes whose types differ.
- Conditional edges that the walker follows only when the predicate accepts the output of the source node.

The graph stores the outgoing edges of each node in the order of their declaration. After a node completes, the graph walker takes the first outgoing edge whose condition accepts the output of the node. An unconditional edge has a condition that always accepts any input from its previously node. The order of declaration is therefore part of the meaning of the graph. A conditional edge must be declared before an unconditional edge that leaves the same node, otherwise the unconditional edge always wins. When no edge accepts the output, the walker fails with an `IllegalStateException`.

`GraphWalker` counts every node execution of a run and fails it when the count exceeds a limit, which is 100 by default and which is configured by the property `GraphWalker.MAX_ITERATIONS`. This limit protects a run against an endless cycle, and it is independent of the loop bound of the application. 

### Agents and the model execution context

Spring AI Agent offers three agent types:

- `GraphAgent` walks a graph whose nodes need no model. 
- `ModelGraphAgent` walks a graph whose nodes call a model, and gives each node a `ModelExecutionContext` that holds the model, the tools and the conversation.
- `ChatClientAgent` wraps a Spring AI `ChatClient` and delegates the tool calling loop to it. 

Our example project uses `ModelGraphAgent`.

The class `AgentNodes` creates nodes. It implements the `builder` pattern via the method `AgentNodes.builder(name)` which starts a node definition. The methods `inputType(...)` and `outputType(...)` declare its types, and `actionWithModel(...)` gives it a lambda that receives the input of the node and the `ModelExecutionContext`. The context offers the following methods to the lambda:

- The method `call(message)` sends to the model the conversation of the run, followed by the current message, together with the descriptions of all the tools of the agent. The conversation is the list of messages that a run has exchanged with the model so far. It then appends the message and the reply of the model to the conversation and returns the reply as an `AssistantMessage`. 
- The method `executeToolCalls(toolCalls)` executes the tool calls of a reply and returns a `ToolResponseMessage` that holds the results. The next call appends this message to the conversation.
- The method `callStructured(message, type)` works like `call`, and in addition converts the reply into an instance of the given type. It uses the Spring AI `BeanOutputConverter`, which derives a JSON Schema from the type and appends format instructions with that schema to the system message of the request.

The conversation belongs to the run. All the nodes of a graph share one conversation, which the execution context holds in memory and which the checkpoints save. A node that needs a fresh conversation resets it with `ctx.getConversation().reset(List.of())`.

### Interrupts and run identification

The method `AgentNodes.interrupt(name, inputType, resumeType, payload)` creates the node that pauses a run. When the walker reaches this node, the node first looks for a resume value of type `resumeType` in the context. When no resume value is present, the node throws an `InteractionRequiredException`. The exception carries a payload, computed from the input of the node by the function `payload`, together with the identifier of the run. When a resume value is present, the node consumes it and returns it as its output.

An agent runs synchronously on the thread of the caller with the method `result(input, runIdentification)`. A `RunIdentification` is a record of two strings: the session identifier which groups the runs of one conversation, and the run identifier which identifies the attempts of one run until it completes. When a run reaches an interrupt node, `result` throws the `InteractionRequiredException` to the caller. The caller resumes the run later with the method `resumeResult(runIdentification, resumeValue)`.

### Features and checkpoints

An agent accepts features through the method `enable(feature)` of its builder. A feature installs code that the agent calls at given points of a run, for example before and after each node, in the execution pipeline of the agent. In version 0.8.0, `CheckpointFeature` is the feature that ships with the library, in the module `spring-ai-agent-checkpoint`.

`CheckpointFeature` writes a checkpoint after every node that completes successfully. A checkpoint holds the name of the node, its serialized output, the conversation, the node execution count, the token usage and the input of the run. The feature writes checkpoints to a `CheckpointStore`. The library ships two stores: `InMemoryCheckpointStore`, which keeps the checkpoints in a map, and `FileCheckpointStore`, which writes them as JSON files.

When a run starts, the feature looks for the latest checkpoint of the run identification. When it finds one, the walker restores the output of the checkpointed node and resolves the outgoing edges of that node again, so the run continues after the last completed node without executing it again. When the run completes, the feature deletes its checkpoints. When the run fails or reaches an interrupt, the checkpoints remain.

`InMemoryCheckpointStore` uses the complete `RunIdentification` record as its key. A resumed run must therefore present the same session identifier and the same run identifier as the run that was interrupted.

## The Spring AI Agent implementation

The module `agentic-spring-ai-boot` contains three classes. `SpringAiAgenticApplication` is the Spring Boot application class, `ProductTools` holds the tool, and `SpringAiReportService` builds the agent and implements `ReportService`.

### The tool

The tool is a Spring bean with a method annotated with the Spring AI annotation `@Tool`:

```java
@Component
public class ProductTools {
  @Tool(description = Prompts.TOOL_DESCRIPTION)
  public String productSpec(String code) {
    return ProductCatalog.specificationOf(code);
  }
}
```

Spring AI derives the name of the tool from the method name, `productSpec`, and the JSON Schema of its parameters from the method signature.

### The state of the run

The nodes of the graph exchange a record, `Note`, nested in the class `SpringAiReportService`, which holds the complete state of the run: the subject, the product code, the latest draft, the latest grounded draft, the latest review and the number of iterations.

```java
record Note(String subject, String productCode, String draft,
    String groundedDraft, Review review, int iterations) {

  Note withDraft(String newDraft) {
    var grounded = ProductCatalog.isQuotedIn(newDraft, productCode)
        ? newDraft : groundedDraft;
    return new Note(subject, productCode, newDraft, grounded,
        review, iterations + 1);
  }

  Note withReview(Review newReview) {
    return new Note(subject, productCode, draft, groundedDraft,
        newReview, iterations);
  }

  String feedback() {
    return review == null ? null : review.feedback();
  }

  String publishableDraft() {
    return groundedDraft == null ? draft : groundedDraft;
  }
}
```

The record is immutable. The method `withDraft` returns a new state with the new draft, increments the iteration count, and replaces the grounded draft only when the new draft is grounded. The method `withReview` returns a new state with the new review. The method `publishableDraft` returns the draft that the run publishes, which is the latest grounded draft when one exists.

The node output is a record that Jackson converts to JSON, so `CheckpointFeature` can save it in every checkpoint and restore it on resume.

### The writer node

The writer node, built in the constructor of `SpringAiReportService`, resets the conversation, sends the writer prompt and runs the tool calling loop itself:

```java
var write = AgentNodes.builder("write")
    .inputType(Note.class).outputType(Note.class)
    .actionWithModel((note, ctx) -> {
      ctx.getConversation().reset(List.of());
      var reply = ctx.call(new UserMessage(Prompts.writer(
          note.subject(), note.productCode(), note.feedback())));
      while (reply.hasToolCalls())
        reply = ctx.call(ctx.executeToolCalls(reply.getToolCalls()));
      return note.withDraft(reply.getText());
    }).build();
```

The first call usually returns a tool call for `productSpec`. The loop executes the tool calls and sends their results to the model until the model answers with text, which is the draft. The node returns a new `Note` that holds the draft.

The conversation reset at the start of the node gives the writer a clean context. All the nodes of a run share one conversation, so the reset removes the drafts, the tool exchanges and the review prompts of the earlier iterations from the context of the writer.

### The reviewer node

The reviewer node resets the conversation, sends the reviewer prompt as a structured call and executes any tool call that the model returns before it reads the review:

```java
var review = AgentNodes.builder("review")
    .inputType(Note.class).outputType(Note.class)
    .actionWithModel((note, ctx) -> {
      ctx.getConversation().reset(List.of());
      var verdict = ctx.callStructured(new UserMessage(
          Prompts.reviewer(note.draft())), Review.class);
      while (verdict.hasToolCalls())
        verdict = ctx.callStructured(ctx.executeToolCalls(
            verdict.getToolCalls()), Review.class);
      return note.withReview(verdict.value());
    }).build();
```

The agent sends its tools with every model call, including the structured calls of the reviewer. The reviewer prompt mentions a product, so the model may decide to call `productSpec` to check the token. The loop handles that case: it executes the tool calls and repeats the structured call until the reply holds a review. A reply that is not valid JSON makes the converter throw an exception, which fails the run.

### The graph and the agent

The service builds the graph and the agent in its constructor:

```java
var approval = AgentNodes.interrupt("approval", Note.class,
    ApprovalRequest.class, note -> note);
var graph = Graph.builder().inputType(ReportRequest.class)
    .outputType(ApprovalRequest.class).build(g -> g
        .transformingEdge(g.start, write, request -> new Note(
            request.subject(), request.productCode(),
            null, null, null, 0))
        .edge(write, review)
        .conditionalEdge(review, write, note -> !policy.accepts(
            note.review(), note.draft(), note.productCode(),
            note.iterations()))
        .edge(review, approval)
        .edge(approval, g.end));
this.agent = ModelGraphAgent.builder(graph, chatModel)
    .tools(productTools)
    .enable(new CheckpointFeature(new InMemoryCheckpointStore()))
    .build();
```

The interrupt node `approval` receives a `Note`, puts the same `Note` in its exception as the payload, and expects an `ApprovalRequest` as its resume value.

The graph takes a `ReportRequest` and returns an `ApprovalRequest`. The transforming edge converts the request into the initial `Note` of the run. The edge from `write` to `review` passes the draft to the reviewer. Two edges leave `review`: the conditional edge back to `write`, taken when the policy rejects the draft, and the unconditional edge to `approval`. The conditional edge is declared first, so the walker tests it first. The edge from `approval` to `end` makes the resume value the result of the graph.

The method `tools` of the agent builder registers the `@Tool` methods of the bean `productTools`. The method `enable` installs `CheckpointFeature` with an in memory store.

The following diagram shows the graph.

{{< gallery cols="1" >}}
03-spring-ai-graph.png | The graph of the Spring AI Agent implementation
{{< /gallery >}}

### Starting a run

The method `start` creates a run identifier, runs the agent and expects the interrupt:

```java
public ReportRun start(ReportRequest request) {
  var runId = UUID.randomUUID().toString();
  try {
    agent.result(request, new RunIdentification(runId, runId));
    throw new IllegalStateException(
        "Run " + runId + " finished without waiting for approval");
  }
  catch (InteractionRequiredException e) {
    var note = (Note) e.getPayload();
    var run = new ReportRun(runId, ReportStatus.AWAITING_APPROVAL,
        note.publishableDraft(), note.iterations());
    runs.put(runId, run);
    return run;
  }
}
```

The project uses the run identifier for both fields of `RunIdentification`, because each run is a conversation of its own. The graph always passes through the interrupt node, so a run that returns normally from `result` reveals a defect, and the method reports it with an `IllegalStateException`. In the normal case, the method reads the `Note` from the payload of the exception, builds the response and records it in a registry of runs.

### Deciding a run

The method `decide` checks the registry, records the decision and resumes the run:

```java
public ReportRun decide(String runId, ApprovalRequest approval) {
  var pending = runs.get(runId);
  if (pending == null)
    throw new RunNotFoundException(runId);
  var status = approval.approved()
      ? ReportStatus.APPROVED : ReportStatus.REJECTED;
  var decided = new ReportRun(runId, status, pending.draft(),
      pending.iterations());
  if (pending.status() != ReportStatus.AWAITING_APPROVAL
      || !runs.replace(runId, pending, decided))
    throw new RunAlreadyCompletedException(runId);
  try {
    agent.resumeResult(new RunIdentification(runId, runId),
        approval);
  }
  catch (RuntimeException e) {
    runs.replace(runId, decided, pending);
    throw e;
  }
  return decided;
}
```

The registry `runs` is a `ConcurrentHashMap` from run identifiers to `ReportRun` records. It compensates for two limitations of Spring AI Agent: the library cannot distinguish an unknown run from a completed one, and the result of a resumed run does not contain the draft.

The first limitation concerns the error cases. `CheckpointFeature` deletes the checkpoints of a completed run, and a resume without a checkpoint fails with the same exception for an unknown run and for a completed run: a `RunException` caused by an `IllegalStateException` whose message says that the run has nothing to resume. The library therefore offers no way to distinguish the 404 case from the 409 case, and the registry provides that distinction.

The second limitation concerns the response. The interrupt node returns its resume value, so the result of the resumed run is the `ApprovalRequest` and the draft is absent from it. The registry provides the draft and the iteration count of the response.

The method `replace(runId, pending, decided)` of `ConcurrentHashMap` replaces the entry only when its current value is `pending`. When two decisions for the same run arrive at the same time, exactly one of them succeeds, and the other one receives `409 Conflict`. When the resume fails, the method restores the pending entry, so that the person can send the decision again.

### What happens at run time

The following sequence diagram shows both requests on the Spring AI Agent side. During the first request, `CheckpointFeature` saves a checkpoint after each execution of `write` and `review`. The interrupt node throws its exception, and the last checkpoint is the one written after `review`. During the second request, the feature loads that checkpoint, the walker evaluates the outgoing edges of `review` again with the restored `Note`, and the interrupt node consumes the decision. The resumed run calls the model zero times.

{{< gallery cols="1" >}}
04-spring-ai-runtime.png | The run time behaviour of the Spring AI Agent implementation
{{< /gallery >}}

When the walker evaluates the outgoing edges of `review` again, it calls the policy predicate again. The predicate depends only on the restored `Note` and the configuration, so it returns the same answer as before the pause, and the walker reaches `approval` again.

## How LangChain4j agentic works

LangChain4j agentic organises a workflow as a composition of annotated Java interfaces that the library implements at run time. The concepts that the implementation relies on are the agent services, the agentic scope, the loops, the exit conditions, the human in the loop step, the scope persistence, and the structured output and tools of an agent.

### Agent services and the declarative API

LangChain4j builds on the concept of the AI service. An AI service is a Java interface whose methods carry annotations such as `@UserMessage`. The class `AiServices` implements such an interface at run time with a dynamic proxy. When the application calls a method, the proxy fills the prompt template with the arguments, calls the model, runs the tool calling loop, converts the reply into the return type of the method and returns it.

LangChain4j agentic extends this concept to agents and workflows. A method annotated with `@Agent` defines an agent. A method annotated with `@SequenceAgent` defines a workflow that runs its sub agents one after the other. A method annotated with `@LoopAgent` defines a workflow that runs its sub agents repeatedly. A static method annotated with `@HumanInTheLoop` defines a step that obtains a value from a person. Each of these annotations lists its sub agents by their interface types, so a workflow is a tree of interfaces. In this project, the root interface `ReportWorkflow` declares as nested interfaces the loop `ReviewLoop`, the human in the loop step `ApprovalGate` and the agents `Writer` and `Reviewer`. `ReportWorkflow` is a sequence of `ReviewLoop` and `ApprovalGate`, and `ReviewLoop` loops over `Writer` and `Reviewer`.

The method `AgenticServices.createAgenticSystem(type, chatModel, configurator)` reads this tree of interfaces, starting from the root interface given as `type`, and builds the implementation. It finds the annotated method of the root interface, builds the sub agents recursively, and builds each `@Agent` interface with `AiServices`. The result is a proxy that implements the root interface. The diagram of the section [The workflow](#the-workflow) shows this tree of interfaces as nested rectangles.

### The agentic scope

The agents of a workflow exchange data through the agentic scope, an object of type `AgenticScope` that holds a map of named values for one run. The scope is the shared state of the workflow, and the annotations connect the agents to it in three ways.

The arguments of the root method enter the scope under the names given by their `@V` annotations. The root method `run(runId, subject, productCode, feedback)` of this project therefore writes `subject`, `productCode` and `feedback` into the scope.

The parameters of a sub agent are read from the scope by name. The writer method `write(@V("subject") String subject, ...)` receives the value stored under `subject`. When a required value is absent, the library throws a `MissingArgumentException`. A parameter of type `AgenticScope` receives the scope itself.

The result of an agent is written into the scope under the name given by the attribute `outputKey` of its annotation. The writer has the output key `draft`, so each draft replaces the value `draft` in the scope, and the reviewer reads it from there.

The parameter of the root method that carries `@MemoryId` identifies the scope. A call with a memory identifier creates a registered scope, which the library keeps after the call and finds again by its identifier. A call without a memory identifier creates an ephemeral scope, which the library discards at the end of the call. The root interface of this project extends `AgenticScopeAccess`, whose method `getAgenticScope(id)` returns the registered scope of an identifier, or null when none exists.

### Loops and exit conditions

A `@LoopAgent` runs its sub agents in order and repeats the sequence. Its attribute `maxIterations` bounds the number of iterations, with a default value of 10. A method annotated with `@ExitCondition` decides when the loop stops. With the attribute `testExitAtLoopEnd = true`, the library calls the exit condition once per iteration, after the last sub agent. With the default value false, it calls the exit condition after each sub agent.

The library stops the loop when the iteration count reaches `maxIterations` or when the exit condition returns true. The count is tested first, so on the last permitted iteration the library stops the loop without calling the exit condition. A parameter annotated with `@LoopCounter` receives the number of the current iteration, starting at 1.

The exit condition is either a static method of the loop interface or an instance method of a helper object. The builder `AgentConfigurator` accepts a `helperObjectsResolver`, a function that receives an agent interface and returns the helper objects of that agent. The library calls the function once per agent type when it builds the system, and searches the returned objects for annotated helper methods such as `@ExitCondition`.

### Human in the loop and suspension

A static method annotated with `@HumanInTheLoop` is a step whose value comes from a person. The library calls the method with arguments read from the scope and writes its result into the scope under the output key of the annotation. A method that has the value returns it. A method that does not have the value yet returns a `SuspendedResponse`, a placeholder that names the pending response.

When the sequence finds a `SuspendedResponse` that is still pending, it suspends. The root call throws an `AgenticSystemSuspendedException`, which carries the scope of the run. The library has already saved the scope and the position of the sequence: after each sub agent, it saves the state of the planner, the internal object that decides which sub agent of a workflow runs next, into the scope.

To resume, the application completes the pending response with the method `completePendingResponse(responseId, value)` of the scope. The method finds the pending response with the given identifier, completes it and replaces the placeholder with the value in the scope. It returns false when no pending response with that identifier exists, which is the case when the response was already completed. The application then calls the root method again with the same memory identifier. The library finds the registered scope, reads the saved planner state, and continues the sequence at the sub agent that suspended. The sub agents that completed before the suspension do not run again. The human in the loop method runs again, and this time it finds the value in the scope.

In this project, the person is the client of the REST API. The first request, `POST /api/v1/reports`, runs the workflow until the method `ask` of `ApprovalGate` finds no `ApprovalRequest` in the scope and returns a `SuspendedResponse`, and its response carries the draft. The person reads the draft and sends the decision in a second request, `POST /api/v1/reports/{runId}/approval`, whose body is an `ApprovalRequest`. The method `decide` of `LangChain4jReportService` passes that body to `completePendingResponse`, which writes it into the scope under the key `approval`, and calls the root method again. The method `ask` then reads the `ApprovalRequest` from the scope and returns it.

### Persistence of the scope

The class `AgenticScopePersister` holds an optional `AgenticScopeStore`, which the library uses to save and load scopes. `AgenticScopeStore` is an interface with four methods, `save`, `load`, `delete` and `getAllKeys`. Version `1.24.1-beta34` ships the interface without an implementation, so an application that wants persistence implements it.

The application registers the store with the static method `AgenticScopePersister.setStore(store)`, or declares it as a `ServiceLoader` provider. Each workflow captures the store when it creates its registry of scopes, at the first call to its proxy, so the application must register the store before that first call.

Without a store, the registry keeps registered scopes in its own memory, and a suspended run can still be resumed in the same Java virtual machine. A store adds the possibility to keep scopes in a database or another durable medium, so that a run survives a restart of the application or moves between instances. The registry keeps the scope of a completed run: it discards ephemeral scopes only, and an application removes registered scopes explicitly with `evictAgenticScope` or `deleteAgenticScope`. This project runs as a single instance and relies on the registry alone, and a durable store would implement the four methods of `AgenticScopeStore` with a database.

### Structured output and tools

An `@Agent` method that returns a record, such as the reviewer method that returns `Review`, receives structured output from `AiServices`. When the chat model declares the capability `RESPONSE_FORMAT_JSON_SCHEMA`, `AiServices` sends the JSON Schema of the record in a dedicated parameter of the request to the model server. For Ollama this parameter is the field named `format`. In our case, for example, the parameter `format` appears in the body of the request sent to `/api/chat`. The server then constrains the generation of the model so that the answer conforms to that schema. Otherwise, without the capability RESPONSE_FORMAT_JSON_SCHEMA, there's no such field. Then `AiServices` appends format instructions to the prompt. In our project we declare the capability `RESPONSE_FORMAT_JSON_SCHEMA` so LangChain4j uses the response format of Ollama.

A static method annotated with `@ToolsSupplier` in an agent interface returns the tool objects of the agent, which are instances of classes that declare methods annotated with `@Tool`. Each of these methods becomes a tool that the model may call. In our project, the method `tools` of `ReportWorkflow.Writer` returns an instance of `ProductTools`, whose method `productSpec` is the only tool of the writer. The library calls the method once, when it builds the agent. `AiServices` runs the tool calling loop inside the agent, with a limit of 100 round trips by default, and returns the final text.

## The LangChain4j agentic implementation

The module `agentic-langchain4j-boot` contains the following artifacts:

- the class `LangChain4jReportApplication` is the Spring Boot application class;
- the class `ProductTools` holds the tool;
- the interface `ReportWorkflow` declares the workflow;
- the class `ReviewExit` holds the exit condition of the loop;
- the class `WorkflowConfiguration` builds the workflow;
- the class `LangChain4jReportService` implements `ReportService`.

### The tool

The tool is a plain class with a method annotated with the LangChain4j annotation `@Tool`:

```java
public class ProductTools {
  @Tool(Prompts.TOOL_DESCRIPTION)
  public String productSpec(String code) {
    return ProductCatalog.specificationOf(code);
  }
}
```

The class is not a Spring bean, because the static `@ToolsSupplier` method of the `ReportWorkflow.Writer` interface creates it with `new`.

### The workflow

`ReportWorkflow` declares the complete workflow as a tree of interfaces:

```java
public interface ReportWorkflow extends AgenticScopeAccess {
  String APPROVAL = "approval";

  @SequenceAgent(outputKey = APPROVAL,
      subAgents = {ReviewLoop.class, ApprovalGate.class})
  Object run(@MemoryId String runId, @V("subject") String subject,
      @V("productCode") String productCode,
      @V("feedback") String feedback);

  interface ReviewLoop {
    @LoopAgent(outputKey = "draft",
        subAgents = {Writer.class, Reviewer.class})
    String loop(@V("subject") String subject,
        @V("productCode") String productCode,
        @V("feedback") String feedback);
  }

  interface Writer {
    @Agent(name = "write", outputKey = "draft")
    @UserMessage(Prompts.WRITER)
    String write(@V("subject") String subject,
        @V("productCode") String productCode,
        @V("feedback") String feedback);

    @ToolsSupplier
    static Object tools() {
      return new ProductTools();
    }
  }

  interface Reviewer {
    @Agent(name = "review", outputKey = "review")
    @UserMessage(Prompts.REVIEWER)
    Review review(@V("draft") String draft);
  }

  interface ApprovalGate {
    @HumanInTheLoop(outputKey = APPROVAL)
    static Object ask(AgenticScope scope) {
      return scope.readState(APPROVAL)
          instanceof ApprovalRequest answer ? answer
          : new SuspendedResponse<ApprovalRequest>(APPROVAL);
    }
  }
}
```

The root method `run` is a sequence of two sub agents, `ReviewLoop` and `ApprovalGate`. Its memory identifier is the run identifier, so each run has its own registered scope. Its output key is `approval`, so the result of the workflow is the value of the approval step.

`ReviewLoop` is a loop of two sub agents, `Writer` and `Reviewer`, whose result is the value `draft` of the scope.

`Writer` is an agent whose prompt is the writer prompt defined in the `Prompts` class of the `agentic-common` shared module. Its parameters fill the placeholders of the prompt, its output key is `draft`, and its static `@ToolsSupplier` method provides the tool. On the first iteration, the value `feedback` is the empty string written by the root call. On the following iterations, it is the feedback that the exit condition writes into the scope.

`Reviewer` is an agent whose prompt is the reviewer prompt defined in the same `Prompts` class of the `agentic-common` shared module. It reads `draft` from the scope and returns a `Review`, which the library writes under `review`.

`ApprovalGate` is an interface nested in `ReportWorkflow` that declares the static method `ask`, annotated with `@HumanInTheLoop`, which obtains the decision of the person. The method `ask` reads the value `approval` from the scope. When that value is an `ApprovalRequest`, the method returns it. Otherwise, it returns a `SuspendedResponse` whose identifier is `approval`.

The library calls the method `ask` twice for each run: once during the first request, when no decision exists, and once during the second request, after the service has completed the pending response. The method is therefore written to be idempotent: it returns the decision when the decision is present and suspends otherwise.

The class `SuspendedResponse` belongs to the package `dev.langchain4j.agentic.internal`. Its package name marks it as an internal class of the library, which a later version may change.

The following diagram shows the structure of the workflow and the values that the agents exchange through the scope.

{{< gallery cols="1" >}}
05-langchain4j-workflow.png | The workflow of the LangChain4j agentic implementation
{{< /gallery >}}

### The exit condition

`ReviewExit` is a Spring bean whose method decides when the loop stops:

```java
@Component
public class ReviewExit {
  private static final String GROUNDED_DRAFT = "groundedDraft";
  private final ReviewPolicy policy;

  public ReviewExit(ReviewPolicy policy) {
    this.policy = policy;
  }

  @ExitCondition(testExitAtLoopEnd = true)
  public boolean exit(AgenticScope scope,
      @V("review") Review review, @V("draft") String draft,
      @V("productCode") String productCode,
      @LoopCounter int iteration) {
    if (ProductCatalog.isQuotedIn(draft, productCode))
      scope.writeState(GROUNDED_DRAFT, draft);
    scope.writeState("iterations", iteration);
    scope.writeState("feedback",
        review.feedback() == null ? "" : review.feedback());
    var done = policy.accepts(review, draft, productCode, iteration);
    if (done)
      scope.writeState("draft",
          scope.readState(GROUNDED_DRAFT, draft));
    return done;
  }
}
```

The library calls the method at the end of each iteration, after the reviewer. The method receives the scope, the latest review, the latest draft, the product code and the iteration number. It performs the following tasks:

- it records the draft under `groundedDraft` when the draft is grounded;
- it records the iteration number under `iterations`, which the service reads to build its response;
- it records the feedback of the reviewer under `feedback`, which the writer reads on the next iteration;
- it checks the shared `ReviewPolicy` and when the loop stops, it replaces `draft` with the latest grounded draft, so that the run publishes a grounded draft whenever one exists.

The exit condition is an instance method of a Spring bean, because it needs the `ReviewPolicy`, which Spring binds from the properties `report.review.threshold` and `report.review.max-iterations`. The `@Bean` annotated method `reportWorkflow(...)` of the configuration class `WorkflowConfiguration` passes a lambda function, called the helper objects resolver, to `AgentConfigurator.builder().helperObjectsResolver(...)`, and then gives the resulting configurator to `AgenticServices.createAgenticSystem(...)`. The library calls this function with each agent interface that it builds. For `ReportWorkflow.ReviewLoop`, the function returns the bean `ReviewExit`, so the library finds its method `exit`, annotated with `@ExitCondition`, as if it were a static method of `ReviewLoop`.

The annotation `@LoopAgent` keeps its default maximum of 10 iterations. The library tests this maximum before it calls the exit condition, so the policy stops the loop through the exit condition only while `report.review.max-iterations` stays at 9 or less. The default policy maximum, 2, satisfies this constraint. The value of `maxIterations` is an annotation attribute, which Java requires to be a compile time constant, so it cannot come from the configuration of the application.

### Building the workflow

`WorkflowConfiguration` configures the tool error handlers and the helper object, and builds the workflow:

```java
@Configuration(proxyBeanMethods = false)
public class WorkflowConfiguration {
  @Bean
  ReportWorkflow reportWorkflow(ChatModel chatModel, ReviewExit reviewExit) {
    var configurator = AgentConfigurator.builder()
        .configurator(context -> {
          var agentBuilder = context.agentBuilder();
          if (agentBuilder != null) {
            agentBuilder.toolArgumentsErrorHandler(
                ToolArgumentsErrorHandler.sendExceptionMessageToLlm());
            agentBuilder.toolExecutionErrorHandler(ToolExecutionErrorHandler
                .failInvocationUnlessVisibleToLlm());
          }
        })
        .helperObjectsResolver(type ->
            type == ReportWorkflow.ReviewLoop.class
                ? List.of(reviewExit) : List.of())
        .build();
    return AgenticServices.createAgenticSystem(
        ReportWorkflow.class, chatModel, configurator);
  }
}
```

The `ChatModel` bean comes from the LangChain4j Ollama starter for Spring Boot. The library calls the `configurator` function with the creation context of each agent, and `agentBuilder()` returns the builder of an AI agent, or `null` for the other kinds of agents. The function sets on every AI agent the two tool error handlers that LangChain4j recommends, which a later release plans to make the defaults. `sendExceptionMessageToLlm` sends to the model the error raised by invalid tool arguments, so that the model can retry with corrected arguments. `failInvocationUnlessVisibleToLlm` fails the invocation when a tool throws an exception, unless the exception implements `ToolErrorVisibleToLlm`, so that only the messages written for the model reach it. LangChain4j logs a notice for each AI service that has tools and relies on the implicit defaults. The helper objects resolver returns the bean `reviewExit` for the loop interface and no helper object for the other interfaces.

### Starting a run

The method `start` calls the workflow and expects the suspension:

```java
public ReportRun start(ReportRequest request) {
  var runId = UUID.randomUUID().toString();
  try {
    workflow.run(runId, request.subject(), request.productCode(), "");
    throw new IllegalStateException(
        "Run " + runId + " completed without awaiting approval");
  }
  catch (AgenticSystemSuspendedException e) {
    return snapshot(runId, e.scope(),
        ReportStatus.AWAITING_APPROVAL);
  }
}

private static ReportRun snapshot(String runId, AgenticScope scope,
    ReportStatus status) {
  return new ReportRun(runId, status, scope.readState("draft", ""),
      scope.readState("iterations", 0));
}
```

The approval step suspends every run. In the expected case the call `workflow.run(...)` raises an `AgenticSystemSuspendedException`, which the library throws when the method `ask` of `ApprovalGate` returns a pending `SuspendedResponse`, as the section on human in the loop and suspension explains. The method `scope()` of this exception returns the agentic scope of the suspended run. The method `start` catches the exception and passes this scope to the method `snapshot`, which reads the draft under the key `draft` and the iteration count under the key `iterations`, and returns a `ReportRun` whose status is `AWAITING_APPROVAL`. In the unexpected case, the call `workflow.run(...)` doesn't raise any exception but returns a result, which means that the workflow completed before the approval step. This violates the invariant that every run suspends at the approval step, so the method throws an `IllegalStateException`.

### Deciding a run

The method `decide` loads the scope, completes the pending response and calls the workflow again:

```java
public ReportRun decide(String runId, ApprovalRequest approval) {
  var scope = workflow.getAgenticScope(runId);
  if (scope == null)
    throw new RunNotFoundException(runId);
  if (!scope.completePendingResponse(ReportWorkflow.APPROVAL,
      approval))
    throw new RunAlreadyCompletedException(runId);
  workflow.run(runId, scope.readState("subject", ""),
      scope.readState("productCode", ""),
      scope.readState("feedback", ""));
  return snapshot(runId, scope, approval.approved()
      ? ReportStatus.APPROVED : ReportStatus.REJECTED);
}
```

The scope answers both error cases. An unknown run has no scope, so the method throws `RunNotFoundException`, which the error handler converts into 404. A run already decided has no pending response under `approval`, so `completePendingResponse` returns false and the method throws `RunAlreadyCompletedException`, which the error handler converts into 409. The library keeps the scope of a completed run, so the scope also provides the draft and the iteration count of the response.

The method `decide(...)` resumes the run by calling the root method `run(...)` again with the run identifier as memory identifier. The library finds the registered scope of that identifier and, as at every call, writes the arguments `subject`, `productCode` and `feedback` into the scope under their names. The method `decide(...)` therefore passes the values that it reads from the scope, so that this write leaves the state of the run unchanged. The library then resumes the sequence at `ApprovalGate`, whose method `ask(...)` now finds the `ApprovalRequest` and returns it, and the sequence completes.

The method `completePendingResponse` replaces the pending response with the `ApprovalRequest` in the scope before the second call to `run`. When that call raises an exception, the scope keeps the `ApprovalRequest`, a repeated decision finds the pending response already completed and receives 409, and the run remains unfinished. A production service would recognize this state and call `run` again, so that `ApprovalGate` finds the stored `ApprovalRequest` and the run completes. This project keeps the simpler method, because `ApprovalGate` is the last step of the sequence and the resumed run calls no model.

### What happens at run time

The following sequence diagram shows both requests on the LangChain4j agentic side. During the first request, the loop runs the writer and the reviewer, the exit condition decides after each iteration, and the approval step suspends the run. During the second request, the library continues at the approval step, and the resumed run calls the model zero times.

{{< gallery cols="1" >}}
06-langchain4j-runtime.png | The run time behaviour of the LangChain4j agentic implementation
{{< /gallery >}}

## Configuration

Both modules run the model `qwen2.5:7b` through Ollama with a temperature of 0. The temperature controls the randomness of the generation, and the value 0 makes the answers of the model as reproducible as the model allows. Both limit each answer to 512 model tokens, the units of text that a model reads and writes, with the Ollama option `num_predict`, which stops a small model that starts to repeat itself. Both enable virtual threads, Problem Details and graceful shutdown.

The Spring AI module configures the Spring AI Ollama starter:

```properties
spring.ai.ollama.base-url=http://localhost:11434
spring.ai.ollama.chat.model=${ollama.model:qwen2.5:7b}
spring.ai.ollama.chat.temperature=0
spring.ai.ollama.chat.num-predict=512
spring.ai.ollama.init.pull-model-strategy=never
spring.http.clients.read-timeout=10m
spring.threads.virtual.enabled=true
spring.mvc.problemdetails.enabled=true
server.shutdown=graceful
```

The property `pull-model-strategy=never` tells Spring AI to use the model already present in Ollama and to skip the download at startup. The property `spring.http.clients.read-timeout` raises the read timeout of the HTTP client that Spring AI uses to call Ollama, because one model call on a CPU can take longer than the default timeout. Spring AI 2.1.0 moved the chat options of Ollama from `spring.ai.ollama.chat.options.*` to `spring.ai.ollama.chat.*`, and the project uses the new keys.

The LangChain4j module configures the LangChain4j Ollama starter for Spring Boot 4:

```properties
langchain4j.ollama.chat-model.base-url=http://localhost:11434
langchain4j.ollama.chat-model.model-name=${ollama.model:qwen2.5:7b}
langchain4j.ollama.chat-model.temperature=0
langchain4j.ollama.chat-model.num-predict=512
langchain4j.ollama.chat-model.timeout=10m
langchain4j.ollama.chat-model.supported-capabilities=\
    RESPONSE_FORMAT_JSON_SCHEMA
spring.threads.virtual.enabled=true
spring.mvc.problemdetails.enabled=true
server.shutdown=graceful
```

The property `supported-capabilities` declares that the Ollama model supports a JSON Schema response format. The starter passes it to the `OllamaChatModel`, and `AiServices` then sends the schema of `Review` with the reviewer request, as the section on structured output explains.

The configuration also accepts the two properties of the review policy, `report.review.threshold` and `report.review.max-iterations`, in both modules. In the LangChain4j module, the maximum must stay at 9 or less, as the section on the exit condition explains.

## The conformance suite

The conformance suite verifies that both implementations fulfil the same contract, which makes the comparison of the two libraries meaningful. Its description covers the tests themselves, the Ollama container in which the model runs, the HTTP client through which the tests call the application, and the results measured on both libraries.

### The tests

The test suite lives in the test jar of `agentic-common` and consists of two abstract test classes. Each implementation module extends both classes, so the same six tests run against each library.

`AbstractReportAgentIT` starts the application on a random port and calls it over HTTP with `RestTestClient`, the HTTP test client of Spring Framework 7. It contains the following tests:

- the test of the blank subject posts a request whose subject is a blank string and expects `400 Bad Request` with the content type `application/problem+json`;
- the test of the unknown run posts a decision for a run identifier that does not exist and expects `404 Not Found` with the content type `application/problem+json`;
- the test of the malformed payload posts a decision whose field `approved` holds the string `maybe` and expects `400 Bad Request`;
- the approval test and the rejection test run the complete workflow against the model.

The approval test starts a run and checks that the status is `AWAITING_APPROVAL`, that the draft contains the specification token `QX7731`, and that the iteration count lies between 1 and the policy maximum. It then approves the run and checks that the status is `APPROVED` and that the draft is unchanged. It finally sends a second decision for the same run and expects `409 Conflict`:

```java
@Test
void startThenApprove_returnsApprovedReportOnce() {
  var started = start();
  assertThat(started.status())
      .isEqualTo(ReportStatus.AWAITING_APPROVAL);
  assertThat(started.draft()).containsIgnoringCase(SPECIFICATION);
  assertThat(started.iterations())
      .isBetween(1, policy.maxIterations());

  var approved = decide(started.runId(),
      new ApprovalRequest(true, "Publish it"));
  assertThat(approved.status()).isEqualTo(ReportStatus.APPROVED);
  assertThat(approved.draft()).isEqualTo(started.draft());

  client.post().uri("/api/v1/reports/{runId}/approval",
          started.runId())
      .contentType(MediaType.APPLICATION_JSON)
      .body(new ApprovalRequest(true, "Again")).exchange()
      .expectStatus().isEqualTo(HttpStatus.CONFLICT);
}
```
The rejection test starts a run, rejects it and checks that the status is `REJECTED`.
Please notice that the tests of the blank subject, the unknown run and the malformed payload need no model call.

`AbstractLoopBoundIT` contains the loop bound test. It starts the application with the property `report.review.threshold=11`, a threshold that no score from 0 to 10 can reach. The policy then rejects every draft until the last iteration, and the test checks that the iteration count equals the policy maximum. This test verifies that both implementations bound the loop with the configured maximum, and its result is independent of the quality of the drafts.

The assertions check properties that hold for every acceptable answer of the model: the presence of the token, the range of the iteration count and the statuses. They avoid any assertion on the wording of the draft, which varies from one model call to the next.

### Ollama in a container

The tests run Ollama in a container started by Testcontainers. The class `OllamaTestSupport` of the test jar starts the container once per Java virtual machine and shares it among all test classes of a module.

The model weighs 4.7 GB, and downloading it for every build would dominate the duration of the build. `OllamaTestSupport` therefore looks for a local Docker image named `agentic-rosetta-ollama:qwen2.5-7b`, which contains Ollama together with the model. When the image exists, the class starts it directly. When the image is absent, the class starts the base image `ollama/ollama`, pulls the model inside the container and saves the container as the new image with the Testcontainers method `commitToImage`. Only the first build on a machine downloads the model.

The two modules connect to the container in two ways. The Spring AI starter provides Testcontainers service connection details for Ollama, so the Spring AI tests declare the container with `@ServiceConnection`, and Spring Boot sets the base URL of the starter from the container:

```java
class SpringAiReportAgentIT extends AbstractReportAgentIT {
  @ServiceConnection
  static OllamaContainer ollama = OllamaTestSupport.container();
}
```

The LangChain4j starter provides no service connection details, so the LangChain4j tests set the base URL with `@DynamicPropertySource`:

```java
class LangChain4jReportAgentIT extends AbstractReportAgentIT {
  @DynamicPropertySource
  static void ollama(DynamicPropertyRegistry registry) {
    registry.add("langchain4j.ollama.chat-model.base-url",
        OllamaTestSupport::baseUrl);
  }
}
```

### The HTTP client of the tests

A run that reaches the approval step takes between 40 seconds and several minutes on a CPU, so the HTTP client of the tests needs a long read timeout. The Spring AI starter brings Reactor Netty to the class path, and in its presence `RestTestClient` uses a Reactor Netty request factory with a read timeout of 10 seconds. The test configuration `SlowModelClientConfiguration` of the test jar therefore declares a `RestTestClient` bean built on the request factory of the JDK HTTP client, with a read timeout of 10 minutes:

```java
@Bean
RestTestClient restTestClient(WebApplicationContext context) {
  var requestFactory = new JdkClientHttpRequestFactory();
  requestFactory.setReadTimeout(Duration.ofMinutes(10));
  return RestTestClient.bindToServer(requestFactory)
      .uriBuilderFactory(LocalTestWebServer.get(context)
          .uriBuilderFactory())
      .build();
}
```

Both abstract test classes import this configuration, so both modules use the same client.

### Results

All six tests pass on both libraries. The measurements of the following table come from builds with Java 25 on an 11th generation Intel Core i7 processor, model 1165G7, with 8 logical cores, 32 GB of memory and no GPU.

| Measure | Spring AI Agent | LangChain4j agentic |
|---|---|---|
| Tests passed | 6 of 6 | 6 of 6 |
| Duration of the five tests of `AbstractReportAgentIT` | 128 s | 104 s |
| Duration of the loop bound test | 116 s to 119 s | 85 s to 86 s |
| Main code lines of the module, without blank lines, imports and package declarations | 112 | 137 |
| Jars packaged in the executable jar | 111 | 53 |
| Size of the executable jar | 52.2 MB | 27.9 MB |

The durations shown in the table above come from three complete builds of version 1.0.4, run one after the other with `./mvnw clean verify` on the same machine, dedicated to the builds. Each cell gives the shortest and the longest duration of the three builds, rounded to the second, or a single value when the three durations round to the same second. The complete build, with both modules and their six tests each, takes between 7 min 18 s and 7 min 25 s.

Both modules use the same model with the same settings, a temperature of 0 and a limit of 512 generated tokens, so the durations depend on the number of model calls of each run and on the length of the prompts of these calls. Compared to LangChain4j, the Spring AI implementation takes between 35 % and 40 % longer for the loop bound test and about 23 % longer for the five tests of `AbstractReportAgentIT`, and this difference is the same in the three builds. A likely cause lies in the registration of the tool. Spring AI Agent registers the tools on the agent, so every model call of the run, including the structured calls of the reviewer, carries the description of `productSpec`, and the reviewer may call the tool before it answers. LangChain4j agentic gives the tool to the writer alone, so the prompts of the reviewer are shorter and the reviewer answers directly. The measurements give the duration of each test class, which quantifies the difference without attributing it to one of these effects.

The line of code number counts the Java lines of code of each implementation module, ignoring comments, blank lines and imports. The LangChain4j module shows  more lines of code because it declares one interface per agent, while the Spring AI module defines its nodes as lambdas in one constructor.

The LangChain4j agentic module packages fewer libraries than the Spring AI Agent module: its executable jar contains 53 libraries against 111, fewer than half as many. Its executable jar is also smaller: it weighs 27.9 MB against 52.2 MB, which is 47 % less. The jar number counts the libraries that Spring Boot packages in the executable jar of each application. Spring AI brings Reactor, Reactor Netty and the Spring AI model abstractions. Additionally, Spring AI Agent comes with its graph and checkpoint modules. LangChain4j agentic depends only on LangChain4j core, without any other additional jar, except the LangChain4j Ollama starter and the Ollama client. The size of the executable jar is the size of the file that the build produces in the directory `target` of the module.

The two executable jars share 42 libraries, which weigh 21.8 MB and comprise Spring Boot, Spring Framework, the embedded Tomcat server, Hibernate Validator and Jackson 3. The following table groups the libraries that only one of the two jars contains, with the size that these libraries occupy in the jar.

| Libraries specific to one jar | Libraries | Size |
|---|---|---|
| Spring AI Agent: Netty QUIC classes and native libraries for five combinations of operating system and processor | 6 | 12.6 MB |
| Spring AI Agent: other Netty modules | 19 | 5.0 MB |
| Spring AI Agent: Reactor and Reactor Netty | 3 | 3.3 MB |
| Spring AI Agent: JTokkit | 1 | 3.3 MB |
| Spring AI Agent: JSON Schema, ANTLR, StringTemplate and other libraries | 13 | 1.9 MB |
| Spring AI Agent: Spring Framework WebFlux, Messaging and related modules | 5 | 1.7 MB |
| Spring AI Agent: Spring AI and Spring AI Agent modules | 21 | 1.5 MB |
| Spring AI Agent: Micrometer | 1 | 1.0 MB |
| LangChain4j agentic: Jackson 2, core and databind | 2 | 2.3 MB |
| LangChain4j agentic: LangChain4j modules | 7 | 2.0 MB |
| LangChain4j agentic: Apache OpenNLP | 1 | 1.4 MB |
| LangChain4j agentic: Mutiny Zero | 1 | 0.1 MB |

The Ollama starter of Spring AI depends on `spring-boot-starter-webclient`, whose module `reactor-netty-http` depends on the HTTP/3 codec of Netty. This codec brings the QUIC native libraries for Linux, macOS and Windows, so the HTTP/3 support of Reactor Netty accounts for 12.6 MB, which is more than half of the difference of 24.4 MB between the two jars. The chat client of Spring AI brings JTokkit, a tokenizer that estimates the number of tokens of a text. LangChain4j relies on Jackson 2, so its jar contains Jackson 2 beside the Jackson 3 of Spring Boot 4, and the module `langchain4j` brings Apache OpenNLP, which its document splitters use.

## The differences, discussed

The two implementations fulfil the same contract and pass the same tests, and the code that achieves this result reveals how the two libraries differ. The comparison examines the programming model, the state of the run, the loop and its bound, suspension and resumption, persistence and completed runs, tools and structured output, testing support, and a behavior of the model observed during the tests.

### The programming model

Spring AI Agent expresses the workflow as code. The graph builder lists the nodes and the edges explicitly, the loop is a conditional edge that points back to an earlier node, and the pause is a node like any other. A reader sees the complete control flow in one method. The price of this explicitness is that the application writes the steps itself: the writer node and the reviewer node each contain their own tool calling loop, and the conversation must be reset in each node.

LangChain4j agentic expresses the workflow as declarations. The annotations describe what each agent does, and the library derives the control flow: the sequence, the loop and the suspension. The agent methods contain no code, because `AiServices` performs the prompt filling, the tool calling loop and the conversion of the answer. The price of this conciseness is that the control flow is spread over several interfaces and a helper object, and that its exact semantics, such as the moment at which the exit condition runs, come from the documentation of the annotations.

### The state of the run

Spring AI Agent carries the state of the run in the values that flow along the edges. The project defines the record `Note`, and each node returns a new `Note`. The types of the graph are checked by the compiler: an edge between two nodes whose types differ fails to compile unless it is a transforming edge.

LangChain4j agentic carries the state of the run in the agentic scope, a map of named values. The agents read and write the scope by name, through `@V` parameters and output keys. The names are strings, so a misspelled name produces a `MissingArgumentException` at run time.

### The loop and its bound

In Spring AI Agent, the loop is a conditional edge whose predicate calls the `ReviewPolicy`. The iteration count is a field of `Note`, incremented by `withDraft`. The predicate has access to everything, because the complete state flows into it. The order of declaration of the outgoing edges of `review` determines which edge the walker tests first.

In LangChain4j agentic, the loop is a `@LoopAgent` whose exit condition calls the `ReviewPolicy`. The library counts the iterations and injects the count with `@LoopCounter`. The exit condition is also the place where the implementation writes the feedback, the iteration count and the grounded draft into the scope, because it is the one method that runs at the end of each iteration with access to the scope. The bound `maxIterations` of the annotation is a compile time constant, so the configurable maximum lives in the policy, within the limit of the annotation bound.

### Suspension and resumption

Both libraries suspend a run with an exception and resume it in a later call without any model call. The mechanisms differ in three ways.

The first difference concerns what is saved. `CheckpointFeature` saves a checkpoint after every node, including the conversation, and resumes after the last completed node. LangChain4j agentic saves the scope and the position of the sequence after every sub agent, and resumes at the sub agent that suspended.

The second difference concerns the resume call. Spring AI Agent offers a dedicated method, `resumeResult(...)`, which takes the decision as a typed resume value. LangChain4j agentic resumes by a second call to the root method with the same memory identifier, after the application has completed the pending response in the scope. The root method requires the inputs of the run, which the library writes into the scope at every call, so the application passes the values that the scope already holds.

The third difference concerns the pause step. The interrupt node of Spring AI Agent is a library node that consumes its resume value. The human in the loop method of LangChain4j agentic is application code that runs twice per run and must be idempotent, and it returns a class from an internal package of the library.

### Persistence and completed runs

Spring AI Agent ships two checkpoint stores, in memory and in files, and deletes the checkpoints of a completed run. The library therefore answers the same way for an unknown run and for a completed run, and the application keeps its own registry of runs to distinguish 404 from 409 and to provide the draft of the response.

LangChain4j agentic ships the store interface only, and keeps the scope of a completed run in its registry. The scope alone distinguishes 404 from 409 and provides the draft of the response. The store is registered through a static setter, which each workflow reads at its first call.

### Tools and structured output

Spring AI Agent sends all the tools of the agent with every model call of every node. The reviewer node therefore handles tool calls even though only the writer needs the tool. The tools are Spring beans, registered on the agent builder.

LangChain4j agentic gives each agent its own tools, through the `@ToolsSupplier` method of its interface. The reviewer has no tool. The tool objects are created by a static method, outside the Spring context, so a tool that needs Spring beans requires another way of construction.

For structured output, Spring AI Agent appends format instructions with a JSON Schema to the prompt and parses the text of the reply. LangChain4j sends the JSON Schema as the response format of the request when the model declares the capability, which lets Ollama constrain the generation to the schema.

### Testing support

The Spring AI starter integrates with the service connections of Spring Boot, so its tests declare the Ollama container with one annotation. The LangChain4j starter requires a dynamic property for the base URL. The difference is small, and it comes from the Spring Boot starters.

### A behavior of the model

With `qwen2.5:7b`, the second writer pass on the LangChain4j side sometimes answered without calling the tool and invented a specification token. The shared review policy treats such a draft as unacceptable before the last iteration, and both implementations publish the latest grounded draft. This behavior belongs to the model, which receives the same prompt from both libraries, and it shows why a workflow that depends on tool results needs a deterministic check of those results.

## Running the project

The project requires Java 21 or later and Docker. Its source code is available in the GitHub repository [https://github.com/nicolasduminil/java-ai-agentic-rosetta](https://github.com/nicolasduminil/java-ai-agentic-rosetta). The Maven wrapper downloads Maven 3.9.16. The following command builds both modules and runs the conformance suite. The first run builds the Ollama image with the model, which downloads 4.7 GB:

```bash
./mvnw verify
```

To run one implementation against a local Ollama, start Ollama with Docker Compose, pull the model, build the project and start the module:

```bash
docker compose up -d
docker compose exec ollama ollama pull qwen2.5:7b
./mvnw install -DskipTests
./mvnw -pl agentic-spring-ai-boot spring-boot:run
```

When Ollama already runs on the machine, listens on port 11434 and holds the model `qwen2.5:7b`, the application uses it directly, so the two `docker compose` commands are unnecessary. Running them in that case fails with the error `address already in use`, because that Ollama already occupies port 11434.

Then start a run and decide it, replacing `<runId>` with the identifier returned by the first request:

```bash
curl localhost:8080/api/v1/reports \
  -H 'Content-Type: application/json' \
  -d '{"subject":"a smart thermostat","productCode":"X100"}'

curl localhost:8080/api/v1/reports/<runId>/approval \
  -H 'Content-Type: application/json' \
  -d '{"approved":true,"comment":"Publish it"}'
```

The module `agentic-langchain4j-boot` starts the same way, and answers the same requests.

The project also contains a CircleCI pipeline. It runs on a machine executor, which provides the Docker daemon that Testcontainers needs. It builds the Ollama image with the model in a dedicated step and then runs `./mvnw verify`.

## Conclusion

Spring AI Agent and LangChain4j agentic implement the same evaluator loop with human approval, on the same runtime, with the same model, and pass the same tests. Both suspend a run between two HTTP requests and resume it without calling the model again.

Spring AI Agent offers an explicit, typed graph, built in Java code, with checkpoints that the library writes and stores. It suits developers who want to see and control every transition of a workflow, and who accept writing the tool calling loop and managing the conversation in each node. Its version number, 0.8.0, and its incubating Maven group indicate that its API can still change.

LangChain4j agentic offers a declarative model in which annotated interfaces describe the agents and the library derives the control flow. Each agent is a method declaration without a body, although the module as a whole counts more lines because of its interfaces. The library gives each agent its own tools, at the cost of string named state and of conventions that the developer must know, such as the idempotent human in the loop method and the static registration of the store. Its application packages 53 libraries against 111 for Spring AI Agent, and its executable jar weighs 27.9 MB against 52.2 MB, about half the size. Its beta version number also indicates that its API can still change.

The project shows that the two libraries offer the same capabilities for this use case, and that the choice between them is a choice of programming model. Both libraries cover the patterns that an agentic application needs today, and the conformance suite makes it possible to verify that claim again with each new version of either library.

This project follows the method of the book *Java AI Frameworks*, by the author of this article, which is available as an ebook on [Leanpub](https://leanpub.com/javaaiframeworks) and as a paperback on [Amazon](https://www.amazon.com/dp/B0HR1T5S4B).
