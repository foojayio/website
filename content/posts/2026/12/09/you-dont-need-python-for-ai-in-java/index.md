---
title: "You Don't Need Python to Add AI to Your Java App"
date: "2026-12-09"
description: "Everyone seems to reach for Python the moment AI comes up. After building semantic search, LLM explanations and an evaluation pipeline in a plain Spring Boot app, I think most Java teams can build AI features without adding a Python service."
authors:
  - "somil-garg"
image: "cover.jpg"
categories:
  - "Java Core"
  - "AI"
  - "Spring"
  - "Opinion"
related_posts:
  - "embedding-strategies-job-search"
  - "verified-match-explanations-spring-ai"
---

Whenever AI comes up, whether at work or online, the conversation goes the same way. Someone wants to add a feature, and the first suggestion is a new Python service. Sometimes that's the right call. But I've been working with Java for a long time, and it started to bother me that nobody even asked whether the existing Java application could do it.

So I tried. My side project is a job portal built with Spring Boot. Over the last few months I've added semantic job search with embeddings, LLM-written explanations of why a job matches a profile, and an evaluation pipeline that scores search quality on every relevant push. Every AI feature, and the pipeline that measures them, runs in Java. The only Python in the repository is a handful of small helper scripts for generating test data and importing labels, and those could just as easily have been Java. At no point did I feel the application itself needed Python.

This isn't a "Java is better than Python" post. It's about which tool fits which job, and why I think a lot of Java teams are being talked into a second stack they don't need.

## Most "AI features" are integration work

Here's what adding AI to my app actually involved:

- Sending text to an embedding API and storing the vectors.
- Running a similarity query in the database, next to the normal filters.
- Calling a chat model, asking for JSON, and mapping it onto Java records.
- Checking the model's answer before showing it to anyone.
- Timeouts, rate limits, caching, fallbacks when the provider is down, and deciding which profile fields go into a prompt (no name, contact details or salary).
- Tests, and a way to know if a change made things worse.

Look at that list again. None of it is machine learning. I didn't train a model, tune weights or write any maths. It's HTTP calls, SQL, JSON, validation, error handling and testing. That's backend engineering, and it's exactly what Java teams already do every day.

The hard parts weren't the AI calls either. The hard parts were deciding what text to embed, figuring out that my similarity threshold meant much less than I thought (a query for a marine biologist scored 0.744 against a data analytics job, well above my 0.55 cutoff), and [making the model quote its sources](https://foojay.io/today/verified-match-explanations-spring-ai/) so that claims it can't back up get dropped. Those are design and testing problems. Python wouldn't have made any of them easier.

## The Java ecosystem is already there

A few years ago the "just use Python" argument was stronger, because the libraries simply weren't there for Java. That's changed.

[Spring AI](https://docs.spring.io/spring-ai/reference/) gives you a `ChatClient` that feels like any other Spring client, structured output straight into records, and support for the major model providers. [LangChain4j](https://docs.langchain4j.dev/) does the same outside Spring. The providers publish official Java SDKs. And on the data side, you often don't need a new database at all: Postgres has pgvector, and the TiDB database my app already used has a native `VECTOR` type, so similarity search is just another SQL query. And if you'd rather not call a hosted API at all, you can run models inside the JVM too: ONNX Runtime and DJL run models in-process, LangChain4j ships local embedding models, and Jlama runs LLMs in pure Java.

In my project, getting structured output from Gemini is this:

```java
record Draft(List<Claim> matches, List<Claim> gaps) { }

Draft draft = chat.prompt().system(INSTRUCTION).user(text)
        .call().responseEntity(Draft.class).entity();
```

That's not a workaround. It's idiomatic Java, with types the compiler checks.

## Your system, your data, your team are already in Java

This is the argument I care about most. A lot of real systems are Java: banks, insurance, logistics, government, big internal platforms. Many of them are old, and they work. Nobody is going to rewrite them in Python to add a search box that understands synonyms.

If the AI feature lives in a separate Python service, the team now owns two stacks: two build systems, two dependency trees, two sets of security patches, a network hop in the middle, and data that has to travel between them. For a team that already has a mature Java codebase with its own authentication, transactions and monitoring, that's a real cost. Sometimes it's worth paying. Often it isn't, especially when the "AI part" is a few API calls and a vector query.

When the feature lives inside the existing application, it can reuse what that application already has: the same authentication, the same database, the same logs and the same deployment pipeline. A new endpoint still needs its own authorization checks and transaction boundaries, but that's review work in a codebase the team knows, not a second system to build them in.

## Java is good at the boring parts that matter

Once AI features reach real users, the boring parts start to matter most. Java happens to be very good at them.

**Types.** When a model returns JSON, I want it parsed into a record with known fields, and I want a clear failure when it doesn't fit. Python can do this too, with libraries like Pydantic. The difference is that in Java it's the same type system as the rest of my code, with no second set of models to keep in sync across a service boundary.

**Testing.** In Spring AI, the chat model is an interface, so a fake model in a unit test is a single lambda. I can test parsing, validation, privacy and error handling without a network call or an API key. My explanation feature has seven of those tests and they run in milliseconds.

**Evaluation in CI.** My search evaluation is a plain Spring Boot entry point. GitHub Actions runs it whenever search code changes and fails the build if precision drops below a saved baseline, without calling the model API at all. That's the same build pipeline I use for everything else, not a separate notebook someone has to remember to run.

None of this is unique to Java. But Java teams usually already have the habits and the tools for it, and that's a head start.

## Where Python really is better

I want to be fair here, because pretending Python has no advantage would make this post less useful.

- **Training and fine-tuning models.** If you're building or adapting models, Python is the ecosystem. PyTorch, Hugging Face and nearly all the research tooling live there.
- **Research and new techniques.** New ideas show up in Python papers, notebooks and reference implementations first, often months before anyone ports them.
- **Data science and quick exploration.** Notebooks are great for poking at data and trying things fast.

So my advice isn't "ignore Python". It's this: **learn enough Python to read it.** Read the paper, read the notebook, understand the technique, and then build it properly in the stack your system already runs on. That's been my approach, and it works.

## What I'd tell a Java developer starting out with AI

1. **Start inside the app you already have.** Pick one small, real feature, like better search or a summary, and build it with Spring AI or LangChain4j.
2. **Treat the model like any other external dependency.** Timeouts, retries, fallbacks, rate limits, no secrets in logs. You already know how to do this.
3. **Never trust the output blindly.** Ask for structured JSON, validate it in plain Java, and drop anything you can't verify. I wrote up [how I do that for match explanations](https://foojay.io/today/verified-match-explanations-spring-ai/).
4. **Measure, don't eyeball.** A small test set with known good answers tells you more than a hundred manual tries. My [first measurement](https://foojay.io/today/embedding-strategies-job-search/) of my own search surprised me more than once.
5. **Reach for Python when the problem is actually machine learning,** not by default.

When I started, I half expected to hit a wall where Java just couldn't do what I needed. I never hit it. If you've been told AI work means switching languages, try it in Java first. You might find, like I did, that the skills you already have are most of the job. The code for everything I mentioned is [on GitHub](https://github.com/SomilGarg1807/Job_Portal), in plain Spring Boot.

If you've hit a case where Java really couldn't do it, I'd genuinely like to hear about it.
