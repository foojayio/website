---
title: "An approval nobody is waiting for"
date: "2026-12-14"
description: "An operator approves a reply written hours ago, after the node that asked for it has restarted. The decision is stored, and nothing happens. Who can act on it?"
authors:
  - "mauro-mura"
image: "cover.jpg"
categories:
  - "Design Patterns"
  - "Databases"
  - "AI"
related_posts:
  - "when-an-agent-dies-after-saying-yes"
  - "building-an-ai-powered-operations-assistant-with-spring-ai-and-mongodb-atlas-part-3-stateful-workflows-and-human-in-the-loop"
  - "durable-execution-is-a-property-not-a-product"
  - "agent-tool-calls-run-twice"
  - "idempotent-write-paths-keeping-an-integration-pipeline-correct-when-messages-repeat"
  - "this-cant-possibly-work-what-i-learned-at-a-temporal-io-workshop-on-durable-execution"
---

A customer writes that their card was charged twice. One agent classifies the ticket as a billing
issue and hands it to a specialist agent. The specialist searches a knowledge base and has an LLM write a
draft reply. The draft doesn't go out by itself. Models get things wrong, so in this helpdesk no
reply reaches a customer until an operator approves it, and the operator has up to eight hours to
do that.

Meanwhile the service restarts for a deploy. Then the operator approves. In the database the
request now says `APPROVED`, the ticket is still `AWAITING_APPROVAL`, and the reply never leaves.
When I reproduced this, the only line Agenor logged about the decision was at DEBUG, because on PostgreSQL
its approval gate doesn't know whether another node is waiting for the decision. At the default INFO level, the log
says nothing.

The decision is there, stored. Nobody is left to carry it out.

## The next step lived in memory

The helpdesk asks for approval through Agenor's `ApprovalGate`, backed by PostgreSQL.
`requestApproval` stores the request in a table and returns a `CompletableFuture` that completes
when the operator decides. Sending the reply is a callback on that future, in the JVM that asked,
with the draft in memory. The request and the decision survive a restart, and the callback
doesn't. Agenor's documentation lists this as a known constraint. The future lives only in the JVM
that created it, and re-attaching one after a restart is out of scope.

The conversation between the two agents had already ended. The specialist answers
`INFORM "awaiting approval"` as soon as the draft is queued, because a dialogue between agents
lasts seconds and an approval can take a working day. Closing the conversation early, though, doesn't
take care of what has to happen after the decision.

## A request that carries everything

Along with the request, the helpdesk stores two things. One is the name of the action,
`send-reply`. The other is the whole draft, with the recipient, the subject, the body, the
ids of the knowledge base documents it was written from and the ticket id.

```java
Draft draft = new Draft(ticket.id(), category.key(), ticket.sender(),
        "Re: " + ticket.subject(), reply.content(),
        sources.stream().map(KnowledgeDocument::id).toList());
ApprovalRequest approval = ApprovalRequest.of(getAgentId(), ReplySender.ACTION, draft,
        APPROVAL_TIMEOUT, Map.of("ticketId", ticket.id().toString()));
```

The table and its `payload` column belong to Agenor; what goes into the payload is up to the
application. Here it's everything needed to send the reply, so whoever finds an `APPROVED` row can
act on it without ever having seen the draft.

Any system that waits for a person's approval has to decide what to store when it asks for one.
If it stores only "approve request 42?" and the rest sits in a callback or in the
memory of whoever asked, the decision is useless after a restart.

Put everything needed to carry out the decision into the approval request.

## Whoever finds the decision

Every five seconds `OrphanDecisions` reads the gate's table, looking for requests the operator has
decided and nobody has carried out yet. It only takes the ones whose action some executor knows how to
handle. For each one it picks the executor by action name and hands it the payload as stored. The
executor for `send-reply` rebuilds the draft from it and writes the reply to the outbox.

`OrphanDecisions` knows nothing about tickets, and neither it nor the executor needs the process
that asked for the approval. They can run on any node, including one started after the request was
made. That works only because the request already holds everything.

## Carried out once

Without a restart, the decision reaches the future and the callback sends the reply. The recovery
loop still sees the same decided row in the table, so there are two ways to reach the action.

```mermaid
flowchart TB
    accTitle: Two paths to the same action
    accDescr: The operator's decision is stored with the request. The callback in the JVM that asked is lost on a restart; OrphanDecisions, on any node, reads the table. Both go through executeOnce, which writes executed_decision and the outbox in one transaction. Sending the email is outside it.
    op([Operator]) -- decides --> req[("Approval request<br/>action + payload + decision")]
    subgraph jvm["JVM that asked: gone after a restart"]
        cb["Callback on the future<br/>(draft in memory)"]
    end
    req -. "only if the future still exists" .-> cb
    req -- "every 5 s" --> orphan["OrphanDecisions<br/>(any node)"]
    cb --> once{{executeOnce}}
    orphan --> once
    subgraph tx["One transaction"]
        ex[("executed_decision")]
        out[("outbox")]
    end
    once --> tx
    out -. "outside the example" .-> mail[Email]
```

Both go through this method:

```java
public boolean executeOnce(String requestId, Runnable action) {
    return Boolean.TRUE.equals(transaction.execute(status -> {
        int inserted = jdbc.sql("INSERT INTO executed_decision (request_id) VALUES (?) ON CONFLICT DO NOTHING")
                .param(requestId)
                .update();
        if (inserted == 1) {
            action.run();
        }
        return inserted == 1;
    }));
}
```

Whichever path gets there first inserts a row into `executed_decision` and runs the action, in the
same transaction. The second one inserts nothing and does nothing. If the action throws, the
transaction rolls back that row as well, and the next loop tries again. Inside the action, the
ticket moves to `SENT` only if it's still `AWAITING_APPROVAL`, through a conditional `UPDATE` like the
one in [the post on an agent that dies after saying yes](https://foojay.io/today/when-an-agent-dies-after-saying-yes/).

The outbox row is committed once, in the same transaction that writes the `executed_decision` row.
Here a second attempt at the action is harmless, because the effect is a database row that the same transaction can check.

`executeOnce` covers only what's written inside that transaction. Sending the email from the outbox
is a separate step, outside the example, and a payment would be one too. Neither can be rolled back
with the row, so for those whoever receives the effect has to recognise a repeat.

## With any runtime

Agenor doesn't re-attach the future, and after a restart it doesn't hand the decision to anyone.
In the helpdesk the recovery is application code. `OrphanDecisions` and the interface of its
executors know nothing about tickets. An executor can't avoid knowing the application, because it
carries out the action. The one for `send-reply` writes the reply to the outbox and moves the ticket
to `SENT`.

A human decision outlives the process that asked for it only if what's needed to act outlives it
too. If the runtime can resume a wait after a restart, the runtime keeps that. If it
doesn't, the request has to. Either way the action can be attempted more than once, after
a resume or along two paths, as here, so repeating it must not produce a second effect.

## Try it

I reproduced it on
[`agenor-example-helpdesk`](https://github.com/mauro-mura/agenor-example-helpdesk/tree/v0.1.1) at
`v0.1.1`, with Agenor 0.42.0 from Maven Central and PostgreSQL and Ollama from the repository's
`compose.yml`. With Java 21, Maven and Podman or Docker with Compose, start the two containers,
pull two models once and start the application:

```bash
git clone --branch v0.1.1 https://github.com/mauro-mura/agenor-example-helpdesk.git
cd agenor-example-helpdesk
podman compose up -d postgres ollama             # or docker compose
curl localhost:11434/api/pull -d '{"model":"qwen3:4b-instruct","stream":false}'
curl localhost:11434/api/pull -d '{"model":"nomic-embed-text","stream":false}'
mvn spring-boot:run
```

From another terminal, send a ticket. The first command prints its id:

```bash
curl -s localhost:8081/tickets -H 'Content-Type: application/json' \
  -d '{"sender":"jane@example.com","subject":"Charged twice","body":"My card was charged twice this month."}'
curl -s localhost:8081/tickets/<id>/state        # AWAITING_APPROVAL once the draft is queued
```

Once the ticket is `AWAITING_APPROVAL`, stop the application with Ctrl+C and start it again with
the recovery off:

```bash
mvn spring-boot:run -Dspring-boot.run.arguments="--helpdesk.orphan-decisions.enabled=false"
```

From the second terminal, approve the draft:

```bash
curl -s localhost:8081/approvals                 # the requestId of the draft
curl -s localhost:8081/approvals/<requestId> -H 'Content-Type: application/json' -d '{"choice":"APPROVE"}'
curl -s localhost:8081/tickets/<id>/state        # still AWAITING_APPROVAL
curl -s localhost:8081/tickets/<id>/outbox       # empty
```

With the recovery off, the ticket stays `AWAITING_APPROVAL` and the outbox stays empty. Restart
once more with the recovery on (the default), and the application runs its first recovery loop as
soon as it's up. When I ran it, the reply was in the outbox 61 milliseconds after startup finished,
with the log line `carried out by the recovery`. The test
`anApprovalAfterARestartReachesTheOutbox` runs the same path in the repository's integration suite
and checks that only one reply reaches the outbox.
