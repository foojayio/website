---
title: "I Built a Free Library of 5,000+ Java Interview Questions. Here Is How Each Answer Is Put Together"
date: "2026-12-22"
description: "How I built a free Java interview library, how its answers teach the reasoning, and what automated checks can and cannot establish."
authors:
  - "srinivas-reddy-gouru"
image: "interview-library.png"
categories:
  - "Java Core"
  - "Spring"
  - "Interviews"
  - "Developer Tools"
related_posts:
  - "java-new-features-in-production"
  - "how-i-built-an-ai-assistant-for-my-career-with-java-spring-ai-and-mongodb"
  - "spring-boot-jpa-vs-jdbc"
---

Most Java interview question lists give you one line per question. You read the line, it sounds right, and you move on to the next one. Then an interviewer asks "why?" and that one line is all you have.

I think the list format itself is the problem. A one-line answer tells you what to say, but it does not tell you why it is true, and the why is exactly where the follow-up question goes. You cannot memorise your way past a follow-up. You have to understand the idea well enough to rebuild the answer on the spot.

So I built the [Scrivio interview library](https://scrivio-interview-library.netlify.app/). It holds 5,000+ questions on Java, Spring Boot, databases and architecture, and every answer is written to teach the idea from the beginning instead of just stating the conclusion.

In this article, I want to show how an answer is put together, walk through one real example with code, and be plain about how the library was made and what has not been checked yet.

## What is in the library

The written questions are spread over four subjects and 201 topics.

| Subject | Questions | Topics | What it covers |
| --- | --- | --- | --- |
| Java | 2,116 | 85 | The language, collections, concurrency, JVM internals and testing |
| Spring Boot | 1,574 | 63 | The container, web and REST, security, messaging and microservices |
| Databases | 1,153 | 39 | JPA and transactions, SQL, how relational databases work inside, NoSQL and search |
| Architecture and leadership | 524 | 14 | System design, caching, availability and the decisions a senior engineer has to defend |

On top of that, there are 100 coding questions, each solved and explained in Java. They are grouped into 20 patterns, such as two pointers, sliding window and binary search, so you can work down the list one pattern at a time.

Every written question is marked with a level, because the same topic is asked very differently at different points in a career.

1. Foundations: Written for people with up to about five years of experience.
2. Intermediate: For about ten years of experience.
3. Advanced: For about fifteen years of experience.
4. Principal: For twenty years or more.

You pick your level once, and each subject shows how many questions it has for you.

If you do not know where to begin, there are three short starting paths:

1. For people new to Java interviews or coming back to them.
2. For Spring Boot backend roles.
3. For the coding round.

Each is 15 or 16 questions long. Your saved progress is kept in your own browser.

## One answer, from start to finish

The easiest way to explain the format is to follow one question through it. Take [this Spring question from the library](https://scrivio-interview-library.netlify.app/spring-boot/dependency-injection/5ab4d1aa0b/):

*Why is constructor injection recommended over field injection, and is `@Autowired` needed on the constructor?*

The one-line answer is "constructor injection makes the dependencies final and the class easier to test." That is true, and it falls apart at the first follow-up. Here is how the library builds the same answer instead.

It starts with the idea itself, in case the reader is rusty. Dependency injection means a class receives the objects it works with instead of creating them. Spring can hand them over through constructor parameters, through setter methods, or by writing straight into private fields with reflection.

Then it shows the same class written both ways, so the difference is something you can see and not just read about. These are alternative versions of the class, shortened to focus on injection; the business method and test-double implementations are omitted. I have added explicit null checks to the constructor here so that the example also rejects null arguments when called directly.

```java
// Field injection
@Service
class InvoiceService {
    @Autowired private CustomerRepository customers;
    @Autowired private TaxCalculator tax;
}

// Constructor injection
@Service
class InvoiceService {
    private final CustomerRepository customers;
    private final TaxCalculator tax;

    InvoiceService(CustomerRepository customers, TaxCalculator tax) {
        this.customers = java.util.Objects.requireNonNull(customers);
        this.tax = java.util.Objects.requireNonNull(tax);
    }
}
```

Next comes the part I care about most, which is showing the failure before the fix. With field injection, Spring first calls the no-argument constructor and only afterwards fills in the fields. For a short moment the object exists with null dependencies. Inside a running application you rarely notice, but a unit test that creates the object with `new` walks straight into it.

```java
// Field injection: this compiles, but the dependencies are null
InvoiceService broken = new InvoiceService();
broken.total("c-1", new BigDecimal("100.00"));    // NullPointerException

// Constructor injection: plain Java, no Spring, no reflection
InvoiceService service = new InvoiceService(new InMemoryCustomers(), new FixedTax("0.20"));
service.total("c-1", new BigDecimal("100.00"));   // 120.00
```

Notice the comments at the end of the lines. Every code sample in the library writes the result beside the statement that produces it, so you never have to guess what a line does or run it in your head.

Once you have seen the failure, the recommendation stops being a rule to remember. The constructor makes callers supply both dependencies, and the null checks reject missing values immediately. The fields are final, so their references are set once and cannot be reassigned. And if someone adds a third dependency later, the test stops compiling and points at the problem, instead of failing with a null somewhere inside a method.

The answer then deals with the second half of the question. Since Spring Framework 4.3, a class with exactly one constructor needs no `@Autowired`, because Spring uses that constructor automatically. With several constructors, `@Autowired` can identify which one Spring should use. There are also primary/default-constructor rules, so having multiple constructors does not always require it. The [Spring documentation explains the resolution rules](https://docs.spring.io/spring/reference/7.0/core/beans/annotation-config/autowired.html).

Finally, every answer closes with a section called "What to say in the interview", which is the same material arranged for speaking aloud in about 90 seconds. It opens with the strongest point, that constructor injection makes required dependencies explicit when an object is created, and keeps the supporting points ready in case the interviewer wants more. After that come the follow-up questions you should expect next, such as whether constructor injection prevents circular dependencies.

That is the shape of all 5,000+ answers: a short answer first, the idea from the beginning, the failure before the fix, code with results beside it, a diagram you can step through, and what to say. If you are short on time, each answer also has a Quick revision view and a Practice view that hides the answer until you ask for it.

## How it was made

I want to be direct about this, because readers deserve to know. I did not type 5,000+ answers by hand. I built the site with Claude Code and Codex, and the answers are researched and drafted with [Scrivio](https://github.com/srinivas-reddy-gouru/scrivio), a writing tool I built that works with an AI model.

What I brought to it is the way the answers explain things. I have been writing technical articles for a while, and over time I settled into a pattern: say the short answer, go back to the beginning of the idea, show what breaks, then show the fix. I turned that pattern into written rules, and every answer in the library has to follow them. The plan of 201 topics is mine as well.

It also matters where the questions come from, and there are two kinds.

The 5,000+ written questions were created for practice, from that topic plan. They are not taken from real interviews, and I do not claim that any company has asked them.

The 100 coding questions are different. They are adapted from a collection of public interview write-ups, the kind of post where a candidate describes the rounds they went through. After merging different wordings of the same task, that collection holds 2,832 coding questions. The site publishes the 100 that were reported 15 times or more, and each page shows its own count.

A count like "Reported 156 times" needs to be read carefully. It is a count inside that one collection, which leans heavily towards entry-level and campus interviews because those are the ones people write up most. It is not a measure of how often a question is asked across the industry, and no employer has confirmed any of it. Every question was also reworded, so the original text of a write-up is not reproduced on the site.

## What is checked, and what is not

An AI model can write a confident paragraph that is wrong, so the checking matters more than the drafting. Here is what the [library’s validation process](https://scrivio-interview-library.netlify.app/how-it-is-made/) covers.

Every answer passes an automated check of its structure before it is published. The check confirms that all the parts are present, the lengths are within limits, and the diagrams are well formed.

The coding solutions get a stronger check. Each one was compiled and run on Java 21, and every line the program prints was compared with the comment written beside the statement that prints it. Each solution also lists what it assumes, such as whether the input may be empty or whether values may repeat, and executable assumptions were tested with representative inputs. Points that cannot be demonstrated by a run, such as interview input-size expectations, were checked against the code.

Now the limit. These checks are automatic. They catch a missing part, a program that does not run, and a result that does not match its comment. They are not the same as an expert reading every answer line by line, and the library as a whole has not had that reading.

So please use an answer as a carefully prepared study note, not as a reference manual. Where a detail really matters, confirm it against the official documentation, which most answers link at the end. Each answer also lists its own checks and the versions it names under "About this answer".

## Try it, and tell me where it is wrong

If you have an interview coming up, open the [Scrivio interview library](https://scrivio-interview-library.netlify.app/), choose your level, and start with one of the three paths. The Spring Boot path, for example, is 16 questions and about an hour and a half of reading. If you only have ten minutes, pick one question and use the Practice view to answer it aloud before you reveal the answer.

If you are not interviewing, I would still value your eyes on it. Pick a topic you know deeply and read two or three answers the way you would review a pull request. Every answer ends with "Report an issue with this answer", which gives you a line holding the address of the page. Send me that line on LinkedIn or GitHub with what you found, and I will fix it.

I am still adding to the library, and the next step is detailed explanations of the concepts behind the questions. A library this size will have mistakes in it. The Foojay community is exactly the group of people who can spot them, and every correction makes it more useful for the next person preparing for an interview.
