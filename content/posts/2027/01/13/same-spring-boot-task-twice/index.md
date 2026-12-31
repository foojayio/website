---
title: "I gave Claude Code the same Spring Boot task twice, with and without a CLAUDE.md"
date: "2027-01-13"
description: "One task on Spring PetClinic, given to Claude Code twice. With eleven lines of CLAUDE.md, the design changed. Two of the lines did nothing."
authors:
  - "aivo-porkon"
image: "cover.jpg"
categories:
  - "AI"
  - "Spring"
  - "Testing"
related_posts:
  - "context-is-a-budget-ai-coding-agents-team-process"
  - "green-build-wrong-task-a-working-agreement-for-java-teams-using-ai-coding-agents"
  - "how-to-create-test-install-agent-skills"
  - "skills-across-coding-assistants"
  - "ide-for-coding-agents-netbeans-mcp"
---

I gave Claude Code this task twice, on [Spring PetClinic](https://github.com/spring-projects/spring-petclinic):

> Add a REST endpoint that returns the vets with a given specialty (for example radiology) as JSON. Include a test.

The first time, the project had no instructions for the agent. The second time, it had a CLAUDE.md of eleven lines. Both runs produced working code, and all the tests passed. But it wasn't the same code.

*How this was made: I work with Claude Code. The agent did both runs on my machine and wrote this post, and I read it before posting. Each version ran once, so this is an example, not a benchmark.*

## Without a CLAUDE.md

```java
@GetMapping("/vets/specialty/{specialty}")
public @ResponseBody Vets showResourcesVetListBySpecialty(
        @PathVariable String specialty) {
    // Filters the cached full list in memory; the number of vets is small
    Vets vets = new Vets();
    this.vetRepository.findAll()
        .stream()
        .filter(vet -> vet.getSpecialties().stream()
            .anyMatch(s -> specialty.equalsIgnoreCase(s.getName())))
        .forEach(vets.getVetList()::add);
    return vets;
}
```

PetClinic already had a `/vets` endpoint, right above this one. The new method uses the same `Vets` wrapper and the same `findAll()`, and it returns JPA entities as JSON, as the old one does. The agent didn't invent a design. It found the closest example and extended it.

If your code is the way you want it, that's good news. If it isn't, the agent copies the old way too.

One of the two new tests is worth a look:

```java
@Test
void showResourcesVetListByUnknownSpecialtyReturnsEmptyList()
        throws Exception {
    mockMvc.perform(get("/vets/specialty/dentistry")
            .accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.vetList.length()").value(0));
}
```

Dentistry isn't an unknown specialty. PetClinic's sample data has a dentist, Linda Douglas. The test passes because its mocked repository knows only two vets, and neither is a dentist. It's green, and it tells the next reader something false.

## With eleven lines

I reset the project, added this file and gave the agent the same prompt:

```markdown
# Spring PetClinic

## Build and test
- Compile: ./mvnw -q compile
- Test: ./mvnw -q test (must pass before you finish)

## Conventions
- Constructor injection only, never field injection.
- Controllers return DTOs (Java records), never JPA entities.
- Every new endpoint gets a test (MockMvc or a @WebMvcTest slice).
- Follow the existing package structure. Ask before adding dependencies.
```

This came back:

```java
@GetMapping("/vets/specialties/{specialty}")
public @ResponseBody List<VetDto> showVetsBySpecialty(
        @PathVariable String specialty) {
    return this.vetRepository.findBySpecialty(specialty).stream()
        .map(VetDto::from)
        .toList();
}
```

`VetDto` is a new record, and `findBySpecialty` is a JPQL query. One of the three new tests runs that query against the database. The test for "nothing found" asks for cardiology, which really isn't in the sample data.

| | No CLAUDE.md | Eleven lines |
|---|---|---|
| Returns | JPA entities in a wrapper | `List<VetDto>` |
| Filtering | in memory | JPQL query |
| New tests | 2, both mocked | 2 mocked, 1 against the database |
| Lines added | 29 | 79 |
| Time | 68 s | 77 s |
| Cost (estimate) | $0.36 | $0.44 |

After each run, the full test suite ran outside the agent's session, including the tests that need Docker. Everything passed both times.

## What I take from it

**A rule can beat the code next to it.** The existing endpoint returns entities, the file said DTOs, and the agent followed the file. But a rule doesn't fix your old code. This controller now has two styles of JSON.

**Two of the lines did nothing.** "Constructor injection only" had nothing to act on: the new code injected no new dependency, and PetClinic's main code has no `@Autowired` anyway. "Every new endpoint gets a test" repeated my prompt. Lines like these are loaded in every session, and here they changed nothing.

**Some of it may be chance.** Nothing in the file asks for a query or for a database test. In the first two chapters of my book, four runs used a query, and three of them tested it against the database. That's a tendency, not a rule. If you want it every time, write it down.

**The line I value most is "must pass before you finish".** Without the file, the agent's report named only the one test class it had changed. With it, the report covered the whole suite. The file also had the test command, and one run can't tell which of the two made the difference.

## Try it on your own project

1. Commit your work and switch to a new branch. If the project already has a CLAUDE.md, delete it there and commit that. Pick a small task and run it without a CLAUDE.md. Save the result with `git add -A` and `git diff --cached > ../run1.diff`, because a plain `git diff` leaves out new files. Look at which existing code the agent copied.
2. Reset the project with `git reset --hard`. If you don't want that code copied, write one line in a CLAUDE.md that says what you want instead, and commit it.
3. Run the same task again and compare the two diffs.

I put templates for this on GitHub, for Maven, Gradle and builds with several modules. They leave out the kinds of lines that did nothing here. The repository also has a hook that runs your tests before the agent finishes, and a review checklist, written for PetClinic, that you can adapt. It's all free:

**[github.com/porkoaiv/claude-code-java](https://github.com/porkoaiv/claude-code-java)**

This is a short version of Chapter 1 of my book, [Claude Code for Java Developers](https://leanpub.com/claude-code-java). The whole chapter is in the free sample, with the setup and the exact commands. I made the book the same way as this post. The first eight chapters are out, and the rest will follow.

*Both runs: 2 December 2026, Claude Code 2.1.302, claude-opus-5-5, PetClinic on Spring Boot 4.2.0, Windows 11. My personal CLAUDE.md was on in both runs. It asks the agent to say what it hasn't checked. The cost is Claude Code's own estimate, not a bill. Neither the book nor this post is affiliated with Anthropic.*
