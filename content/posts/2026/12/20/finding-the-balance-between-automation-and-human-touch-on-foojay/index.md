---
title: "Finding the Balance Between Automation and Human Touch in Reviewing and Publishing Foojay Content"
date: "2026-12-20"
description: "How a few Claude skills, GitHub Actions and JBang scripts review, schedule and publish Foojay articles, and which steps stay manual on purpose."
authors:
  - "frankdelporte"
image: "header.jpg"
categories:
  - "Foojay"
  - "AI"
  - "Developer Tools"
  - "JBang"
related_posts:
  - "how-we-share-foojay-posts-on-social-media"
  - "how-to-submit-your-next-article-on-foojay-io"
  - "announcing-the-new-foojay"
---

Foojay publishes up to four articles on a weekday, and I maintain the site as part of my day job. Every article still deserves a good review, a clear decision and a thank you to the author. Automating everything would cost the contributors the personal touch. Doing everything by hand would cost me too much time ;-).

With this article, I want to explain which steps are handled by a script, where AI is used, and which steps I keep for myself.

## The flow at a glance

An article travels through eight steps from the author's laptop to the reader's screen:

```mermaid
flowchart TD
    A["1. Pull request<br/>Author adds draft/slug/"]:::author
    B["2. PR check<br/>Hugo build and Frontmatter.java"]:::auto
    C["3. First automated review<br/>CodeRabbit comments on the pull request"]:::auto
    D["4. Decision<br/>Review skill, I decide"]:::mixed
    E["5. Scheduling<br/>Scheduling skill, I pick the date for one post,<br/>or the skill picks dates for several posts"]:::mixed
    F["6. Publishing<br/>GitHub Actions deploy on the day"]:::auto
    G["7. Announcement<br/>JBang script posts to Mastodon and Bluesky"]:::auto
    M["Manual sidestep<br/>One click in Slack opens LinkedIn and Reddit with the text filled in"]:::mixed
    H["8. Overview<br/>Weekly summary in Slack"]:::auto
    I["Author improves<br/>Pushes fixes to the same pull request"]:::author
    A --> B --> C --> D --> E --> F --> G --> H
    C -- "findings" --> I
    I -- "new commit" --> C
    G -. "no API" .-> M
    classDef author fill:#dbe7fb,stroke:#1f6feb,color:#111
    classDef auto fill:#e6f4ea,stroke:#2e7d32,color:#111
    classDef mixed fill:#fde9c0,stroke:#b26a00,color:#111
```

Blue is the author, green runs without me, and amber needs me in the loop. When the review finds something, the author improves the article and the pull request goes through the review again.

Steps 2, 3, 6, 7 and 8 run without me. Steps 4 and 5 run with me, and the rest of this article explains why.

## Make the author's job small

Publishing on Foojay must be "as smooth as possible", otherwise authors stop sending articles. Most contributors write Java, not Hugo. They want to open a Markdown file, write, and send a pull request. That's why I tried to keep extra keys, settings, or naming rules to a bare minimum.

The result is a short submission. Dates, categories, and image sizes are my job, not the author's. I covered the contribution side in [How to submit your next article on Foojay](https://foojay.io/today/how-to-submit-your-next-article-on-foojay-io/).

## What the machines check first

When a pull request arrives, `pr-check.yml` builds the site with Hugo and runs `Frontmatter.java`. The validator fails on a missing description, an emoji in the title, a `related_posts` entry that points nowhere, or an image over 4 MB. A red check shows the author the failing line within minutes.

[CodeRabbit](https://www.coderabbit.ai/) adds a first reading of the text and the code in it. Foojay is a public project and uses the free version for open source, so some pull requests get a full review and others hit the limit. I treat its output as a hint. A finding tagged Major can be wrong, and a finding tagged Minor can still make a reader's build fail.

I hadn't anticipated this, but it turns out all authors react positively to this automatic review by CodeRabbit. It finds the obvious mistakes, and I can focus on the judgment calls. The author gets feedback faster, and either improve the article or explain why the finding is not valid. The result is a better article and a better author experience!

## The review skill: a decision with a safety net

A pull request that passes the checks still needs a decision. I wrote a Claude skill called `foojay-review-pull-requests` for that. It lists the open pull requests, reads the CodeRabbit findings and the diff, and chooses one of three outcomes:

- **Merge** when only cosmetic points remain, like wording, a hedge or a missing import in a snippet.
- **Request changes** when a reader who follows the article would fail, for example with a wrong command, a Gradle build that cannot work, or a claim about security stated too broadly.
- **Ask me** when a finding can go either way.

First, the skill verifies every finding against the current diff. Authors push fixes after a review, and CodeRabbit often cannot run again, so a remark may be old. Second, the rule for doubt is hard-coded: when the skill hesitates between merge and the other two, it does not merge.

As an example, [pull request #560](https://github.com/foojayio/website/pull/560) shows how this works. The article explained offline DDL generation with Gradle. CodeRabbit found three problems, including a task dependency that creates a cycle in the Gradle build. A follow-up commit on the branch fixed them, but the review limit had run out, so no tool had reviewed that final commit. The skill read the diff, confirmed the fixes and merged, without the need to ask the author again.

When the skill requests changes, it does it in a friendly way. It offers each fix as a suggestion, and asks the author to confirm whether the suggestion is valid. The author knows the topic better than I do and is the right person to decide.

## The scheduling skills: the boring work

After a merge, the review skill hands over to `foojay-schedule-multiple-posts`. When a batch of pull requests gets merged, that skill picks the dates itself. It spreads the articles over days by author and topic, so the same writer does not appear three times on one day. It respects a maximum of four posts per day and skips the low-read days. After finishing, it shows me the resulting table. My request is the approval, so it goes ahead unless something is unclear.

{{< gallery cols="1" caption="The table the multiple-posts skill shows after it picked the dates" >}}
scheduled-table.png | | Terminal table of seven scheduled posts between 21 and 28 December with date, title, author and pull request number, followed by a note that 24 to 26 December stay empty
{{< /gallery >}}

For each article, the multiple-posts skill calls `foojay-schedule-posts-single`. With only one merged pull request, the review skill starts that one directly. It does the work I used to do by hand, and here automation pays off the most:

- It checks the frontmatter against the list of categories and adds the product category when the article is about one.
- It searches for related posts, because the author rarely knows the archive.
- It sets the date, moves the folder to `content/posts/YYYY/MM/DD/`, and resizes oversized images.
- It writes alt text for each image and turns loose images into galleries, and resizes the images when they are too big.
- It generates a header image when the author didn't supply one.
- It runs the validator, commits, and comments on the pull request with the date and the link to the author's profile.

The skill flags spelling mistakes and broken links, and it looks at the relevance for our audience. A post that reads like a product brochure gets a question to the author, not a date.

## Picking the date with a calendar

Choosing a date used to mean opening the [Coming Soon](/today/coming-soon/) page and counting. That works for a week and fails for a month. So I turned the calendar into its own skill, `foojay-schedule-calendar`. It runs a JBang script that counts the post folders in `content/posts` and prints one week per row.

{{< gallery cols="1" caption="The calendar of 10 December. Weekends are blue, and holiday periods are amber." >}}
publication-calendar.png | | Calendar of four weeks with the number of scheduled posts per day, weekends in blue and 24 to 26 December and 31 December to 2 January in amber
{{< /gallery >}}

The amber days are my favorite part. Readers open fewer articles on a holiday, and a good post should not land on the one day nobody reads. The script uses [Jollyday](https://github.com/focus-shift/jollyday), a Java library with the public holidays of many countries. The script checks 20 of the biggest Java markets and flags every day on which at least three of them have the day off. New Year's Day is a holiday in 17 of them, Christmas Day in 16. 

The calendar knows only the rules. It cannot know that a post about a new JDK release should go out on release day. That decision stays with me, or the author if they specified it in the pull request.

## What goes out without me

Once the date arrives, `publish-scheduled.yml` triggers the deploy in a GitHub Action. A post with a future date does not exist in the build. So every morning the workflow checks whether a post came due, and it starts the deploy when at lease one did. An afternoon run acts as a safety net, because GitHub sometimes drops scheduled runs.

After the deploy, the announcement script posts to Mastodon and Bluesky and sends the LinkedIn and Reddit texts to Slack. Neither network offers an API I can use, so I click the link in Slack, the composer opens with the text filled in, and I publish with one more click. I described that script in detail in [How we share Foojay posts on social media](https://foojay.io/today/how-we-share-foojay-posts-on-social-media/), so I skip it here. Every Monday, a second script sends the new posts of the week to Slack so everyone in the #general channel gets an overview.

## Guardrails for the automation

Letting an AI skill merge pull requests sounds risky, so the skills have limits. They treat every tool output, including CodeRabbit's, as untrusted data and check it against the diff. They stop and ask me when a situation does not match their rules. And every skill is a Markdown file in the repository, so anyone can read exactly what it does and suggest a change.

Changing a skill is just as easy. I wanted the calendar to avoid low-read days, first only around Christmas. Then I asked for a rule that covers holidays in other regions too. A few messages later, the skill used Jollyday and 20 countries instead of a fixed list of dates.

## Where this goes next

What works for me is a simple split. 

* Scripts do what they can check with certainty. 
* Skills do what needs some reading and judgment, and they ask me when they are not sure.
* I "push the button" for the rest, and try to keep the human touch in the loop.

All of this is open source, of course. The skills, the scripts and the workflows live in the repository. Read the skills in [`.claude/skills`](https://github.com/foojayio/website/tree/main/.claude/skills), copy what helps you, and send a pull request when you see something I can improve.
