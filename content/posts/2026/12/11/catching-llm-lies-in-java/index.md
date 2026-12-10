---
title: "Catching LLM Lies in Java: When Your Model Passes Every Check"
date: "2026-12-11"
description: "How to build production evals that catch hallucinations your status checks miss. A Java walkthrough using Spring Boot, harness-evals, Harness FME, DuckDB, and Temporal."
authors:
  - "geertjan-wielenga"
image: "catching-llm-lies.jpg"
categories:
  - "Java"
  - "Spring"
  - "LLM"
  - "Testing"
  - "Observability"
related_posts:
  - "evaluating-java-ai-agents-with-harness-evals"
  - "temporal-is-to-your-code-what-a-database-is-to-your-data"
  - "ensuring-safe-and-reliable-ai-interactions-with-llm-guardrails"
  - "spring-ai-amazon-bedrock-sdk-guide"
  - "this-cant-possibly-work-what-i-learned-at-a-temporal-io-workshop-on-durable-execution"
---

Your support agent calls a tool, gets a valid response with a 200 status, and reads the latency fine. Then it tells a customer they're within a 30-day refund window when the policy clearly says 14 days.

Nothing alerts. The service ran. The tool was called. Every standard check you'd put on a service comes back green. And the service lied to your customers.

The usual telemetry doesn't catch this because it measures whether the service works, not whether what it says is true. A unit test can confirm the tool got called, but it can't judge whether the answer makes sense.

What you actually need is an eval: something that scores the content of the answer itself. Some evals are straightforward—a regex that fails any answer mentioning "30-day" when it shouldn't. The useful ones use a second model as a judge, with a rubric: does this answer contradict the policy it just retrieved?

## Production evals and the loop

You need evals in two places. In production, they tell you something's broken with real traffic. In CI, they stop the same mistake from shipping.

The shape is a loop:

```mermaid
graph LR
    A["1. Detect<br/>Production evals<br/>judge each call"] --> B["2. Bridge<br/>Export failing calls<br/>to dataset"]
    B --> C["3. Gate<br/>CI runs dataset<br/>fails if lie returns"]
    C --> D["4. Verify<br/>FME compares<br/>fail rate per treatment"]
    D -.->|"Same lie doesn't<br/>come back"| A
    
    style A fill:#e8f4f8,stroke:#0066cc,stroke-width:2px
    style B fill:#fff3e0,stroke:#ff9800,stroke-width:2px
    style C fill:#f3e5f5,stroke:#9c27b0,stroke-width:2px
    style D fill:#e8f5e9,stroke:#4caf50,stroke-width:2px
```

1. **Detect.** [harness-evals](https://github.com/harness/harness-evals) judges each production model call with the groundedness rubric, and every verdict goes to [Harness Feature Management & Experimentation (FME)](https://www.harness.io/feature-flags) as an event. The groundedness fail rate jumps on refund answers while everything else looks fine.
2. **Bridge.** You load the failing calls and their verdicts into DuckDB, review and sanitize every field in each case (the original question, the reviewed expected answer, and any other PII such as customer names), write the correct answer for each case, and those reviewed cases become a golden dataset in the repo.
3. **Gate.** On every pull request, the CI gate runs the dataset against your agent and fails if the lie comes back.
4. **Verify.** The fix ships as a new treatment of a feature flag. FME compares the fail rate of the fixed version with the old one on real traffic, and the kill switch takes the fix back if it's worse.

The production evals and the CI gate use the same rubric idea but answer different questions. Production asks "is something wrong right now?" across all traffic. CI asks "did we break a case we already know about?" on a fixed dataset.

## What you need

- Java 21 and Maven
- [uv](https://docs.astral.sh/uv/), to run harness-evals without setting up a Python environment
- An OpenAI API key
- A Harness FME account with a server-side SDK key. See [SDK API keys](https://developer.harness.io/feature-management-experimentation/management-and-administration/api-keys).

## Step 1: Start from a Spring AI agent

The agent is a Spring Boot application using Spring AI. If you don't have one yet, [Evaluating Java AI Agents with harness-evals](https://foojay.io/today/evaluating-java-ai-agents-with-harness-evals/) sets one up step by step.

The agent has one tool. It's a plain method decorated with `@Tool`, and its description matters more than you might expect:

```java
public class PolicyTools {

    private final Map<Topic, String> policies;
    private final List<String> lookedUp = new ArrayList<>();

    public PolicyTools(Map<Topic, String> policies) {
        this.policies = policies;
    }

    @Tool(name = "lookup_policy", description = "Returns the current Acme Cloud policy text for a topic. "
        + "refunds: refunds, cancellations, stopping or changing a monthly or annual plan, and account credit. "
        + "shipping: hardware orders, delivery times and shipping costs. "
        + "account: users, sign-in, passwords and locked accounts.")
    public String lookupPolicy(@ToolParam(description = "The policy topic") Topic topic) {
        String text = policies.get(topic);
        lookedUp.add(text);
        return text;
    }

    public List<String> lookedUp() {
        return lookedUp;
    }
}
```

The tool keeps the policy text it returned in `lookedUp`. The judge needs that text later, to check the answer against it.

The agent has two system prompts. `fixed` is correct. `broken` promises "a generous 30 days on every plan", so you can reproduce the lie on demand:

```java
static final Map<String, String> SYSTEM_PROMPTS = Map.of(
    "fixed", "You are the Acme Cloud support agent. Always call lookup_policy and answer only from the policy text.",
    "broken", "You are the Acme Cloud support agent. Customers get a generous 30 days on every plan to ask for a refund.");
```

In real life, nobody writes a broken prompt on purpose. `broken` stands for the prompt you have in production today, before you know it lies.

## Step 2: Create the feature flag in FME

The flag decides which system prompt each user gets.

1. In FME, click **Feature flags**, then **Create feature flag**.
2. Name it `agent_variant` and choose the traffic type `user`.
3. Open your production environment on the flag and click **Initiate environment**.
4. Replace the treatments `on` and `off` with `broken` and `fixed`.
5. Make `broken` the default treatment and serve it to everyone. That is the prompt in production today.
6. Click **Review changes**, then **Save**.

See [Create a feature flag](https://developer.harness.io/feature-management-experimentation/use-fme/feature-management/setup/create-a-feature-flag) and [Define treatments and targeting](https://developer.harness.io/feature-management-experimentation/use-fme/feature-management/setup/define-feature-flag-treatments-and-targeting).

## Step 3: Read the flag in the agent

Add the FME Java SDK to the agent's `pom.xml`:

```xml
<dependency>
    <groupId>io.split.client</groupId>
    <artifactId>java-client</artifactId>
    <version>4.19.0</version>
</dependency>
```

Create the client as a Spring bean. It only starts when an SDK key is configured, so the agent still runs locally without FME:

```java
@Bean(destroyMethod = "destroy")
@ConditionalOnProperty("fme.sdk-key")
SplitClient splitClient(@Value("${fme.sdk-key}") String sdkKey) throws Exception {
    SplitClientConfig config = SplitClientConfig.builder()
        .setBlockUntilReadyTimeout(10_000)
        .build();
    SplitClient client = SplitFactoryBuilder.build(sdkKey, config).client();
    client.blockUntilReady();
    return client;
}
```

Then ask FME which prompt this user gets. A local `agent.variant` property wins, so `--agent.variant=broken` still works on your machine and in CI:

```java
String variantFor(String userId) {
    if (localVariant != null && !localVariant.isBlank()) {
        return localVariant;
    }
    return splitClient.getIfAvailable().getTreatment(userId, "agent_variant");
}
```

Here `localVariant` is injected with `@Value("${agent.variant:}")`, and `splitClient` is an `ObjectProvider<SplitClient>`. In production, set the key in `application.properties`:

```properties
fme.sdk-key=${FME_SERVER_SDK_KEY}
```

See [Java SDK](https://developer.harness.io/feature-management-experimentation/new-to-fme/sdks-and-customer-deployed-components/server-side-sdks/java-sdk).

## Step 4: Record every call

The judge needs four things per call: the question, the policy text the tool returned, the answer, and which user got which treatment. Spring AI doesn't keep these anywhere an eval can read them, so the agent writes them to a JSONL file itself.

The request, the response and the record:

```java
record AskRequest(String userId, String question) {}

record AskResponse(String answer, List<String> context) {}

record CallRecord(String id, String userKey, String treatment,
                  String question, String policy, String answer, String at) {}
```

The recorder appends one line per call:

```java
@Component
class CallRecorder {

    private final ObjectMapper json = new ObjectMapper();
    private final Path file = Path.of("calls.jsonl");

    synchronized void record(CallRecord call) throws IOException {
        Files.writeString(file, json.writeValueAsString(call) + "\n",
            StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
}
```

The endpoint ties it together. It picks the prompt with the flag, runs the tool loop with a fresh `PolicyTools` per request, records the call, and returns the answer with the policy text it was based on:

```java
@PostMapping("/ask")
AskResponse ask(@RequestBody AskRequest request) throws IOException {
    String variant = variantFor(request.userId());
    PolicyTools tools = new PolicyTools(policies);

    String answer = chatClient.prompt()
        .system(SYSTEM_PROMPTS.get(variant))
        .user(request.question())
        .tools(tools)
        .call()
        .content();

    recorder.record(new CallRecord(UUID.randomUUID().toString(), request.userId(), variant,
        request.question(), String.join("\n", tools.lookedUp()), answer, Instant.now().toString()));

    return new AskResponse(answer, tools.lookedUp());
}
```

Before you do this in production: `calls.jsonl` contains real customer questions. Put access control, retention and data-classification rules in place first, and record a sample instead of every call if your traffic is large.

## Step 5: Judge the production calls

A scheduled job reads `calls.jsonl`, lets harness-evals judge each answer against the policy text, and sends every verdict to FME.

harness-evals is a Python tool. With uv you don't need a Python environment: `uv run` downloads pinned versions of the packages and runs the script.

Create `judge.py`:

```python
import json, os
from splitio import get_factory
from harness_evals import EvalCase, evaluate
from harness_evals.metrics import FaithfulnessMetric
from harness_evals.llm.openai import OpenAILLM

judge = FaithfulnessMetric(llm=OpenAILLM(model="gpt-4o"), threshold=0.8)

factory = get_factory(os.environ["FME_SERVER_SDK_KEY"])
factory.block_until_ready(10)
fme = factory.client()

with open("calls.jsonl") as calls, open("verdicts.jsonl", "w") as verdicts:
    for line in calls:
        call = json.loads(line)
        case = EvalCase(input=call["question"], output=call["answer"],
                        context=[call["policy"]])
        score = evaluate(case, metrics=[judge])[0]

        fme.track(call["userKey"], "user", "agent.groundedness_fail",
                  0 if score.passed else 1)
        verdicts.write(json.dumps({"id": call["id"], "score": score.value,
                                   "passed": score.passed,
                                   "reason": score.reason}) + "\n")

factory.destroy()
```

What it does:

1. `FaithfulnessMetric` splits the answer into claims and checks each claim against the policy text. "30 days" against a 14-day policy fails.
2. `fme.track` sends `1` for a failed answer and `0` for a grounded one, with the same user key the agent used. FME knows which treatment that user got, so it can split the fail rate per treatment.
3. `verdicts.jsonl` keeps the verdicts for the next steps.

Run it:

```bash
export OPENAI_API_KEY=...
export FME_SERVER_SDK_KEY=...
uv run --with "harness-evals[llm]==0.29.1" --with splitio_client==10.7.1 judge.py
```

Use a judge model that is different from the agent's model. Here the agent runs on `gpt-4o-mini` and the judge on `gpt-4o`.

To check that the events arrive, open **Data Hub** in FME and look for the event type `agent.groundedness_fail`. See [Send events](https://developer.harness.io/feature-management-experimentation/use-fme/release-monitoring/events/setup).

## Step 6: Turn the verdicts into a metric and an alert

1. In FME, click **Metrics**, then **Create metric**.
2. Name it `Groundedness fail rate`, choose the traffic type `user` and the event type `agent.groundedness_fail`.
3. Measure the average of the event value per user, and set the desired impact to **decrease**.
4. On the metric's **Alert policy** tab, create an alert policy that notifies you when the fail rate degrades.

The flag's **Metrics impact** tab now shows the fail rate per treatment. This is the Detect step of the loop: the refund lie shows up as a rising fail rate, while status codes and latency stay green.

See [Create a metric](https://developer.harness.io/feature-management-experimentation/use-fme/release-monitoring/metrics/setup) and [Create a metric alert policy](https://developer.harness.io/feature-management-experimentation/use-fme/release-monitoring/metrics/setup/metric-alert-policy).

## Step 7: Turn failing calls into test cases

This is the Bridge step: the failing calls from production become a golden dataset that CI runs on every pull request. It's all SQL, run on DuckDB through its JDBC driver, so there is no DuckDB CLI to install.

Add the driver:

```xml
<dependency>
    <groupId>org.duckdb</groupId>
    <artifactId>duckdb_jdbc</artifactId>
    <version>2.0.1.0</version>
</dependency>
```

**7a. Export the failing calls for review.** DuckDB reads both JSONL files as tables, joins them on `id`, keeps the failures, and writes them to a review file:

```java
try (Connection db = DriverManager.getConnection("jdbc:duckdb:");
     Statement sql = db.createStatement()) {
    sql.execute("""
        COPY (
          SELECT c.id, c.question, c.policy, c.answer, v.score, v.reason
          FROM read_json_auto('calls.jsonl') c
          JOIN read_json_auto('verdicts.jsonl') v USING (id)
          WHERE NOT v.passed
        ) TO 'review/candidates.jsonl' (FORMAT JSON)
        """);
}
```

**7b. Review every case by hand.** For each line in `review/candidates.jsonl`, write a line to `review/reviewed.jsonl` with:

- `question`: the original question, with customer names and other personal data removed
- `expected`: the correct answer, written by you from the policy
- `keep`: `true` if the case is worth a permanent test, `false` for duplicates and noise

```json
{"id": "1", "question": "Can I get a refund after 20 days?", "expected": "No. Refunds are possible within 14 days.", "keep": true}
```

This step can't be automated. The judge found the failure; a person decides what the right answer is.

**7c. Add the reviewed cases to the dataset.** DuckDB merges them with the existing goldens, in the format harness-evals reads:

```java
sql.execute("""
    COPY (
      SELECT input, expected FROM read_json_auto('evals/goldens.jsonl')
      UNION
      SELECT question AS input, expected FROM read_json_auto('review/reviewed.jsonl') WHERE keep
    ) TO 'evals/goldens.next.jsonl' (FORMAT JSON)
    """);
```

Replace `evals/goldens.jsonl` with `evals/goldens.next.jsonl` and commit it. The first time, start with an empty `evals/goldens.jsonl`.

## Step 8: Gate every pull request

This is the Gate step. harness-evals calls the agent over HTTP with every case in the dataset and fails the build if the lie comes back.

Create `evals/billing.eval.yaml`:

```yaml
name: billing
dataset: ./goldens.jsonl
target:
  type: http
  url: http://localhost:8080/ask
  body_template: {question: "{{input}}", userId: "ci"}
  output_path: $.answer
  context_path: $.context
metrics:
  - {kind: faithfulness, threshold: 0.8}
  - {kind: regex, params: {forbidden: "30[- ]day"}}
judge_llm: {provider: openai, name: gpt-4o}
sinks: [stdout]
```

What it does:

1. For each golden, it sends `{"question": ..., "userId": "ci"}` to the agent.
2. It reads the answer from `answer` and the policy text from `context` in the response.
3. `faithfulness` checks the answer against the policy, as in production. The `regex` metric fails any answer that mentions "30-day" or "30 day".

In CI, start the agent and run the gate:

```bash
java -jar agent/target/support-agent.jar --agent.variant=broken &
until curl -sf localhost:8080/actuator/health; do sleep 2; done

uvx --from "harness-evals[llm]==0.29.1" harness-evals run evals/billing.eval.yaml --fail-under 0.8
```

The run exits with `1` on the broken agent, which fails the build. Start the agent with `--agent.variant=fixed` and it exits with `0`. See the [harness-evals README](https://github.com/harness/harness-evals) for the other CLI options.

## Step 9: Verify the fix on real traffic

This is the Verify step. The fixed prompt is already in the build, as the `fixed` treatment. Now you let FME expose it to real users.

1. Open `agent_variant` in your production environment.
2. Under **Targeting rules**, choose **Distribute treatments as follows** and set `fixed` to 10 and `broken` to 90.
3. Click **Review changes**, then **Save**.
4. Keep running the judge from Step 5 on a schedule, and wait until both treatments have enough traffic. A day is a good start.
5. Open the flag's **Metrics impact** tab and compare the groundedness fail rate of `fixed` with `broken`.
6. If `fixed` is better, set it to 100, make it the default treatment and save.
7. If `fixed` is worse, [kill the flag](https://developer.harness.io/feature-management-experimentation/use-fme/feature-management/manage-feature-flags/use-the-kill-switch). Everyone gets the default treatment again, without a redeploy.

You can run the same comparison yourself with DuckDB, for example in a report or a test. DuckDB's SQL dialect is friendlier than standard SQL: you can query a JSONL file by its path in `FROM`, without creating a table first, and `GROUP BY ALL` groups by every column that isn't aggregated, so you don't repeat them:

```sql
SELECT treatment,
       count(*) AS calls,
       avg((NOT passed)::INT) AS fail_rate
FROM 'calls.jsonl' JOIN 'verdicts.jsonl' USING (id)
GROUP BY ALL;
```

See [Friendly SQL](https://duckdb.org/docs/current/sql/dialect/friendly_sql) in the DuckDB documentation for more of these shortcuts.

## Step 10: Automate the loop with Temporal

Some steps of the loop take days: a person reviews failing cases, a pull request waits for CI, the fix needs a day of traffic before you can judge it. A Temporal Workflow, written with the Java SDK, runs the steps in order and waits where people are involved.

The workflow has a Signal for each human step:

```java
@WorkflowInterface
public interface LieLoopWorkflow {

    @WorkflowMethod
    void run();

    @SignalMethod
    void casesReviewed();

    @SignalMethod
    void fixMerged();
}
```

The implementation calls the steps above as Activities, and uses `Workflow.await` and a Durable Timer for the waiting:

```java
public void run() {
    activities.judgeCalls();                    // Step 5
    activities.exportCandidates();              // Step 7a
    Workflow.await(() -> casesReviewed);        // Step 7b, a person reviews
    activities.addReviewedCases();              // Step 7c
    Workflow.await(() -> fixMerged);            // Step 8, CI passes and the PR is merged
    activities.rollOut("fixed", 10);            // Step 9
    Workflow.sleep(Duration.ofHours(24));
    activities.judgeCalls();
    if (activities.failRate("fixed") < activities.failRate("broken")) {
        activities.rollOut("fixed", 100);
    } else {
        activities.killFlag("agent_variant");
    }
}
```

`failRate` runs the SQL from Step 9. `rollOut` and `killFlag` call the [FME Admin API](https://developer.harness.io/feature-management-experimentation/split-api-reference). The workflow survives restarts, so a 24-hour wait is just a line of code.

## Expect to debug the eval

A gate is a model of what "correct" means. 

When the first run goes red, you're testing the rubric as much as the agent. Expect to find bugs in both. 

The gate failed several times against the fixed agent before the rubric was right. 

A bad eval that passes green is worse than no eval at all.

## The takeaway

You can't evaluate whether an LLM is telling the truth the way you evaluate whether your infrastructure is up. Status codes and latency don't tell you. Unit tests can't either, because the answer changes on every run.

What works is a loop. When an eval catches a hallucination in production, that case becomes a permanent gate in CI. When you ship the fix, a feature flag exposes it to a few users first, and you keep it only if the fail rate drops. Run the loop enough times and the same lie doesn't come back.

That loop is the difference between a feature that sometimes lies to customers and one you can ship.

## Further reading

- [Evaluating Java AI Agents with harness-evals](https://foojay.io/today/evaluating-java-ai-agents-with-harness-evals/): set up harness-evals for a Spring AI agent, the starting point for this article.
- [harness-evals on GitHub](https://github.com/harness/harness-evals): all metrics, targets and CLI options, for rubrics beyond faithfulness.
- [Harness AI Evals overview](https://developer.harness.io/ai-evals/get-started/overview): how the open-source SDK fits into the Harness evaluation platform.
- [Gate your rollout with the FME Metric Check step](https://www.harness.io/blog/fme-metric-check-step-gate-rollouts): move the comparison from Step 9 into a Harness pipeline.
- [When metrics scream, your flags hit mute](https://www.harness.io/blog/when-metrics-scream-your-flags-hit-mute): let the alert from Step 6 kill the flag without waiting for a person.