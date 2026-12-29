---
title: "Understanding Music With MelodyMatrix: Seeing How Chords Are Related"
date: "2026-12-30"
description: "I'm not a musician, but I want to understand how chords work. MelodyMatrix shows the chord you play, its place on the circle of fifths, the related chords and the guitar fingering."
canonical: "https://webtechie.be/post/understanding-music-with-melodymatrix-seeing-how-chords-are-related/"
authors:
  - "frankdelporte"
image: "thumbnail.jpg"
categories:
  - "JavaFX"
  - "Kotlin"
related_posts:
  - "melodymatrix-v1-0-0-released-shipping-a-javafx-app-with-jdeploy-github-actions-and-auto-update"
  - "debugging-bentofx-in-melodymatrix-with-matt-coley-scenic-view-and-an-honest-look-at-ai-generated-code"
  - "sheetmusic4j-0-0-5-lilypond-import-and-export"
  - "sheetmusic4j-0-0-3-abc-notation-guitar-pro-engraving-improvements"
  - "introducing-sheetmusic4j-a-javafx-library-to-render-and-interact-with-sheet-music"
---

Time for a confession in case you didn't know yet: I'm not a musician ;-). I can write an application that talks to a MIDI keyboard, but I can't sit behind a piano and just play something.

And yes, I'm a bit jealous of people who can. My son [Vik](https://vikdelportemusic.be/) plays a few chords and starts improvising, as if it's nothing. He knows which chord can come next, which one gives tension and which one sounds like coming home. I'm just standing next to him, wondering what's going on in his head.

{{< youtube PT4oaUK0xVg >}}

## Vik's Ideas in Views

Vik learned me something: chords are not random. They are related to each other, and you can use those relations to build a song or to improvise. That's the part I never understood before...

MelodyMatrix tries to show exactly that. Based on his ideas, we added views to [MelodyMatrix](https://melodymatrix.rocks/) that make those relations visible. You play a chord, and the application shows its name, where it sits on the circle of fifths, which chords are related to it, and how to finger it on a guitar. Step by step, you see the logic that Vik - and any skilled musician - uses without thinking about it.

## What Chord Is This?

The [Chord Detection](https://melodymatrix.rocks/views/chord-detection/) view recognizes the chord you play and shows its name, with the notes on a staff. When you don't know chord names, this is the first step: "Ah, so that's what this combination of notes is called."

{{< gallery cols="1" >}}
chord-detection.jpg | Chord Detection: the chord you play is named, with its notes on a staff
{{< /gallery >}}

## The Circle of Fifths

The [Circle of Fifths](https://melodymatrix.rocks/views/circle-of-fifths/) shows the 12 major keys and their relative minors, and the key of the chord you play lights up. For years this was a drawing in a book that I didn't understand. But when it moves while you play, it starts to make sense: chords that are close to each other on the circle sound good together.

{{< gallery cols="1" >}}
circle-of-fifths.jpg | Circle of Fifths: the key of the chord you play lights up
{{< /gallery >}}

## Which Chords Fit?

In the [Chord Relationships](https://melodymatrix.rocks/views/chord-relationships/) view, the chord you play is in the center. Around it you see the related chords: the dominant, the subdominant, the relative and the parallel. These are the chords you can go to next, and exactly the ones Vik picks from when he improvises. For me it's a map: from here, these are the roads you can take.

{{< gallery cols="1" >}}
chord-relationships.jpg | Chord Relationships: the chord you play in the center, with its related chords around it
{{< /gallery >}}

## And on Guitar?

Not everybody plays piano, so the [Guitar](https://melodymatrix.rocks/views/guitar/) view shows how the chord you play on the keyboard is fingered on a guitar neck.

{{< gallery cols="1" >}}
guitar.jpg | Guitar: the chord you play on the keyboard, fingered on the neck
{{< /gallery >}}

## The Open-Source Data Behind It

The definitions the views use are open source, in the [melodymatrix-app-views](https://github.com/codewriterbv/melodymatrix-app-views) repository. It's a Kotlin module with the music "vocabulary" of MelodyMatrix: notes, chords, and the relations between them. If you want to know *why* a view shows something, you can read it there.

### How Chords Are Related

[`ChordRelationship.kt`](https://github.com/codewriterbv/melodymatrix-app-views/blob/main/model/src/main/kotlin/be/codewriter/melodymatrix/view/definition/ChordRelationship.kt) describes how two chords are related. Every type has a short Roman-numeral label (the text on the arrows in the screenshot above), a description and a color. These are a few of them:

```kotlin
/** Perfect-fifth dominant resolution (V→I or V→i). The strongest harmonic pull. */
DOMINANT("V", "Dominant", "#60A5FA"),          // blue

/** Perfect-fourth subdominant (IV or iv). */
SUBDOMINANT("IV", "Subdominant", "#34D399"),        // emerald

/** Relative minor (vi) – shares notes with the major tonic. */
RELATIVE_MINOR("vi", "Relative Minor", "#FBBF24"), // amber

/** Same root, opposite quality (major↔minor). */
PARALLEL("par.", "Parallel", "#94A3B8"),             // slate

/** Leading-tone diminished triad (vii°) – tension before tonic. */
LEADING_TONE("vii°", "Leading Tone", "#F87171"),    // red
```

Those comments are exactly the explanation I was missing. The same file also has the ones from jazz and rock, like the supertonic (ii) and the flat seventh (♭VII).

### How a Chord Gets Its Name

[`ChordDetectionRules.kt`](https://github.com/codewriterbv/melodymatrix-app-views/blob/main/model/src/main/kotlin/be/codewriter/melodymatrix/view/definition/ChordDetectionRules.kt) describes each chord as a set of intervals in semitones, relative to the root:

```kotlin
val TRIAD_PATTERNS: List<ChordDetectionPattern> = listOf(
    ChordDetectionPattern(setOf(0, 4, 7), ChordQuality.MAJOR),
    ChordDetectionPattern(setOf(0, 3, 7), ChordQuality.MINOR),
    ChordDetectionPattern(setOf(0, 4, 8), ChordQuality.AUGMENTED),
    ChordDetectionPattern(setOf(0, 3, 6), ChordQuality.DIMINISHED),
    ChordDetectionPattern(setOf(0, 5, 7), ChordQuality.SUSPENDED_FOURTH),
    ChordDetectionPattern(setOf(0, 2, 7), ChordQuality.SUSPENDED_SECOND)
)
```

So a major chord is the root, 4 semitones up and 7 semitones up. Take the third one down by one semitone and you have a minor chord. The patterns are checked from the most complex chord (13th) to the simplest (triads), so a rich chord isn't mistaken for a simpler one that has a subset of the same notes.

### The Chords Themselves

[`ChordQuality.kt`](https://github.com/codewriterbv/melodymatrix-app-views/blob/main/model/src/main/kotlin/be/codewriter/melodymatrix/view/definition/ChordQuality.kt) and [`Chord.kt`](https://github.com/codewriterbv/melodymatrix-app-views/blob/main/model/src/main/kotlin/be/codewriter/melodymatrix/view/definition/Chord.kt) list the qualities (major, minor, diminished, sus4...) and all the chords the application can recognize, from triads to seventh chords and more:

```kotlin
E_MINOR(4, ChordQuality.MINOR, ChordExtension.NONE, "E minor"),
C_DOMINANT_SEVENTH(0, ChordQuality.DOMINANT, ChordExtension.MINOR_SEVENTH, "C dominant 7th"),
```

For me this is the most interesting part: the "music theory" is not hidden in the code of the views, but it's plain data that anybody can read, check and reuse.

## Learning the Logic

I won't become a great improviser after a few views, my part of MelodyMatrix is still the code. But seeing how chords are related makes the logic behind music a lot clearer, and that logic is what you can use to create your own music. If you want to learn it step by step, the [lessons](https://melodymatrix.rocks/tutorials/) Vik made are a good place to start.

Did the circle of fifths ever click for you? Or are you, like me, still figuring it out? Let me know!

You can try all of this for free. Download MelodyMatrix from [melodymatrix.rocks](https://melodymatrix.rocks/download/) and have a look at the [views overview](https://melodymatrix.rocks/views/) for the rest.
