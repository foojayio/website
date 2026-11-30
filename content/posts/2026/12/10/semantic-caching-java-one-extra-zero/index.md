---
title: "Semantic caching in Java: when one extra zero changes the answer"
date: "2026-12-10"
description: "A runnable walkthrough of Pointsman's text cache verifier: preserving numbers, attached signs and identifiers before reusing a similar prompt's answer."
authors:
  - "srinivas-reddy-gouru"
image: "semantic-cache.png"
categories:
  - "GenAI"
  - "Testing"
related_posts:
  - "verified-match-explanations-spring-ai"
  - "spring-ai-langchain4j-three-stacks-one-test"
  - "the-tests-passed-the-feature-had-never-worked"
  - "your-agents-dont-need-an-llm-to-negotiate"
---

If a user asks for the invoice total for 100 widgets, I do not want the cache to return the answer for 1000 widgets. Most of the sentence can be identical, but the answer changes by a factor of ten. That is a small example of the problem I am working on in Pointsman, the AI gateway I am building in Java: deciding when a similar request is actually eligible to reuse an answer.

This article was written with AI assistance. The code excerpts come from a pinned Pointsman commit, and the accompanying demonstration was compiled and executed against those unmodified source files.

The approach in this walkthrough is deliberately small enough to inspect. A text verifier rejects a retrieved candidate when its digit-bearing tokens differ from the incoming request, then checks word overlap. It catches concrete mismatches without making another model call. It also has a clear limit: passing these checks does not establish that two requests mean the same thing.

## Start with the decision the cache has to make

Consider this pair:

```text
Calculate the invoice total for 100 widgets at 20 dollars each
Calculate the invoice total for 1000 widgets at 20 dollars each
```

I am not claiming a particular embedding model gives these prompts a particular similarity score. The design question is what happens if candidate retrieval returns one for the other. A high retrieval score alone should not be the reason to serve that cached answer.

In Pointsman, candidate retrieval and hit verification are separate steps. This article covers the text verification step; it is not a walkthrough of every condition in the cache pipeline.

```mermaid
flowchart LR
    A[Retrieved text candidate] --> B{Stored query available?}
    B -->|No| R[Reject candidate]
    B -->|Yes| C{Digit-bearing token lists equal?}
    C -->|No| R
    C -->|Yes| D[Evaluate lexical overlap]
    D --> E[Accept or reject for this verification step]
```

The first check is whether the candidate includes the query text that produced it. The verifier reads that from the metadata field `q`. If the text is missing, it rejects the candidate. There is no text to compare, so there is no basis for this verifier to approve it.

## Preserve the details before normalizing the words

These lines are from `LexicalOverlapHitVerifier.accept`:

```java
String candidate = hit.metadata().get("q");
if (candidate == null) {
    return false; // unverifiable legacy entry: recompute rather than attest it
}
if (!numericTokens(text).equals(numericTokens(candidate))) {
    return false;
}
```

The interesting part is what `numericTokens` preserves. It does not extract only the digits, parse everything into a number, or collect a set of unique values. It scans whitespace-delimited tokens, keeps any token containing a digit, and returns a list:

```java
private static final Pattern NON_SPACE_TOKEN = Pattern.compile("\\S+");

private static List<String> numericTokens(String text) {
    return NON_SPACE_TOKEN.matcher(text).results()
            .map(java.util.regex.MatchResult::group)
            .filter(token -> token.codePoints().anyMatch(Character::isDigit))
            .toList();
}
```

The list equality check compares the full token strings, their order, and their repetitions. Signs are preserved when attached to a digit-bearing token: `balance - 100` and `balance + 100` instead produce the same digit-token list, and the later word tokenizer drops those standalone signs. A separate check against the same verifier confirmed that this spaced-sign pair passes, while `balance -100` versus `balance +100` is rejected. That is why `-100` remains different from `100`, `1/2` remains different from `2/1`, and `AB123` remains different from `AB124`. It also distinguishes “10 minus 20” from “20 minus 10.” Turning the extracted values into a set would throw away that ordering information.

There is a cost to keeping the full token. `100` and `100,` are different strings, so a punctuation change beside a number can reject a perfectly reasonable paraphrase. This is a conservative choice in the current implementation, not a general parser for numeric meaning.

## Then apply the word-overlap check

Once the digit-bearing lists agree, the verifier extracts word tokens using `[\p{L}\p{N}]+`, lowercases with `Locale.ROOT`, and puts the words into sets. It calculates Jaccard overlap: the number of shared words divided by the number of distinct words across both sets.

```java
Set<String> queryWords = tokens(text);
Set<String> candidateWords = tokens(candidate);
if (queryWords.isEmpty() || candidateWords.isEmpty()) {
    return text.equals(candidate);
}
return jaccard(queryWords, candidateWords) >= minOverlap;
```

The distinction matters. The digit-bearing comparison retains order and repetitions, while the later word comparison intentionally does not. If either word set is empty, the implementation requires exact text equality rather than treating the absence of words as agreement.

For the demonstration, I instantiate the verifier with a word-overlap threshold of `0.5`. This is an explicit fixture setting, not a claim that `0.5` is the right threshold for every workload.

## Run the actual verifier

The [runnable Java demonstration](https://gist.github.com/srinivas-reddy-gouru/7418913325d306c3ab84010ba1c3427c) includes five unmodified Pointsman source files, a small harness, the source hashes, and the Apache-2.0 license. Download the gist, unpack it, and run this with JDK 21 or newer on your path:

```sh
sh run.sh
```

It compiles with `javac --release 21` and runs locally without Redis, an embedding service, provider credentials, or a dependency manager. The harness supplies a candidate with its stored query in metadata and calls the actual verifier:

```java
var verifier = new LexicalOverlapHitVerifier(0.5);
var hit = new VectorIndex.VectorHit(
        "fixture", 0.99,
        Map.of("q", "Calculate the invoice total for 1000 widgets at 20 dollars each"));
boolean accepted = verifier.accept(
        new ContentPart.TextPart(
                "Calculate the invoice total for 100 widgets at 20 dollars each"),
        hit);
```

Here, `0.99` is a supplied fixture value, not a measured embedding score. This example isolates verification after retrieval.

The executed harness produced these outcomes:

| Change being checked | Verifier decision |
| --- | --- |
| Quantity: 100 versus 1000 | Reject |
| Identifier: AB123 versus AB124 | Reject |
| Sign: -100 versus 100 | Reject |
| Ratio: 1/2 versus 2/1 | Reject |
| Operand order: 10 minus 20 versus 20 minus 10 | Reject |
| Repetition: adding 10 and 10 versus adding 10 | Reject |
| Reordered words with the same AB123 identifier | Accept |
| Missing stored query text | Reject |
| Identical text | Accept |
| Different Unicode numerals: ١٠ versus ٢٠ | Reject |
| Adding “do not” to an access request | Accept — a known limit |

All 11 results matched the harness expectations. That includes the last row, which deliberately records an unsafe semantic difference that the verifier does not detect. It would be misleading to describe these as 11 successful safety checks.

## Where I would stop using approximate reuse

“Please allow access to the account” and “Please do not allow access to the account” pass this verifier at the demonstration's `0.5` threshold. Neither has digit-bearing tokens, and the word sets still overlap enough. A lexical check cannot establish the meaning of the negation.

For a workload that cannot tolerate an approximately matched answer, I would use exact caching or no-store. Exact caching still needs an appropriate key, authorization checks, and a freshness policy; it simply avoids this particular approximate-match decision.

What this implementation gives me is a specific, inspectable rejection rule for changes to quantities, attached signs, ratios, and digit-bearing identifiers. It is useful because those details survive before the word-overlap calculation can erase them. The same exercise is worth doing in any semantic cache: write down which details must agree, then keep examples that demonstrate both the protection and its boundary.

The [pinned verifier source](https://github.com/srinivas-reddy-gouru/pointsman/blob/b9ce94daa8940f691a0885f3dd267019962ccb84/gateway/src/main/java/dev/pointsman/gateway/cache/verify/LexicalOverlapHitVerifier.java) and [Pointsman cache design](https://pointsman.dev/docs/design/cache/) provide the implementation context. The demonstration measures only the verifier's decisions; it does not measure cache-hit rate, provider savings, or full gateway reliability.
