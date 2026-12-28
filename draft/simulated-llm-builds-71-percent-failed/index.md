---
title: "I simulated 2,000 builds of an unchanged LLM app, and 71% failed"
date: "2026-01-01"
description: "A benchmark of an LLM regression test on a small demo agent: why it failed when nothing had changed, what brought 71% down to 1.3%, and what it still misses."
authors:
  - "fabio-kapsahili"
image: "cover.jpg"
categories:
  - "Testing"
  - "LLM"
  - "Spring"
related_posts:
  - "evaluating-java-ai-agents-with-harness-evals"
  - "flaky-tests-a-journey-to-beat-them-all"
  - "catching-llm-lies-in-java"
---

I maintain [Dokimos](https://github.com/dokimos-dev/dokimos), an open-source library for testing LLM apps in Java and Kotlin. One feature is a regression gate: a test that compares the app with an earlier version of itself, and fails the build when the app got worse.

This kind of check is not special to Dokimos. [Evaluating Java AI Agents with harness-evals](https://foojay.io/today/evaluating-java-ai-agents-with-harness-evals/) shows another one here on Foojay. The question in this article is how often such a test is wrong: how many false positives it gives, and which real problems it misses. To measure that, the Dokimos repository has a benchmark. The app in it is a small demo, made only for this benchmark, and the builds are simulated. The answers come from real models.

## The setup

The demo app is a support agent for an invented small online shop, built with Spring AI. It can look up orders and stock, and both return fake data. The eval dataset has 24 invented customer messages, each with a reference answer and the tool the agent should call. Ten of the messages need no tool.

Two evaluators score every answer from 0 to 1. The first one compares the names of the tools that were called, and passes only at 1. For the second one, another model compares the answer with the reference. This is known as LLM-as-a-judge. It passes from 0.7.

As a JUnit test, it looks like this, shortened to two messages. The code uses Dokimos 1.4.0 (`dokimos-junit` and `dokimos-spring-ai`) and Spring AI 2.1.1 in a project with Spring Boot's dependency management. The imports are left out. `SupportAgent.create(...)` returns the app's `ChatClient`:

```java
class SupportAgentTest {

    @Test
    void agentDidNotGetWorse() {
        Dataset messages = Dataset.builder()
                .addExample(message("Where is order 1001?", "It has shipped and arrives tomorrow.",
                        ToolCall.of("orderStatus", Map.of())))
                .addExample(message("When do I get my refund?", "Within 5 business days."))
                .build();

        Experiment experiment = Experiment.builder()
                .name("support-agent")
                .dataset(messages)
                .task(SpringAiSupport.agentTask(SupportAgent.create(openAi("gpt-6.1-terra"))))
                .evaluators(List.of(
                        ToolCorrectnessEvaluator.builder().build(),
                        LLMJudgeEvaluator.builder()
                                .name("Correct Answer")
                                .criteria("Does the actual output give the customer the same information"
                                        + " as the expected output? Extra politeness is fine."
                                        + " A wrong or missing fact is not.")
                                .evaluationParams(List.of(
                                        EvalTestCaseParam.INPUT,
                                        EvalTestCaseParam.EXPECTED_OUTPUT,
                                        EvalTestCaseParam.ACTUAL_OUTPUT))
                                .threshold(0.7)
                                .judge(SpringAiSupport.asJudge(openAi("gpt-6-luna")))
                                .build()))
                .build();

        assertNoRegression(experiment);
    }

    private static Example message(String text, String reference, ToolCall... expectedCalls) {
        return Example.builder()
                .input("input", text)
                .expectedOutput("output", reference)
                .expectedOutput("toolCalls", List.of(expectedCalls))
                .build();
    }

    private static ChatModel openAi(String model) {
        return OpenAiResponsesChatModel.builder()
                .options(OpenAiResponsesChatOptions.builder()
                        .apiKey(System.getenv("OPENAI_API_KEY"))
                        .model(model)
                        .build())
                .build();
    }
}
```

The first run on your machine writes the baseline: a JSON file with the scores of every message. You commit it, and every later run is compared with it. Without that file, a CI build passes and checks nothing.

To measure the gate, the unchanged agent ran 40 times on every message, and the results were saved. The benchmark then simulates 2,000 builds. Each one draws a baseline and a new run from the saved results and passes them to the gate. The app is the same every time, so every failed build is a false positive: the gate reports a regression that does not exist.

The first version of the gate kept one run of each message and never ran a message again. With these settings, **70.9% of the builds failed.**

## Why unchanged builds fail

The agent itself is good: 94% of its answers passed both evaluators. Only one message failed every time, because the agent is happy to write a homework essay. But a test that compares single runs does not need a bad answer to fail. It reacts when the score of any message drops by more than 0.15, even if the answer still passes.

A few messages are enough for that. Four of the 24 cause most of the false positives. Without them, about 10% of the builds would fail. But you do not know in advance which messages these are.

A lot of this variance comes from the judge. The agent often answered "How long do I have to return something?" with exactly the same text: "You have 30 days to return an item. Sale items cannot be returned." In all recordings together, the judge scored this text 43 times. It gave 0.5, 0.7, 0.8 and 1.0, and it passed the answer 33 times. Of the 152 answers that came up more than once, 15 got scores that were more than 0.15 apart.

The wording of the agent varies too. When a customer wants to return a lamp after six weeks, it nearly always gives the 30-day limit, but then asks for the order number instead of saying no. The judge scored these similar answers anywhere from 0.5 to 1.

If a message gets 1.0 in the baseline and 0.7 in the next build, it looks exactly like a regression. The benchmark sets no temperature for either model. A lower one may help, but that was not measured.

## The fix

Two changes:

1. The baseline holds ten runs per message instead of one. The gate then knows which messages were unstable before anything changed.
2. When a message scores clearly lower, the gate does a recheck: it runs only that message ten more times. It fails the build only if the average is again more than 0.15 lower than in the baseline, and a permutation test shows that the drop is statistically significant. If the scores drop across many messages at once, it fails right away.

After that, the false positive rate was **1.3%**. Neither change is enough alone. With ten baseline runs but no recheck, 54% failed. With the recheck but only one baseline run, it was 12%. The gate then repeats a message at most three times.

Both changes are the default since Dokimos 0.36.0, so the test above already uses them.

## Does it depend on the model?

The benchmark ran twice. The first recording used older models: `gpt-5.4-mini` for the agent and `gpt-4.1-mini` as the judge. The second one, which all other numbers in this article come from, uses `gpt-6.1-terra` and `gpt-6-luna`. The dataset, the evaluators and the settings of the gate stayed the same.

There is also a much simpler idea: compare single runs, but react only when a score drops by more than 0.8. This table shows the false positive rates:

| Gate | Older models | Newer models |
|---|---|---|
| Single runs | 81.9% | 70.9% |
| Single runs, only drops of more than 0.8 | 51.2% | 3.5% |
| Ten baseline runs and a recheck | 1.9% | 1.3% |

The simple idea works well with the newer models. The older agent often made a tool call that was not needed, so the score for its tool calls jumped between 1 and 0. You only know which case yours is after you measure it, and it can change when you switch models. That is why the default is the last row. But if your scores are nearly always close to 0 or 1 and your app is stable, the simple rule may be all you need.

## Does it still catch real problems?

A test that never fails gives no false positives either. So the benchmark also breaks the agent in four ways, with 11 recorded runs per message and 2,000 simulated builds for each:

| Change | Builds that failed |
|---|---|
| Removed the shop rules from the prompt | 100% |
| Removed the order tool | 100% |
| Returned wrong data for a single order | 100% |
| Switched from `gpt-6.1-terra` to `gpt-6-luna` | 55% |

For the wrong order, only the two messages about that order were recorded. The first three breaks are easy to see, because each one makes at least one answer wrong in every run. The simple rule from the last section also caught them every time, and it caught the cheaper model in 47% of the builds.

The cheaper model is harder, and here the gate missed the goal of 80% that was set before the first recording. The model is nearly as good: 93% of its answers passed, compared with 94%. But it failed "When do I get my refund?" in 5 of 11 runs. Four times, it asked for an order number instead of saying that refunds take five business days. Once, the answer was right, but it made a needless tool call. When the gate noticed the wrong refund answer, it printed this (the percentages are rounded):

```
Eval gate FAILED: pass rate 95% -> 88% (-7 pts).
Regressed cases: item-21 Correct Answer 1->0 (When do I get my refund?)
```

The overall pass rate says little here. It moves by a few points between builds anyway, and over all recorded runs the two models are only about one point apart. Comparing message by message found the broken answer, but only in about every second build.

Treat the 55% as a rough number, because the sample is small. It rests on only 11 recorded runs of this message, and a 95% confidence interval for 6 of 11 goes from roughly 25% to 80%. The result depends almost only on which of them a build draws first. In two of the six runs that led to a failure, the first answer was even right, and only a lower score from the judge started the recheck. Also, `gpt-6-luna` is the judge as well, so in this case it scores its own answers.

## False negatives

The refund answer is an example of a general weakness: a change that makes an answer wrong only some of the time. The benchmark also simulates this for one message about an order. The table shows how many builds failed and named that message. An earlier version of the gate kept only five baseline runs:

| The answer is wrong in | Five baseline runs | Ten baseline runs | Single runs, only drops of more than 0.8 |
|---|---|---|---|
| 30% of its runs | 1% | 7% | 30% |
| 50% of its runs | 12% | 35% | 50% |
| 70% of its runs | 46% | 68% | 70% |
| 90% of its runs | 89% | 90% | 90% |

This is the trade-off: fewer false positives, but more false negatives. If an answer goes wrong in half of the runs, a single build usually lets it through. The build first runs the message once, and if that answer happens to be right, nothing looks wrong. If it is wrong, the ten extra runs can still show too little evidence. The simple rule finds more here, because it never asks twice. It cannot see a score that drops by 0.8 or less. With the older models, the simple rule found just as many wrong answers, but half of the unchanged builds failed too.

For the answers that matter most, use a separate test that runs them several times and accepts no mistake.

## Cost

Checking again costs extra calls. An unchanged build made about 7 extra agent runs on top of the first 24, and 19 with the older models. Writing the baseline takes ten runs of each message instead of one. For this small agent, one run cost less than a tenth of a cent, including the judge.

## Takeaways

You can use all of this without Dokimos:

- Before you trust a test like this, run it many times on an app that did not change, and count how often it fails.
- Score the same answer several times. If the scores differ, your judge adds variance that no better prompt for the agent will remove.
- Store several runs in the baseline, and run a message again before you fail the build. Do both. Each one alone still left many false positives.
- Compare message by message. The average can hide a broken answer.
- Measure again when you switch models.

## Limitations

This is one small demo app with invented messages and one model provider. No real project or real customers are behind these numbers, so expect other ones for your app.

The results depend on the messages. To see how much, the benchmark resampled the dataset 200 times with replacement, so a set can contain a message more than once. This is called bootstrapping. For 90% of these sets, the 71% was between 38.5% and 88%, and the 1.3% between 0% and 3%.

Each simulated build also drew a new baseline, but a real project keeps one. When the benchmark kept one baseline for many builds, 87% of the baselines had a false positive rate below 2%. But for about 4% of them, it was above 5%, and for the worst one 61%. If a message keeps failing although nothing changed, look at its answers first, because a change that the gate missed earlier looks the same. Then write the baseline again, on the commit it came from.

All runs of a recording were made on the same day. In a real project, the baseline gets older, and the model behind the API can change.

The simple rule with 0.8 was added after the results were known, so treat its numbers as a hint. The default of ten baseline runs was chosen after the recording with the older models. The newer recording did not influence it.

The agent, the saved results and the simulations are in the [benchmark folder on GitHub](https://github.com/dokimos-dev/dokimos/tree/master/benchmarks/regression-gate). You can repeat the simulations without an API key, or change the agent and record your own runs.

To try the gate on your own app, start with the [Dokimos quickstart](https://dokimos.dev/getting-started/quickstart).
