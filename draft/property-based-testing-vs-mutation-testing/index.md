---
title: "Property-based testing (vs. mutation testing)"
date: "2026-01-01"
description: "Code coverage can be gamed; mutation testing and property-based testing widen the safety net from two different angles."
canonical: "https://blog.frankel.ch/property-based-testing-vs-mutation-testing/"
authors:
  - "nicolas-frankel"
image: "cover_large.jpg"
categories:
  - "Testing"
related_posts: []
---

I have been a huge proponent of mutation testing for more than a decade. Yet, I have recently been wondering whether property-based testing might be a complementary approach.

## Mutation testing

I became interested in mutation testing because code coverage is easy to game, either on purpose or by mistake. Let me illustrate my point with two simple examples.

The first example is quite straightforward. You delegate your development to a junior developer, or an external contractor. You ask them to test the code, perhaps asking for a specific code coverage; let's say 80%. You check their code, and they did. Weeks or months later, you discover that most of the tests have no assertions, making them useless. That's a deliberate decision to cheat the requirements.

The second example is more insidious. Imagine a simple low-pass filter: pass if the value is under a certain threshold; fail if it's over it.

If you're a good developer, you'd write two test cases: one for a value below, and one for a value above. It would actually return 100% line coverage and 100% branch coverage. Unfortunately, very few developers would write a third test case for when the value equals the threshold.

Mutation testing fixes both issues. It works by changing the source code slightly in set patterns called mutators, creating a _mutant_, and re-running the same test. We expect that a previously passing test now fails with the updated source code. Mutation testing calls it killing the mutant. On the opposite, if the test still succeeds, the mutant survived and something is fishy.

The biggest downside of mutation testing is straightforward and in direct correlation with the number of mutants. The engine creates a mutant for every mutator and every place the mutator applies; then, it runs the same test for every mutant thus created. Thus, execution time increases with the number of mutants times the number of tests. There are techniques to [speed up mutation testing](https://blog.frankel.ch/faster-mutation-testing/), but it's outside the scope of this post.

However, mutation testing still relies on regular testing: you don't prove the code is sound, but you write methods that highlight that such and such values pass. The more such samples you have, the better it is, but you still can't trust the code (and your tests!) fully.

[PIT](https://pitest.org/) is my go-to library for mutation testing on the JVM. It works with both Java and Kotlin.

## Property-based testing

The idea behind property-based testing is to find properties in one's code. A property comes from the realm of functional programming:

> The property `p` for all elements of a set `X` is defined as the function `p: X → {true, false}`.

It's quite hard to come up with properties, especially when you aren't used to it. Here are a couple of ideas:

> * The invariants (_e.g._ size of a collection when applying a `map`, or the contents of a collection when sorting it)
> * Inverses (invertible function)
> * Idempotence (applying twice the function left the results identical than applying it once)
> * Properties of internal composition laws: associativity, commutativity...
> * Structural induction (solve a smaller problem first)
> * Hard to prove, easy to verify (think of a maze)
>
> —- [Defining a property](https://informatique-des-deux-infinis.pages.in2p3.fr/pheniics/robust-programming/property-based-testing.html)

I have worked in e-commerce, and I find this domain easy to grasp, even if it's hard to model correctly. Let's try to enumerate the properties of an e-commerce cart. To do this, I found two approaches helpful: start from a subset and use the equivalent generic structure.

A cart can be modeled as a sorted map, with the key as the product and the value the quantity. We shall start with a collection, the base of sets, maps, and lists.

Here are some properties of a collection:

* If you remove an element from a collection, its size can't be negative
* If you sort a collection, its size is unchanged
* If you add an empty collection to a collection, its size is unchanged.

The "empty collection" could be the merge of two carts coming from two different sessions. You can then define additional properties for ordering and indexing.

I have been trying [jqwik](https://jqwik.net/) for property-based testing in Kotlin so far. I'd love to have your input regarding other libraries.

## Discussion

Mutation testing pokes holes in your testing harness; you test your tests. The engine generates new mutants at runtime. Conversely, the property-based testing engine doesn't touch the code: it generates unexpected values for the tests.

Each achieves a much wider safety net than with regular testing, but from two different angles.

While I have quite a lot of experience with mutation testing, I'm a newbie at property-based testing. I still have to use the latter a lot more. In particular, I thought that mutating property-based tests was useless.

[Tests can't prove the absence of bugs](https://wiki.c2.com/?TestsCantProveTheAbsenceOfBugs). Once I'm better at modeling properties, my goal is to up my game to formal verification:

> In the context of hardware and software systems, formal verification is the act of proving or disproving the correctness of a system with respect to a certain formal specification or property, using formal methods of mathematics. Formal verification is a key incentive for formal specification of systems, and is at the core of formal methods. It represents an important dimension of analysis and verification in electronic design automation and is one approach to software verification. The use of formal verification enables the highest Evaluation Assurance Level (EAL7) in the framework of common criteria for computer security certification.
>
> —- [Wikipedia](https://en.wikipedia.org/wiki/Formal_verification)

While I have known about formal verification for quite some time, the maths involved has kept me at a distance. However, I think AI is delivering them to our door. I hope to write more about it when I have some experience. In the meantime, I'll continue killing mutants and get better at defining properties.

**To go further:**

* [PIT](https://pitest.org/)
* [Defining a property](https://informatique-des-deux-infinis.pages.in2p3.fr/pheniics/robust-programming/property-based-testing.html)
* [jqwik](https://jqwik.net/)
* [An Empirical Evaluation of Property-Based Testing in Python](https://dl.acm.org/doi/10.1145/3764068)
* [Property-Based Mutation Testing](https://arxiv.org/html/2301.13615v1)

<hr>

_Originally published at [A Java Geek](https://blog.frankel.ch/property-based-testing-vs-mutation-testing/) on December 20<sup>th</sup>, 2026._
