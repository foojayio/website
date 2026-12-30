---
title: "Fewer false positives when an AI looks for dead code in Java"
date: "2027-01-07"
description: "Why my AI dead-code skill reported a MyBatis class that was in use, and how a Python script that collects the facts first fixed it."
authors:
  - "daniel-de-la-concepcion"
image: "cover.jpg"
categories:
  - "AI"
  - "Developer Tools"
related_posts:
  - "ai-assisted-unused-dead-code-removal"
  - "how-to-find-dead-code-in-your-java-services"
  - "reviewing-ai-generated-code"
---

I built `code-audit`, a plugin for Claude Code, because I didn't want to go through the false positives that IDEs give when they look for dead code. When I first tried it on [spring-boot-realworld-example-app](https://github.com/gothinkster/spring-boot-realworld-example-app), an open-source example application built with Spring Boot and MyBatis, its only finding was a false positive. I thought my skill was as bad as the IDEs or worse.

The problem was that the model reported a class as unused without having seen the configuration that used it. I added a Python script that collects that information before the model starts, and I changed to a larger model. In the next trial the false positive was gone, and each run cost more. This article shows five examples of what went wrong, what the script did about them and what the trial does not show.

## How the first version worked

The first version of the skill was only a Markdown file with instructions for the model. It said which kinds of dead code to look for, which search commands to use and which frameworks to be careful with. The model decided what to search for, read the results and wrote a report. It used Claude Haiku, a small and cheap model.

I tried it on two Spring projects, spring-boot-realworld-example-app and [spring-petclinic-rest](https://github.com/spring-petclinic/spring-petclinic-rest). `code-audit` also has a skill that reviews logging, which worked in the same way, and I tried that one on [Traccar](https://github.com/traccar/traccar), an open-source GPS tracking server. These were the errors in the reports.

## Example 1: a class that was in use

spring-boot-realworld-example-app had 116 Java files. The report said that nothing used the class `DateTimeHandler`, and gave this reason:

> nothing in `src/main/resources` (no `typeHandler=` attribute or `type-handlers-package` setting) […] registers it explicitly.

However, `src/main/resources/application.properties` contained that setting ([the version I tested](https://github.com/gothinkster/spring-boot-realworld-example-app/blob/ee17e31aafe733d98c4853c8b9a74d7f2f6c924a/src/main/resources/application.properties#L16)):

```properties
mybatis.type-handlers-package=io.spring.infrastructure.mybatis
```

`DateTimeHandler` was in that package, and MyBatis registers the type handlers it finds in the package named there. The class was in use. The report marked the finding as low confidence and said to check it before deleting anything, but checking findings by hand was what I wanted to avoid.

This is a common situation in Java. Spring finds beans through annotations, MyBatis scans packages, `ServiceLoader` reads class names from text files, and Jackson calls getters that no code calls directly. In spring-petclinic-rest, the constants of a class called `Roles` were only used inside the text of an annotation:

```java
@PreAuthorize("hasRole(@roles.VET_ADMIN)")
```

To decide whether a class is unused, you also have to search the configuration for its package, and know which settings register classes. `mybatis.type-handlers-package` does, while `logging.level.com.acme=DEBUG` only names a package.

## Example 2: dead code that it missed

False positives were not the only problem. In spring-petclinic-rest, the report said:

> No dead code was found in the checks I ran.

There was some. One case was an unused import in a test ([source](https://github.com/spring-petclinic/spring-petclinic-rest/blob/04e7c08516b6ae357310b8ed541c749563563081/src/test/java/org/springframework/validation/PetAgeValidatorTest.java#L5-L11)):

```java
import org.mockito.Mockito;
...
import static org.mockito.Mockito.*;
```

The test called `mock(...)` and `when(...)` through the static import, so the first line was not needed. A plain search for `Mockito` doesn't show this, because it also finds the second line.

Another case was a public method that nothing called, not even a test ([source](https://github.com/spring-petclinic/spring-petclinic-rest/blob/04e7c08516b6ae357310b8ed541c749563563081/src/main/java/org/springframework/samples/petclinic/rest/controller/BindingErrorsResponse.java#L81)):

```java
public String toJSON() {
```

The report did say that it had not checked imports or public methods. To check them, you have to take every import and every method and search for each one. The model had checked 11 private methods and about 90 classes. One of its commands had also been refused by my test setup, so it could not check the imports.

## Example 3: a warning without its condition

The logging review of Traccar had three wrong findings. The first one said that the warning in this code should be `INFO`, because it was expected on any machine without systemd ([version 6.18.1](https://github.com/traccar/traccar/blob/v6.18.1/src/main/java/org/traccar/schedule/TaskHealthCheck.java#L48-L62), shortened):

```java
if (... && System.getenv("NOTIFY_SOCKET") != null) {
    try {
        systemD = Native.load("systemd", SystemD.class);
        ...
    } catch (UnsatisfiedLinkError e) {
        LOGGER.warn("No systemd support", e);
    }
}
```

systemd sets `NOTIFY_SOCKET` when it starts a service that reports back to it. This code therefore only ran under systemd, where a missing library was a real problem and a warning was the right level. The model had not taken the `if` into account.

## Example 4: an exception that didn't exist

The second one said that this message left out the exception ([source](https://github.com/traccar/traccar/blob/v6.18.1/src/main/java/org/traccar/web/WebServer.java#L184-L188)):

```java
resourceConfig.registerClasses(CorsResponseFilter.class);
if (resourceConfig.getClasses().stream().filter(ServerResource.class::equals).findAny().isEmpty()) {
    LOGGER.warn("Failed to load API resources");
}
```

It suggested `LOGGER.warn("Failed to load API resources", e)`. There was no `catch` around this code and no variable `e`, so the change would not have compiled. The report even added "verify it's in scope". The same report had two real cases of a missing exception, in `Main` and `LogAction`, and this message looked like them.

## Example 5: a line that could not run

The third one said that a device could fill the log with the warning in this `switch` ([source](https://github.com/traccar/traccar/blob/v6.18.1/src/main/java/org/traccar/protocol/Mta6ProtocolDecoder.java#L77-L83), shortened):

```java
switch (buf.getUnsignedByte(buf.readerIndex()) >> 6) {
    case 0 -> ...
    case 1 -> ...
    case 2 -> ...
    case 3 -> ...
    default -> LOGGER.warn("MTA6 float decoding error");
}
```

An unsigned byte shifted six bits to the right can only be 0, 1, 2 or 3. All four values had their own case, so the `default` never ran and no device could trigger the warning.

## What the errors had in common

In every example, the answer depended on something outside the line that the model was judging:

| Example              | What the model needed to see                |
|----------------------|---------------------------------------------|
| 1. `DateTimeHandler` | A setting in another file                   |
| 2. Import and method | A search of the whole project for each name |
| 3. systemd warning   | The `if` around the `try`                   |
| 4. Missing exception | Whether there was a `catch` around the line |
| 5. `default` branch  | The expression in the `switch`              |

I could have added more instructions, such as "always read the lines around a finding". The model would still have had to decide each time what to search for and when to stop.

## The fix: less AI freedom, tighter targets

Collecting this information doesn't need a language model, so I moved it to a Python script of about 500 lines with no dependencies. The script ran first, and the model started from its output.

For dead code, it listed the imports, methods and classes that nothing referred to. This is part of its output for spring-petclinic-rest, with the paths shortened:

```
== Imports not used in the file: 1
  PetAgeValidatorTest.java:5  org.mockito.Mockito

== Methods whose name nothing in the repository uses: 5
  UserMapper.java:22  no modifier method toRoleDto()  [type has @Mapper]
  UserMapper.java:24  no modifier method toRoleDtos()  [type has @Mapper]
  UserMapper.java:30  no modifier method toRoles()  [type has @Mapper]
  PetTypeRepository.java:33  no modifier method findByName()
  BindingErrorsResponse.java:81  public method toJSON()
```

It also listed the classes that only the configuration mentioned, so that the model would not report them. This was the line for example 1:

```
== NOT DEAD, do not report: types that only configuration or a string registers: 10
  DateTimeHandler.java:16  DateTimeHandler: io.spring.infrastructure.mybatis
    is named in src/main/resources/application.properties:16; has @MappedTypes
```

For logging, it listed the log calls, with the exception available at that point and the surrounding conditionals. These were the entries for examples 3 and 4:

```
TaskHealthCheck.java:60  in TaskHealthCheck(); exception `e` in scope
    LOGGER.warn("No systemd support", e)
    inside: catch (UnsatisfiedLinkError e)
    inside: if (!config.getBoolean(Keys.WEB_DISABLE_HEALTH_CHECK) && System.getenv("NOTIFY_SOCKET") != null)

WebServer.java:187  in initApi(); no enclosing catch block
    LOGGER.warn("Failed to load API resources")
    inside: if (resourceConfig.getClasses().stream()...isEmpty())
```

## What was left for the model

The output was a list of candidates, not of findings. The model then had to open each candidate, read the code around it and decide whether to report it. Three cases show why that step was still needed.

**Generated code.** The three `UserMapper` methods in the list above had no callers in the repository. However, `UserMapper` was a MapStruct interface, and MapStruct generates the implementation when the project is built. The model recognized this and put them under low confidence:

> No hand-written code calls these. `UserMapper` is a MapStruct `@Mapper`, though, and the code generated for `toUser` or `toUserDto` may call them.

**An exception with another name.** The script listed three log calls in Traccar that seemed to leave the exception out. Two of them did. The third was this one ([source](https://github.com/traccar/traccar/blob/v6.18.1/src/main/java/org/traccar/Main.java#L145-L152)):

```java
} catch (Exception e) {
    Throwable unwrapped;
    if (e instanceof ProvisionException) {
        unwrapped = e.getCause();
    } else {
        unwrapped = e;
    }
    LOGGER.error("Main method error", unwrapped);
```

The script looked for `e` in the log call and didn't find it. The exception was there, in the variable `unwrapped`. The reports made from this list included the two real cases and left this one out.

**A right answer for the wrong reason.** In spring-boot-realworld-example-app, the script also marked nine GraphQL classes as registered by the configuration, because `build.gradle` named their package. That line was in fact for a code generator. The classes were in use because of their `@DgsComponent` annotation, which the script printed next to them. Here the mistake did no harm, but it shows that the output of the script has to be read, not trusted.

## Results

I repeated the trial on the same three projects, with Haiku and with a larger model, Claude Sonnet.

|                                                          | Haiku, no script | Haiku, with script | Sonnet, with script |
|----------------------------------------------------------|------------------|--------------------|---------------------|
| `DateTimeHandler` reported as unused                     | yes              | no                 | no                  |
| Unused import and unused method in spring-petclinic-rest | missed           | found              | found               |
| The three wrong logging findings in Traccar              | present          | gone               | gone                |
| Cost of one run                                          | $0.02 to $0.04   | $0.004 to $0.02    | $0.25 to $0.57      |
| Time of one run                                          | 0.8 to 1.5 min   | 0.4 to 1.8 min     | 1.1 to 5.8 min      |

These errors also disappeared with the small model, so the script made the difference there. I still chose Sonnet for both skills, because in other runs, which I don't show here, Haiku reported many candidates without checking them in the code. That is why a run now costs more.

Sonnet also went further than the list. In spring-boot-realworld-example-app, where the script found no unused code, it reported a repository method that only the tests called. It also pointed out that nothing in the code mentioned HATEOAS, although `build.gradle` included `spring-boot-starter-hateoas`. It gave that finding low confidence, because Spring Boot can configure a starter without any code that refers to it.

## Limits of the trial

- It was small: the results above come from three projects, all in Java, with one or two runs per model.
- Claude checked the main findings against the code, but not all of them, and I didn't compile the suggested changes.
- My test setup refused some of the shell commands the model tried to run, in both trials. This may explain part of what was missed in the first one.
- The script matches names without compiling the code. If two methods have the same name and only one is used, it misses the other. It also can't see callers outside the repository.

## Conclusion

An AI should not work on a problem like this alone. It should be accompanied by deterministic data that guides it to the right solution. In this project, that guidance came from two places:

- **Markdown files** with the rules and the steps: what counts as dead code, which frameworks call code without a visible reference, and what to check before reporting a finding. They are the same in every run.
- **Scripts** that collect the facts of each project: what is not referenced, what the configuration registers and which conditions surround a line. For the same code, they give the same answer every time.

The first version of `code-audit` only had the Markdown file. It told the model what to look for, but the model still had to find the facts by itself, and that is where it failed. With the script, the model started from the facts and used its judgment for what a script can't decide, such as whether generated code might call a method.

The next time an AI tool gives you a wrong answer, look at what it needed to know. If it was a rule, write it in a Markdown file. If it was a fact about the code, write a script that collects it. In my case, this helped even with the smaller model.

[`code-audit`](https://github.com/dan323/easier-life-skills/tree/master/plugins/code-audit) is open source under the MIT license. Its skills only write a report and don't edit your files. If you try it on a Java project and get a false positive, please [open an issue](https://github.com/dan323/easier-life-skills/issues) with the finding and the code.

*I wrote this article with the help of Claude, and I reviewed and edited the text.*
