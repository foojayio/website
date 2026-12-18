---
title: "The apostrophe that hid a Java MessageFormat argument"
date: "2027-01-08"
description: "A museum audio guide loses a room name. Reproduce the bug, fix the pattern and test a speech API estimate at 1,000 and 1,001 characters."
authors:
  - "zhang-bo"
image: "boundary.png"
categories:
  - "Java Core"
  - "Tutorials"
related_posts:
  - "bound-an-api-response-body-with-java-httpclient"
  - "building-autopo-an-ai-powered-open-source-application-to-manage-po-files"
  - "java-whats-old-part-ii-utils"
---

A museum audio guide needs to greet visitors with “You're at North Hall.” A Java service takes the room name from a database and the greeting from a resource bundle. Here is the English pattern.

```text
You're at {0}.
```

Pass `North Hall` through `java.text.MessageFormat` and the visitor gets **Youre at {0}.** The apostrophe is gone. The placeholder survives. No exception is thrown.

That mistake can slip through a budget check. A shorter, broken script fits in one billing block. Put the room name back and the same request can need a second block. There are two different questions to test here. Did the formatter say the right thing? How many characters will the speech service receive?

## What the apostrophe quotes

In a [Java MessageFormat pattern](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/text/MessageFormat.html), an ASCII apostrophe starts a quoted region. Braces in that region are literal. A lone opening quote is implicitly closed at the end of the pattern.

Write `You''re at {0}.` in the pattern to emit one apostrophe and leave the argument active. The doubled quote belongs to the formatter's pattern language. A Java string delimited by double quotes needs no extra escaping for that apostrophe.

Apply this fix to patterns that actually go through `MessageFormat`. If your application also reads plain labels directly from the same bundle, doubling every apostrophe will leave pairs of them on screen. An apostrophe in an argument such as `O'Brien Hall` is already data. Supply it unchanged.

## A four-case regression test

The program adds a synthetic 979-character tail to each greeting. It stands in for the rest of the narration and makes the boundary reproducible. Each greeting ends with exactly one space before the tail. Square brackets in the output show where that space is.

Save the following as `SpeechBoundary.java`. On a recent JDK, run `java SpeechBoundary.java`. On JDK 8, run `javac SpeechBoundary.java` followed by `java SpeechBoundary`. The checks run without `-ea`. No network connection or API key is needed.

```java
import java.text.MessageFormat;
import java.util.Collections;
import java.util.Locale;

public final class SpeechBoundary {
    private static final String TAIL = String.join("", Collections.nCopies(979, "x"));

    static void check(String pattern, String room, String expected,
                      int points, int credits) {
        String intro = new MessageFormat(pattern, Locale.US)
                .format(new Object[] { room });
        String text = intro + TAIL;
        int n = text.codePointCount(0, text.length());
        if (n < 1 || n > 5_000) {
            throw new IllegalArgumentException("Outside the supported range");
        }
        int hold = 6 * ((n + 999) / 1_000);
        if (!expected.equals(intro) || n != points || hold != credits) {
            throw new AssertionError("Unexpected rendering or estimate");
        }
        System.out.printf(Locale.ROOT, "[%s] units=%d points=%d hold=%d%n",
                intro, text.length(), n, hold);
    }

    public static void main(String[] args) {
        String broken = "You're at {0}. ";
        String fixed = "You''re at {0}. ";
        check(broken, "North Hall", "Youre at {0}. ", 993, 6);
        check(fixed, "East Wing", "You're at East Wing. ", 1_000, 6);
        check(fixed, "North Hall", "You're at North Hall. ", 1_001, 12);
        check(fixed, "Gallery \uD83C\uDFA8", "You're at Gallery \uD83C\uDFA8. ", 1_000, 6);
    }
}
```

The example produced the following output on Corretto 8 and Temurin 25 with UTF-8 output.

```text
[Youre at {0}. ] units=993 points=993 hold=6
[You're at East Wing. ] units=1000 points=1000 hold=6
[You're at North Hall. ] units=1001 points=1001 hold=12
[You're at Gallery 🎨. ] units=1001 points=1000 hold=6
```

The first case deliberately locks in the failure so you can see what Java did. In application tests, assert the expected spoken sentence for each supported locale. A test for “nonempty text” passes all four rows, including the broken one.

## A one-character change can double the reservation

I work on VezAPI. The concrete example here uses the [ElevenLabs API pricing table on VezAPI](https://vezapi.com/models/elevenlabs/#pricing), checked on December 18, 2026. These are the credits reserved before a job starts. Final settlement depends on reported usage.

For a single Turbo 2.5 request, the limit is 5,000 characters. Each started block of 1,000 reserves six credits. Once the input is in range, integer division of `n + 999` by `1_000` rounds up. The guard matters because an empty request would otherwise look free.

| Final text | Code points | Turbo 2.5 credits | V4 Turbo credits |
| --- | ---: | ---: | ---: |
| East Wing plus tail | 1,000 | 6 | 5.6 |
| North Hall plus tail | 1,001 | 12 | 5.6056 |
| Gallery with palette emoji plus tail | 1,000 | 6 | 5.6 |

For the single-voice V4 Turbo operation the reservation is proportional at 5.6 credits per 1,000 characters, with a 10,000-character limit. A one-character edit here adds 0.0056 credits. The Java program implements only the block-based estimator. The last column is a comparison using the proportional rate.

The last two lines of the program are the useful pair. Both have a Java `length()` of 1,001. The artist palette is one supplementary Unicode character represented by two UTF-16 code units. The [String.codePointCount method](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/String.html#codePointCount(int,int)) counts it once. Using `length()` to reserve for the gallery cue would double the estimate. Other services may count bytes, graphemes or UTF-16 units, so check the contract before reusing this calculation.

## Keep formatting and submission together

In a real batch I would render once, validate the spoken content and pass that same immutable string to both the estimator and the request builder. Count after any whitespace cleanup or audio directions have been added. Count each independently submitted clip separately. Joining two strings just for the estimate can hide a second minimum charge.

For this example the server sends the selected model, the final `input.text` and a supported `input.voice` to `POST /api/v1/jobs/createTask`. Persist the returned `data.taskId` with the room and locale. If a poll times out, query `GET /api/v1/jobs/recordInfo?taskId=YOUR_TASK_ID` for that task before considering another submission. On success, parse `data.resultJson` as JSON to read `resultUrls`.

The formatting test can run in CI before anyone records audio. It catches the missing room name even when the charge stays the same, and it catches the extra block even when the sentence reads perfectly.

*AI tools assisted with drafting and testing. The examples use synthetic text. No speech was generated or billed.*
