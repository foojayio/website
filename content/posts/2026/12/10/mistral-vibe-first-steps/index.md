---
title: "Mistral Vibe: my first steps"
date: "2026-12-10"
description: "My first steps with Mistral Vibe as a Claude Code replacement: a rocky start, then solid code review and editorial feedback — at the cost of speed."
canonical: "https://blog.frankel.ch/mistral-vibe-first-steps/"
authors:
  - "nicolas-frankel"
image: "cover_large.jpg"
categories:
  - "AI"
related_posts:
  - "writing-an-agent-skill"
  - "experimenting-with-ai-subagents"
  - "a-github-agentic-workflow"
  - "designing-a-team-of-agents"
---

Last week, I used a free trial code from Mistral AI to finally test it for good. I have been advocating for European sovereignty ever since the US has shown itself to be completely unreliable. However, a couple of bindings still tie me; Claude Code was one of them.

I immediately downgraded my Claude subscription from Max to Pro: keeping the full Max would have tempted me back at every bump, but I still needed a fallback.

This post is the recollection of my first steps with Mistral Vibe. It's not intended to be a research paper, just an honest account of the ups and downs.

## Bad first vibes

{{< tip >}}
**Initial setup:** the following works with Vibe CLI 3.1.5, which downloads the models' list from the server. I initially had 3.1.2, where you had to configure the models manually.
{{< /tip >}}

I decided to use Vibe on my [genealogy](https://blog.frankel.ch/ai-assisted-genealogy/) [project](https://blog.frankel.ch/ai-assisted-genealogy-follow-up/). I created a routine with Claude Code where I requested it to recompute the frontier, price the issues, and queue the first x "best" items. The routine reads the `NOTE`, the research markdown associated with the `INDI`, and the issue related to the item. Then, it browses the necessary sites, first the genealogy ones, then the archives. It downloads the documents and transcribes them. Finally, it aggregates all available data, "reasons" upon them, and updates the relevant files.

I did the same with Vibe, with the GLM 5.3 model, then asked Claude Code to analyze the results. To qualify the feedback as bad would be an understatement. GLM has no vision capabilities; Vibe had outright hallucinated the transcripts!

My first reaction was to curse Vibe, then my engineering education took over. I checked that Vibe had access to the [same skills](https://blog.frankel.ch/skills-across-coding-assistants/) as Claude Code. I asked Claude Code to explain the gap, besides the transcription issue. It turns out that not everything I had told Claude Code was written in skills and instructions: it mentioned 81 memories, used by Claude, but of course absent from Vibe. I'm currently porting them to skills.

## Later good vibes

At this point, I felt pretty disappointed in Vibe. But I decided to give it another chance.

I was working on a nasty [diacritics bug on OpenPDF](https://github.com/LibrePDF/OpenPDF/issues/1647). I prompted Claude Code to fix the bug, then asked Vibe to evaluate the solution. Vibe found three bugs and one regression. It took two rounds of back-and-forth between Claude Code and Vibe to finally get an [acceptable result](https://github.com/LibrePDF/OpenPDF/pull/1786). Vibe even unearthed a [latent bug](https://github.com/LibrePDF/OpenPDF/issues/1793). Intoxicated with success, I continued to kick tires.

I asked it to do an editorial review on my latest blog post.

> **Verdict**. The narrative arc works: mistake, friction, trade-off, payoff. It's publishable after a round of line fixes — except one real problem: both Gradle links point to posts you just deleted from the repo.

The feedback was structured into a couple of sections.

* Must fix

  * Two links will 404 when this branch deploys (lines 101, 106): the Gradle links it mentions are because I keep a branch with only a few posts for faster local rendering.
  * Grammar and typos (line numbers from the file): it presented its findings in a table. I'm not a native English speaker, so I tend to make more than a couple of mistakes.
  * Front matter: I keep setting the original post image dimensions, even though I don't use them anymore. When I executed the analysis, I hadn't updated the values. While the finding is correct, it's irrelevant.

* Worth considering. This section is IMHO the most valuable. It listed a few discrepancies and sentences that lacked clarity. For example, I had written:

  > the number of concurrent product versions is orthogonal

  Vibe questioned: orthogonal to _what_? and offered a clearer way to express my thoughts.

* Checked, no change needed

My last experiment was to run the `/markdown` skill, which migrates an AsciiDoc document to Markdown. It went flawlessly.

## Conclusion

Despite my initial experience, I'm pretty happy replacing Claude Code with Vibe — except for my genealogy project.

Hence, I'm trying to close this final gap: I'm asking Claude Code to refine both instructions and skills in loops, so that Vibe can achieve similar results. I keep document transcription on Claude Code with Opus for the moment; with a Pro account, progress is slow as the usage quota resets only every five hours. I hope I'll finish in two weeks. When that is done, I'll consider the migration done.

My only remaining complaint is the speed. I felt that Claude Code was (much) faster. I believe European sovereignty is worth a bit of waiting.

So far, I'm seriously considering paying for Mistral Vibe when the free trial ends.

**To go further:**

* [Vibe documentation](https://docs.mistral.ai/vibe)
* [GLM-5.3 announcement](https://z.ai/blog/glm-5.3)

*Originally published at [A Java Geek](https://blog.frankel.ch/mistral-vibe-first-steps/) on December 6th, 2026.*
