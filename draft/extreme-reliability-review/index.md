---
# Foojay article frontmatter. The folder name (extreme-reliability-review) is the URL slug.
# Author profile already exists upstream at content/authors/steve-poole/, so it is not part of the PR.
title: "Book Review: Extreme Reliability – A Lifetime of Learning Things the Hard Way"

date: "2027-01-01"

description: "Reflections on Jules May's book, the enduring skills of programming, and why writing software that actually works still matters."

authors:
  - "steve-poole"

# Required 16:9 hero image (1600x900, JPEG, under 300 KB). Drop the file in THIS folder as hero.jpg.
# The Foojay PR check fails without it.
image: "hero.jpg"

# From Foojay's template/categories.md. "Book Review" is the right fit; "Opinion" matches the angle.
categories:
  - "Book Review"
  - "Opinion"

related_posts:
  - "java4shell-are-we-exposed"
---

## Software has a purpose

Many years ago, I wanted to become a programmer (that's what we were called back then). I wanted to write computer games. Like many thousands of others, I had discovered home computers, which were simple enough to understand, and I fancied making some money from them.

I wasn't particularly successful. It turned out that knowing how to write software and knowing how to design a game that people actually wanted to play were two quite different skills.

But what I learnt in the process has served me well throughout my career. I learnt about computers, designing software in constrained environments, debugging, immutability, and, as this book suggests, reliability.

A game that crashes is a game nobody buys.

Fast forward several decades and, looking back, much of my career has been built on those early lessons. Thinking like a games developer, thinking about what users really, really want (thank you, Spice Girls), and recognising that, ultimately, software has a purpose, and software that can't reliably deliver on that purpose is useless.

Jules May's book, *[Extreme Reliability: Programming like your life depends on it](https://leanpub.com/extremereliability)*, reminds me of much of what I've learnt the hard way over the years and spells it out considerably better than I ever could.

## I keep nodding my head

I've been dipping in and out of Jules's [book](https://leanpub.com/extremereliability) for a while now.

Full disclosure: Jules is a friend of mine. One of the pleasures of reading his book is that I can hear him talking as I read it. If you've ever had the opportunity to listen to Jules speak, you'll know what I mean. He never talks down to you. Just clear, precise explanations, practical advice and a genuine desire to help you become better at what you do.

Reading the book makes me feel both nostalgic and, rather flatteringly, wise. I find myself nodding my head an awful lot. Sometimes because I've come to the same conclusions over the years, sometimes because I've made exactly the mistakes he's describing, and sometimes because he's managed to articulate something I've instinctively known for years but never quite managed to explain.

## When did we decide that bad software was inevitable?

There is a rather fundamental question at the heart of this book.

Why have we accepted that software will always contain bugs?

We've built an entire industry around managing the consequences of defective software. We have elaborate processes, sophisticated tooling and entire professions dedicated to finding, tracking, prioritising and fixing the problems we create.

We've even managed to turn the process of compromising software quality into something that sounds respectable. We call it technical debt, although unlike most forms of debt, we rarely know how much we've borrowed, what interest we're paying or when we'll pay it back.

Jules asks us to consider a different proposition. What if we could write software that worked correctly in the first place? And what if doing so was actually cheaper, faster and easier?

Jules started his career working on flight-control systems, an environment where reliability is more than a desirable feature. His perspective comes from decades of working with software where failure has real consequences. Importantly, he's also seen what successful development teams do differently.

## Good code costs less

Jules challenges the persistent idea that software quality is something we can trade for speed of delivery. Yes I know we all do that. It's ingrained in every development process I know. It's never been right and in this book Jules helps you think differently about why and why not.  

In the preface, he describes a particularly awful project where his investigation revealed that one of the biggest sources of new bugs was the activity of fixing existing ones.

Sound familiar? I ran one project where we had to stop developers fixing bugs just so we could ship.  For this very reason.

Perhaps we should spend rather more time thinking about how not to introduce defects in the first place. 

## Wisdom with a sense of humour

The [book](https://leanpub.com/extremereliability) is littered with wonderful and often funny quotes, observations and recommendations.

> *Exceptions: Just say "No".*
>
> *Naked floats are obscene.*
>
> *Advice to pilots: keep flying until you've stopped.*

That last one particularly tickled me. There's an awful lot of wisdom in those few words, and not just for pilots.

Jules has a talent for taking quite sophisticated concepts and expressing them in ways that stick in your head. Sometimes you smile, sometimes you laugh, and sometimes you have to put the book down for a moment and think about the implications of what you've just read.

For a book about a decidedly serious subject, it's wonderfully entertaining, and like *The Big Bang Theory* you can dip in and out and not have to read from page 1.

## Challenging what we think we know

With chapter titles such as *Nulls are evil* and *If considered harmful*, and a section on *The myth of reusability*, Jules is hardly setting out to reinforce everything you've been taught about programming.

And that's a good thing.

There are many recommendations throughout the book, covering subjects including readability, immutability, concurrency, testing, exception handling and working with legacy code.

But what I particularly like is that Jules isn't simply presenting another collection of coding rules. He's explaining why certain approaches work, why others cause problems and how we can think differently about the code we produce.

You don't have to agree with everything Jules says to get considerable value from the [book](https://leanpub.com/extremereliability). In fact, some of its greatest value may come from the bits you initially disagree with.

When was the last time you really questioned some of the established practices of our profession? How many of them do we follow because we understand their value, and how many simply because that's what everyone else does?

## A book for the age of AI?

Although the ideas in this book have their origins in decades of software development experience, I think they are particularly pertinent today.

We're currently rather excited about our newfound ability to generate enormous quantities of code with very little effort.

I'm considerably less excited about our ability to understand, verify and maintain all that code.

If we've spent decades struggling to produce reliable software at human speeds, what makes us think that producing it at machine speeds will make the problem any easier?

As the mechanics of writing code become less demanding, the ability to reason about code, understand its behaviour and recognise the potential for defects becomes an increasingly important skill.

The wisdom in this book isn't made obsolete by AI. Quite the opposite.

This is the same worry that drives much of my own research — the numbers are in [The 2026 State of Open Source Security](https://noregressions.dev/research/ai-vuln-oss-2026/download) (PDF), and I write more about reliability and the software supply chain at [noregressions.dev](https://noregressions.dev/).

## A book worth keeping close to hand

There is something rather nice about reading a technical book that isn't trying to teach me the latest technology, framework or programming language.

The shelf life of the knowledge in this book is measured in decades, not release cycles.

If you're relatively new to software development, there's a great deal of accumulated experience here that could save you years of learning things the hard way.

If, like me, you've been doing this for rather a long time, you'll find plenty to remind you of things you've forgotten, to challenge things you thought you knew, and to give you better ways of explaining things you've been trying to teach others.

Perhaps the thing I like most about this book is its underlying optimism. Despite everything Jules has seen over his career, he hasn't become resigned to the inevitability of bad software. He still believes we can do better, and he's put considerable effort into helping us understand how.  Writing that I immediately visualise Jules waving his hands at me with passion :-) 

Those early attempts of mine at writing computer games taught me something that I think we sometimes lose sight of in our industry. Nobody particularly cares how clever our code is, how fashionable our technology choices are or how much software we've managed to produce. They care that it does what they need it to do, every time they need it to do it.

That's what reliability is about, and that's why I'd recommend reading this [book](https://leanpub.com/extremereliability).

I suspect I'll be dipping into it, smiling and nodding my head, for quite some time yet.

---

- **Title:** *[Extreme Reliability: Programming like your life depends on it](https://leanpub.com/extremereliability)*
- **Author:** Jules May
- **ISBN:** 9780954999537
- **Available on:** [Leanpub](https://leanpub.com/extremereliability)
- **Website:** [julesmay.co.uk](https://julesmay.co.uk)
