---
title: "Build and Test a Slack App with Spring Boot"
date: "2027-01-20"
description: "Build a Slack app in Java with Spring Boot: a slash command, a form, a button, and tests that run without Slack. No public URL needed."
authors:
  - "james-carman"
image: "bolt-spring-boot-hero.jpg"
categories:
  - "Spring"
  - "Tutorials"
  - "Testing"
related_posts:
  - "introducing-clew"
  - "video-spring-boot-testcontainers-support-for-local-development"
  - "testing-spring-boot-jms-with-activemq-artemis-and-testcontainers"
---

Somebody types `/ticket Printer is on fire` in Slack. A form opens with the title filled in, they pick a priority, and the ticket appears in the support channel with a **Claim** button. The first person to press it gets the ticket, and everybody can see who that was.

{{< gallery cols="1" >}}
ticket-message.png | The ticket message in Slack with its Claim button | Slack message with the ticket Printer is on fire, marked URGENT, opened by a user, with a Claim button
{{< /gallery >}}

We're going to build that app, test it without Slack, and then connect it to a workspace. If you know Spring Boot, you know most of this already. I'll explain the Slack parts as we need them.

The first time I wrote a Slack app, I found it cumbersome, even using [Bolt](https://docs.slack.dev/tools/java-slack-sdk/), Slack's own Java framework. I couldn't find a good Spring Boot starter, and I wanted building a Slack app to feel more like the rest of Spring Boot. So I built [bolt-spring-boot](https://github.com/jwcarman/bolt-spring-boot), an open-source (Apache 2.0) library that runs on top of Bolt and lets you write handlers that look like Spring controllers.

{{< note >}}
This article uses bolt-spring-boot 0.5.0. It's pre-1.0, so a new minor version may change the API. You'll need Java 25 and Spring Boot 4. This is a community project, not affiliated with Slack.
{{< /note >}}

## Setup

Add two dependencies to a Spring Boot 4 project that already has `spring-boot-starter-test`:

```xml
<dependency>
  <groupId>org.jwcarman.slack</groupId>
  <artifactId>bolt-socket-spring-boot-starter</artifactId>
  <version>0.5.0</version>
</dependency>
<dependency>
  <groupId>org.jwcarman.slack</groupId>
  <artifactId>bolt-spring-boot-test</artifactId>
  <version>0.5.0</version>
  <scope>test</scope>
</dependency>
```

The first dependency uses [Socket Mode](https://docs.slack.dev/apis/events-api/using-socket-mode/), a Slack feature where your app connects out to Slack, and commands and clicks arrive over that connection. Your laptop doesn't need a public URL or a tunnel.

I'll show the interesting parts here. They won't compile alone, so take the other classes and the imports from the [full source](https://github.com/jwcarman/bolt-spring-boot/tree/0.5.0/bolt-spring-boot-examples/tickets).

## Open a form

Slack calls a form in a pop-up window a modal. Here's the command that opens ours:

```java
@SlackController
public class TicketHandlers {

  // constructor and other handlers ...

  @SlashCommand("/ticket")
  public Response openForm(
      @TriggerId String triggerId, @CommandText String title, SlashCommandContext context)
      throws IOException, SlackApiException {
    var opened =
        context
            .client()
            .viewsOpen(request -> request.triggerId(triggerId).view(TicketBlocks.form(title)));
    return opened.isOk()
        ? context.ack()
        : context.ack("Sorry, the form didn't open: " + opened.getError());
  }
}
```

`@CommandText` is whatever the user typed after `/ticket`. The trigger ID is Slack's proof that a user just did something, and you need one to open a modal. It works once, and it expires after three seconds.

`SlashCommandContext` and the client come from Bolt. For errors such as an expired trigger, the client doesn't throw. It returns a response with `ok` set to false, so check `isOk()`. It does throw when the connection fails or Slack answers with an HTTP error.

The modal is built with Slack's own classes. In `TicketBlocks.form`, `priorities` holds one option for each value of the `Priority` enum (`LOW`, `NORMAL`, and `URGENT`):

```java
return view(
    v ->
        v.type("modal")
            .callbackId("create-ticket")
            .title(viewTitle(t -> t.type("plain_text").text("New ticket")))
            .submit(viewSubmit(s -> s.type("plain_text").text("Create")))
            .blocks(
                asBlocks(
                    input(
                        i ->
                            i.blockId("title")
                                .label(plainText("Title"))
                                .element(plainTextInput(t -> t.initialValue(title)))),
                    input(
                        i ->
                            i.blockId("priority")
                                .label(plainText("Priority"))
                                .element(staticSelect(s -> s.options(priorities)))))));
```

Type `/ticket Printer is on fire`, and this is what opens:

{{< gallery cols="1" >}}
ticket-form.png | The New ticket form in Slack | Slack modal form with a filled-in title, a Priority menu and a Create button
{{< /gallery >}}

Remember three names: the callback ID `create-ticket`, and the block IDs `title` and `priority`.

## Read the form

The callback ID picks the handler, and the block IDs fill in a record:

```java
public record TicketForm(String title, Ticket.Priority priority) {}

@ViewSubmission("create-ticket")
public Response create(@UserId String userId, TicketForm form, ViewSubmissionContext context)
    throws IOException, SlackApiException {
  var opened = tickets.open(form.title(), form.priority(), userId);
  if (opened.isEmpty()) {
    return context.ackWithErrors(
        Map.of("title", "There is already an open ticket with this title"));
  }
  var ticket = opened.get();
  var posted =
      context
          .client()
          .chatPostMessage(
              message ->
                  message.channel(channel).text("New ticket").blocks(TicketBlocks.open(ticket)));
  if (!posted.isOk()) {
    tickets.discard(ticket);
    return context.ackWithErrors(
        Map.of("title", "Couldn't post the ticket: " + posted.getError()));
  }
  return context.ack();
}
```

`tickets` is an ordinary Spring service that keeps tickets in a map. Its `open` method returns empty if an unclaimed ticket has the same title.

Slack sends the priority as text, and the library turns it into the enum. `ackWithErrors` keeps the modal open and shows the message next to the field with that block ID, much like a validation error on a web page.

{{< gallery cols="1" >}}
ticket-form-error.png | The form with a duplicate title error | The same Slack form with the error There is already an open ticket with this title under the Title field
{{< /gallery >}}

A submitted modal doesn't say which channel it came from, so the app posts every ticket to one channel, which you set with the `tickets.channel` property.

If Slack refuses the post, the handler discards the ticket, so the user can send it again. Some failures are harder to judge. Slack says that after an `internal_error` or a `fatal_error`, part of the work may have been done, so the message may be in the channel without a ticket behind it. After a timeout, the call throws, the ticket stays in the map, and the post may or may not have arrived. A real app should save that state and retry.

## Claim the ticket

The message has a button with the action ID `claim`, and the ticket's ID as its value:

```java
@BlockAction("claim")
public void claim(@UserId String userId, @ActionValue String ticketId, ActionContext context)
    throws IOException {
  var ticket = tickets.claim(ticketId, userId);
  if (ticket.isEmpty()) {
    context.respond("That ticket no longer exists.");
    return;
  }
  context.respond(
      message ->
          message
              .replaceOriginal(true)
              .text("Ticket claimed")
              .blocks(TicketBlocks.claimed(ticket.get())));
}
```

The response replaces the original message with one that has no button. What if two people click at once? The methods of `Tickets` are `synchronized`, so the first claim wins, and the second person sees who got it.

If the update fails after the claim is saved, the button stays. Anyone can press it again: the owner doesn't change, and the message gets another try.

`TicketBlocks` shows the title as plain text. If it used Slack's own markup, a ticket titled `<!channel>` would notify everybody in the channel.

## Test it without Slack

We have a whole app now, and we haven't needed a Slack account yet. The test module puts a mock in Slack's place and sends your app what Slack would:

```java
@AutoConfigureMockSlack(manifest = "manifest.json")
@DisplayNameGeneration(DisplayNameGenerator.ReplaceUnderscores.class)
@SpringBootTest(
    webEnvironment = WebEnvironment.NONE,
    properties = {"slack.app-token=xapp-test", "slack.bot-token=xoxb-test", "tickets.channel=C42"})
class TicketsExampleAppIT {

  @Autowired private SlackSender sender;
  @Autowired private MockSlack slack;
  @Autowired private ApplicationContext context;

  // more tests ...

  @Test
  void a_submitted_form_is_posted_to_the_channel() {
    submit("Printer is on fire");

    assertThat(slack.calls("chat.postMessage"))
        .singleElement()
        .satisfies(
            call -> {
              assertThat(call.parameter("channel")).isEqualTo("C42");
              assertThat(call.parameter("blocks")).contains("Printer is on fire", "URGENT", "@U1");
            });
  }

  @Test
  void the_manifest_matches_the_handlers() {
    assertThat(SlackManifest.read(Path.of("manifest.json")).problems(context)).isEmpty();
  }

  private SlackReply submit(String title) {
    return sender.submitView(
        "create-ticket",
        """
        {"title": {"x1": {"type": "plain_text_input", "value": "%s"}},
         "priority": {"x2": {"type": "static_select", "selected_option": {"value": "URGENT"}}}}"""
            .formatted(title));
  }
}
```

If your project came from Spring Initializr, delete its generated `contextLoads` test. It has no mock, so with your real tokens set it would connect to Slack.

### Let a test write the manifest

The last test is about the manifest, a file that tells Slack what your app has: its commands, settings, and permissions. You don't have to write it from scratch.

Run the tests without one (delete `manifest.json` if you started from the full source). In a Spring Initializr project, use `./mvnw test -Dtest=TicketsExampleAppIT`, because Maven skips names ending in `IT` by default. The manifest test writes the file for you, and then fails with the message below, where I've shortened the path. The other tests fail on that first run too, because the file isn't there yet.

```text
manifest.json did not exist. It now has a manifest for the handlers. Check it, replace every <TODO> and run the test again:
  display_information.name
  features.bot_user.display_name
  features.slash_commands[0].description
```

The new file has `/ticket`, Socket Mode, and the setting that buttons and modals need. Fill in the description and the names, which are already there if you've set `spring.application.name`. Then run the tests again. Now the tests that post a ticket fail:

```text
The application called chat.postMessage, which needs the scope chat:write, but the manifest's oauth_config.scopes.bot has only commands
```

A scope is a permission. The manifest test only looks at your handlers, so it can't know that one of them posts messages. The mock can, because it sees the call. Add the scope to `manifest.json`, and the tests pass:

```json
"bot": [
  "chat:write",
  "commands"
]
```

The mock answers every call with `{"ok": true}` unless you tell it otherwise, so it will accept a modal that Slack would reject. I also wrote the submitted values by hand, so they prove nothing about the modal itself. That's why the full source has another test that checks the modal's block IDs. You still have to try the app in Slack.

## Connect it to Slack

Use a workspace where you're allowed to install apps:

1. At [api.slack.com/apps](https://api.slack.com/apps), create an app from a manifest, and paste in your `manifest.json`.
2. Under **Basic Information**, find **App-Level Tokens**, and generate a token with the scope `connections:write`. It starts with `xapp-`, and lets your app open the connection.
3. Under **Install App**, install it to your workspace, and copy the **Bot User OAuth Token**. It starts with `xoxb-`, and lets your app call Slack.
4. Pick a channel for the tickets, and invite the bot to it with `/invite @Tickets`, or whatever you named it. Until you do, the post fails.

Set the two tokens, and the channel's ID rather than its name. Spring Boot reads `TICKETS_CHANNEL` as `tickets.channel`, so there's no configuration file to write:

```bash
export SLACK_APP_TOKEN=xapp-...
export SLACK_BOT_TOKEN=xoxb-...
export TICKETS_CHANNEL=C...
```

Treat the tokens like passwords, and don't commit them. In that same terminal, run `./mvnw spring-boot:run` (the example's README has the command for the full source), and type `/ticket Printer is on fire` in a channel. Slash commands don't work inside threads. If your own project starts and exits straight away, check that `SLACK_APP_TOKEN` is set.

## What goes wrong

**Some mistakes stop the application from starting.** I added a button handler that asked for `@CommandText`, which only a command has:

```text
The @CommandText parameter of public void com.example.tickets.MoreHandlers.close(java.lang.String) has no value: a BlockActionRequest does not have one.
```

Two handlers for the same command stop it too.

**A mismatched field doesn't stop it.** If the record says `summary` and the modal says `title`, you find out when somebody submits the form, or when a test does:

```text
No input for 'summary'. The modal has these, by block ID: {title=[x1], priority=[x2]}
```

**Slack waits three seconds.** Commands, clicks, and submissions all need an answer by then. Hand slow work to another thread, and send the result when it's ready. Open modals first, though, because the trigger expires too. The mock holds you to the same limit: I made a handler take four seconds, and the test got a 504.

**The tickets are in memory.** They're gone after a restart. Don't run two instances like this either, because Slack may send a click to the one that has never heard of the ticket. Use a database for anything real.

**Socket Mode has limits.** An app can have up to 10 connections, and it can't be listed in the Slack Marketplace. For production, Slack recommends HTTP for the highest reliability, and calls Socket Mode a reliable option behind a firewall.

## Try it

The [ticket app](https://github.com/jwcarman/bolt-spring-boot/tree/0.5.0/bolt-spring-boot-examples/tickets) is a good place to start. Swap the map for a database, or add a button that closes a ticket. The [documentation](https://jwcarman.org/bolt-spring-boot/) covers the rest:

- [Getting Started](https://jwcarman.org/bolt-spring-boot/guides/getting-started/), including HTTP and OAuth
- [Handlers](https://jwcarman.org/bolt-spring-boot/guides/handlers/), for everything a method can handle and return
- [Testing](https://jwcarman.org/bolt-spring-boot/guides/testing/), for the mock and the manifest
- [Deployment](https://jwcarman.org/bolt-spring-boot/guides/deployment/), including native images

If you build something with it, or something is still cumbersome, please [open an issue](https://github.com/jwcarman/bolt-spring-boot/issues).
