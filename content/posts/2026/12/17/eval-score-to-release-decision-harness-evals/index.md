---
title: "From Eval Score to Release Decision: harness-evals in a Harness Pipeline"
date: "2026-12-17"
description: "How to build production evals into a release pipeline. Scoring in CI, baselines tied to production, continuous verification after deploy, and rollback on groundedness."
authors:
  - "geertjan-wielenga"
image: "eval-score-release-decision.jpg"
categories:
  - "Testing"
  - "DevOps"
  - "Spring"
  - "LLM"
  - "Observability"
related_posts:
  - "evaluating-java-ai-agents-with-harness-evals"
  - "catching-llm-lies-in-java"
  - "ai-driven-testing-best-practices"
  - "opentelemetry-tracing-on-spring-boot-java-agent-vs-micrometer-tracing"
---

In my previous article, [Evaluating Java AI Agents with harness-evals](https://foojay.io/today/evaluating-java-ai-agents-with-harness-evals/), I took the open-source harness-evals framework and pointed it at a Java agent built with Spring AI. The GitHub Actions example at the end turned evals into something every Java developer already understands: a prompt change, a model swap or a Spring AI upgrade that degrades the agent fails the build, just like a broken unit test.

A failing build catches regressions, but a passing build doesn't mean the agent is ready to release. After CI there are more questions: where the baseline lives, who promotes the build, what happens in production in the first hour, and who rolls it back.

This article covers that release cycle. harness-evals is Apache 2.0 and runs anywhere. Here I bring it into the release pipeline of Harness, the company that published it. That part is not open source, but it builds on the open-source framework.

## What the framework does and what the pipeline does

The table below splits the work between harness-evals and Harness CI/CD.

| Job | Open-source framework (harness-evals) | Release platform (Harness CI/CD) |
| --- | --- | --- |
| Score one run | Metrics return 0.0 to 1.0 against a threshold | — |
| Group results | Correctness, Groundedness, Safety, Trajectory, Performance | Show them per build and per release |
| Fail fast | Exit code 0, 1 or 2; `--fail-under`; `--baseline` | Failure strategy on the step, block promotion |
| Remember last time | `.evals/baseline.json` committed to the repo | Baseline tied to the last released build |
| Watch production | OTel importer and `OtlpSink` | Continuous Verification and rollback |
| Decide | — | Promote, hold or roll back |

harness-evals turns an agent run into scores and does not depend on any vendor. The right-hand column is about release decisions, and those are made in the pipeline.

## Step 1: Run the evals in Harness CI

Start with the same gate as in the GitHub Actions example, as a Run step in a Harness CI stage. A Run step executes any command, and a non-zero exit code fails it, so the exit codes of the harness-evals CLI control the pipeline directly.

A sketch of the stage, for a Maven-built Spring AI agent:

```yaml
- stage:
    name: Build and evaluate agent
    identifier: build_and_eval
    type: CI
    spec:
      execution:
        steps:
          - step:
              type: Run
              name: Build and unit test
              identifier: build
              spec:
                shell: Sh
                command: mvn -B verify
          - step:
              type: Run
              name: Start agent
              identifier: start_agent
              spec:
                shell: Sh
                command: |
                  java -jar target/agent.jar &
                  until curl -sf localhost:8080/actuator/health; do sleep 2; done
          - step:
              type: Run
              name: Evaluate agent
              identifier: evals
              spec:
                shell: Sh
                command: |
                  pip install "harness-evals[llm]"
                  harness-evals run evals/agent.eval.yaml \
                    --fail-under 0.8 \
                    --baseline
```

Keep unit tests and evals in separate steps. A failing JUnit test usually means a bug. A failing eval means a drop in quality that someone may decide to accept. With separate steps you can give each its own failure strategy and see each one separately in the build history.

LLM-judged metrics call a judge model on every run, and that costs money. Run the deterministic metrics (exact match, regex, JSON diff, schema validation) on every commit, and the judged metrics on a smaller golden set or only on the release branch.

So far this is the same gate as in GitHub Actions. The next question is which scores you compare against.

## Step 2: Compare against the build in production

In the open-source setup, `--update-baseline` writes `.evals/baseline.json`, and you commit it. That works, but it puts a release decision in a pull request: whoever refreshes the snapshot decides what "normal" is from now on.

In a release pipeline, the natural baseline is the scores of the build that is currently in production:

1. Every build produces a scores file next to its other artifacts.
2. A build is compared against the scores of the last released build, not against whatever happens to be committed.
3. Only a successful promotion to production moves the baseline forward.

You can set this up today with pipeline artifacts and a couple of Run steps. It is also a place where a platform can add something without changing the framework. harness-evals still compares two files. The pipeline chooses which two.

## Step 3: Score production traffic after the deploy

You write the golden set in CI yourself. Production traffic is different: real questions, tool failures and latency that no golden covers. An agent can pass every golden and still get worse in production. Harness already has a feature for checking a deployment after it goes live: Continuous Verification (CV).

Harness built CV so that engineers don't have to watch dashboards after every deploy. It takes a baseline of metrics and logs before the deployment, compares it with the new version as it receives traffic, and can roll back automatically when the new version is worse. With Argo Rollouts it does this at every canary stage before more traffic goes to the new version. More recently, Harness added AI Verification & Rollback, which asks your observability provider, through an MCP server, which signals matter for the service you just deployed.

harness-evals already supports OpenTelemetry. Its `OtlpSink` exports scores as OTLP metrics and traces, and its OpenTelemetry importer turns GenAI spans into EvalCases. The steps are:

1. The agent emits GenAI spans through OpenTelemetry, as a Spring AI application can.
2. After the canary goes live, a scheduled job imports a sample of those spans as EvalCases and scores them with harness-evals, using the deterministic and cheap metrics.
3. `OtlpSink` exports the scores as metrics to the observability backend you already point CV at.
4. CV treats "groundedness of canary traffic" like it treats error rate or p95 latency: compare with the baseline, promote or roll back.

As in the previous article: Spring AI does not capture prompt and completion content by default. To score production traffic you have to turn that on, and you need access control, retention and data-classification rules in place first.

## Step 4: Choose the judge model

The framework has a `harness` extra that adds the Harness AI Service as an LLM provider, next to the OpenAI and Anthropic options for LLM-judged metrics. In a Harness pipeline this means one less API key to manage.

The rule from the previous article still applies: use a judge model that is different from the model under test.

## The full cycle for a Java team

For a Spring AI or LangChain4j agent, the release cycle then looks like this:

- Every commit runs the unit tests and the deterministic evals. Both are cheap and fast.
- The release branch runs the full golden set, including LLM-judged metrics, and compares the scores with those of the build in production.
- During the canary, production spans are scored, exported as metrics and checked by CV together with the usual health signals.
- Only a promoted build becomes the new baseline.

Your Java code does not change. The agent is still a Spring Boot application with an HTTP endpoint and OpenTelemetry, and all the work is in the pipeline.

## What I would like to see in Harness

Some of the steps above need glue code today. These are features I would like Harness to add. None of them exist yet.

- A built-in eval step that runs harness-evals with a golden set, a target URL and thresholds, without the `pip install` lines.
- Eval results in the build view, per dimension, next to the Tests tab, with Safety shown separately as the framework already does.
- Baselines scoped to a release, which only move forward on promotion.
- Eval scores as a verification signal in CV, so that a canary can be held back on groundedness as well as on errors.
- A Maven archetype or template pipeline for Spring AI and LangChain4j agents, with goldens, an eval file and the pipeline YAML.

## Conclusion

harness-evals tells you how good an agent run is. The release pipeline decides whether a version reaches users and whether it stays there. harness-evals only does the first, on purpose, so Harness can build the second on top of it while the framework stays open source.

For Java developers: handle your agent's quality the way you already handle its tests and its uptime. Gate it in CI, verify it in production, and let the pipeline decide.

*The framework is young and its API may change. Check the [harness-evals repository](https://github.com/harness/harness-evals) for the current CLI options before copying the YAML above.*
