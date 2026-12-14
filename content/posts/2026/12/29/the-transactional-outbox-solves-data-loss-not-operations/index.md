---
title: "The Transactional Outbox Solves Data Loss, Not Operations"
date: "2026-12-29"
description: "Treat a transactional outbox as a production queue: monitor backlog age, bound retries, preserve ordering, and recover safely from duplicate publication."
authors:
  - "ishan-shah"
image: "transactional-outbox-operations.jpg"
categories:
  - "Kafka"
  - "Spring"
  - "Databases"
related_posts:
  - "reliable-spring-boot-transactional-outbox"
  - "testing-kafka-consumer-recovery-contracts-with-testcontainers-and-junit"
  - "event-driven-architecture-in-java-and-kafka"
  - "when-not-to-use-event-driven-architecture-eda"
  - "when-the-producer-is-gone"
  - "event-driven-architecture-and-change-data-capture-made-easy"
---

The transactional outbox is usually introduced as a cure for the dual-write
problem. A Java service stores a business change and an event in the same
database transaction. A relay publishes the event later. If the process stops
after the commit, the event is still durable and can be retried.

That is the right starting point, but it is not the end of the design.

In production, the first outbox incident often does not look like data loss. It
looks like a queue that stopped moving. One malformed row is retried forever.
A broker acknowledgement is lost, so an event is published twice. A hot
aggregate monopolizes a partition. A worker dies while holding a batch. The
table grows until every polling query gets slower.

The lesson I have learned from event-driven systems is that an outbox does not
remove distributed-systems failure. It converts an unsafe, invisible gap into
durable, observable work. That is a major improvement, but the work now needs
an operating contract.

This article focuses on that contract: leases, ordering, duplicate publication,
poison rows, backlog signals, and recovery drills. The examples use PostgreSQL,
Spring, and Kafka, but the failure model applies to any database-backed relay.

## Define The Guarantees Before The Table

"We use the outbox pattern" is not a guarantee. A useful design states what the
system promises at each boundary.

| Concern | Practical guarantee |
|---|---|
| Originating transaction | Business data and the outbox row commit or roll back together. |
| Publication | Every committed outbox row is retried until it is published or explicitly quarantined. |
| Delivery | Publication is at least once; duplicate broker records are possible. |
| Ordering | Events are ordered only inside a defined scope, usually one aggregate or Kafka key. |
| Failure ownership | A row cannot retry forever without becoming visible to an operator. |
| Recovery | A stopped worker cannot own work indefinitely. |
| Retention | Published rows are retained long enough to investigate and then removed predictably. |

The third row is the one teams most often understate. A relay cannot atomically
commit a PostgreSQL update and a Kafka broker acknowledgement in one ordinary
transaction. If Kafka accepts a record and the relay stops before marking the
outbox row as published, the next attempt publishes the record again.

That is not a broken outbox. It is the expected ambiguity at the boundary
between two systems. Consumers need an idempotency strategy.

## Store The State You Will Need During An Incident

A minimal table with `id`, `payload`, and `published` can demonstrate the
pattern. It does not give an operator much to work with at 2 a.m.

The following PostgreSQL schema makes the relay state explicit:

```sql
create table outbox_event (
    id                 uuid primary key,
    aggregate_type     text        not null,
    aggregate_id       text        not null,
    aggregate_version  bigint      not null,
    event_type         text        not null,
    schema_version     integer     not null,
    payload            jsonb       not null,
    occurred_at        timestamptz not null,
    available_at       timestamptz not null,
    status             text        not null,
    attempts           integer     not null default 0,
    lease_owner        text,
    lease_token        uuid,
    lease_until        timestamptz,
    published_at       timestamptz,
    last_error_code    text,
    last_error_message text,
    unique (aggregate_type, aggregate_id, aggregate_version)
);

create index outbox_ready_idx
    on outbox_event (available_at, occurred_at, id)
    where status in ('PENDING', 'IN_FLIGHT');
```

The event ID is stable across every publication attempt. The aggregate version
gives ordering a business meaning instead of relying on wall-clock time. The
schema version makes incompatible payloads diagnosable. The lease fields let a
different worker recover abandoned work. The error fields preserve a bounded,
searchable explanation without requiring an operator to reconstruct it from
application logs.

Keep large stack traces out of the hot table. Store a compact error code and a
truncated message there, then link to logs or traces with the event ID.

## Claim Work With A Lease

Multiple service instances should not publish the same row concurrently. A
common PostgreSQL approach is to claim a small batch with `FOR UPDATE SKIP
LOCKED`, update the lease, and commit the claim quickly.

```sql
with candidates as (
    select candidate.id
    from outbox_event candidate
    where (
        (
            candidate.status = 'PENDING'
            and candidate.available_at <= clock_timestamp()
        ) or (
            candidate.status = 'IN_FLIGHT'
            and candidate.lease_until < clock_timestamp()
        )
    )
    and not exists (
        select 1
        from outbox_event earlier
        where earlier.aggregate_type = candidate.aggregate_type
          and earlier.aggregate_id = candidate.aggregate_id
          and earlier.aggregate_version < candidate.aggregate_version
          and earlier.status <> 'PUBLISHED'
    )
    order by candidate.occurred_at, candidate.id
    for update skip locked
    limit :batch_size
)
update outbox_event event
set status = 'IN_FLIGHT',
    lease_owner = :worker_id,
    lease_token = :lease_token,
    lease_until = clock_timestamp() + interval '30 seconds',
    attempts = attempts + 1
from candidates
where event.id = candidates.id
returning event.*;
```

The `not exists` gate implements a strict per-aggregate blocking policy: a later
version is not claimable while an earlier version is pending, in flight, or
quarantined. Remove that gate only when the business explicitly permits later
versions to overtake a failed event.

The gate can order only rows visible after commit. If two producer transactions
assign consecutive versions concurrently, a relay can claim version 43 while
version 42 is still uncommitted. A system that promises strict aggregate order
must therefore serialize version assignment and commit per aggregate. For
example, lock the aggregate row with `SELECT ... FOR UPDATE` before calculating
the next version, then update the business row and insert its outbox row in that
same transaction. A transaction-scoped advisory lock keyed by the aggregate is
another option when there is no suitable row to lock. The unique
aggregate-version constraint detects duplicate assignments; it does not create
commit order. Without producer-side serialization, the claim query prevents
overtaking only among already committed outbox rows.

Even with serialized producers, this policy orders claims, not every record's
arrival in Kafka. A worker can publish version 42, lose its lease before
recording completion, and finish a late duplicate send after another worker has
published versions 42 and 43. That duplicate 42 can therefore appear in the log
after 43. The consumer shown later suppresses the repeated event ID, and its
version check prevents an older event from reverting newer state. If physical
Kafka record order must also be strict, add publisher fencing or equivalent
single-writer coordination for each aggregate; a lease token guarding database
updates is not sufficient by itself.

`SKIP LOCKED` is useful for queue-like access because workers do not wait behind
rows already claimed by another transaction. It is not a general-purpose way to
read consistent business data. Here, that inconsistency is intentional: each
worker wants available work, not a complete snapshot of the table.

Use database time for leases. Comparing timestamps generated by different
application hosts turns clock skew into early recovery or stuck work.

The lease token matters too. Every completion update should match both the event
ID and the token:

```sql
update outbox_event
set status = 'PUBLISHED',
    published_at = clock_timestamp(),
    lease_owner = null,
    lease_token = null,
    lease_until = null
where id = :event_id
  and status = 'IN_FLIGHT'
  and lease_token = :lease_token;
```

If that update affects zero rows, the worker no longer owns the event. It must
not overwrite a newer worker's decision.

## Do Not Hold A Database Lock While Kafka Is Slow

The easiest relay to write selects a row in a database transaction, calls
Kafka, waits for the acknowledgement, and then updates the row before committing.
It is easy to reason about, but a slow broker turns a database transaction into
a network timeout. Locks remain open, connection-pool pressure grows, and
failover becomes harder.

A more operationally tolerant relay separates the steps:

1. Claim a bounded batch and commit the leases.
2. Before each send, renew that event's lease using its current token.
3. Publish each event outside the claim transaction.
4. Wait for the Kafka acknowledgement.
5. Mark the event published only if the lease token still matches.
6. On failure, schedule a retry or quarantine the event.

A simplified Spring relay makes that boundary visible:

```java
@Component
final class OutboxRelay {
    private final OutboxClaims claims;
    private final KafkaTemplate<String, byte[]> kafka;

    OutboxRelay(OutboxClaims claims, KafkaTemplate<String, byte[]> kafka) {
        this.claims = claims;
        this.kafka = kafka;
    }

    @Scheduled(fixedDelayString = "${outbox.poll-delay:250ms}")
    void publishBatch() {
        for (ClaimedEvent event : claims.claim(10)) {
            try {
                boolean renewed = claims.renewLease(
                        event.id(),
                        event.leaseToken(),
                        Duration.ofSeconds(15));
                if (!renewed) {
                    continue;
                }

                ProducerRecord<String, byte[]> record = new ProducerRecord<>(
                        event.topic(),
                        event.aggregateId(),
                        event.payload());
                record.headers().add(
                        "event-id",
                        event.id().toString().getBytes(StandardCharsets.UTF_8));

                kafka.send(record).get(5, TimeUnit.SECONDS);

                claims.markPublished(event.id(), event.leaseToken());
            } catch (Exception failure) {
                claims.retryOrQuarantine(event, failure);
            }
        }
    }
}
```

This example intentionally waits for the broker acknowledgement. Returning
success immediately after calling `send` can mark the row published before the
send has actually succeeded.

Size the batch from measured acknowledgement latency so workers do not hold
more rows than they can publish within a lease. Renew each lease close to its
send, and make the renewed duration longer than the broker timeout plus an
operational margin. A worker can still lose its lease while a send is in
flight, so another worker may publish the same event. The token prevents the
expired worker from overwriting newer database state; consumer idempotency
handles the possible duplicate record.

The relay still has an unavoidable duplicate window:

| Failure point | Recovery result |
|---|---|
| Before the claim commits | Another poll can claim the row. |
| After the claim, before Kafka accepts the record | The lease expires and the row is retried. |
| After Kafka accepts the record, before `markPublished` commits | The record can be published again. |
| After `markPublished` commits | Normal completion. |

The design prevents silent loss. It does not promise duplicate-free publication.

## Make Consumers Idempotent At The Business Boundary

Kafka's idempotent producer protects retries made by one producer session from
creating duplicate log entries in specific failure scenarios. It does not make
a database side effect in another service happen exactly once, and it does not
remove the relay's acknowledgement gap.

Carry the stable outbox event ID in the Kafka record. Use the aggregate ID as
the Kafka key when events for that aggregate must share a partition. On the
consumer side, insert the event ID and apply the business change in one local
transaction.

The relay above writes the ID to the `event-id` Kafka header. A listener adapter
must require that header and pass it into the decoded event before invoking the
transactional handler:

```java
void onMessage(ConsumerRecord<String, byte[]> record) {
    Header header = record.headers().lastHeader("event-id");
    if (header == null) {
        throw new IllegalArgumentException("Missing event-id header");
    }

    UUID eventId = UUID.fromString(
            new String(header.value(), StandardCharsets.UTF_8));
    OrderChanged event = decoder.decode(record.value(), eventId);
    handler.apply(event);
}
```

```java
@Transactional
public void apply(OrderChanged event) {
    int inserted = jdbc.update("""
        insert into processed_event (event_id, processed_at)
        values (?, clock_timestamp())
        on conflict (event_id) do nothing
        """, event.eventId());

    if (inserted == 0) {
        return;
    }

    int applied = jdbc.update("""
        insert into order_projection (order_id, status, version)
        values (?, ?, ?)
        on conflict (order_id) do update
        set status = excluded.status,
            version = excluded.version
        where order_projection.version < excluded.version
        """,
        event.orderId(), event.status(), event.aggregateVersion());
}
```

The duplicate marker must commit with the side effect. If the marker commits
first and the business update fails, the retry will be ignored even though the
work never completed.

The upsert creates a missing projection instead of silently affecting zero rows.
Assuming `order_id` is unique, a zero update count now means the projection
already contains the same or a newer version, so committing the duplicate
marker intentionally ignores an old event. Whether the consumer should ignore,
reject, or rebuild on that condition is a business decision, not a generic
Kafka setting.

## Ordering Needs A Scope And A Blocking Policy

An outbox table does not create global order. Database commit order, timestamp
order, relay claim order, Kafka partition order, and business order can all be
different.

Choose the smallest ordering scope that the business requires. For an order
lifecycle, `(aggregate_type, aggregate_id, aggregate_version)` is usually more
useful than `created_at`. Publish records for one aggregate in version order and
use the aggregate ID as the Kafka key.

```mermaid
flowchart LR
    A[Order v41: placed] --> B[Order v42: paid]
    B --> C[Order v43: shipped]
    A -. same Kafka key .-> P[One partition]
    B -. same Kafka key .-> P
    C -. same Kafka key .-> P
```

Then decide what happens when version 42 is poisoned. Publishing version 43
anyway improves throughput but violates the order lifecycle. Blocking the
aggregate preserves order but can leave one customer's workflow stuck. Neither
choice is universally correct.

What is dangerous is making the choice accidentally. Store the aggregate
version, expose the blocked aggregate, and require an explicit action to skip,
repair, replace, or replay the failed event.

## Stop Retrying Poison Rows Forever

Retries are for failures that may become healthy: broker unavailability,
connection resets, temporary authorization propagation, or rate limits. A
payload that cannot be serialized, an unknown schema version, or an event that
violates a permanent size limit will not improve on attempt 10,000.

Classify failures and give each class a policy:

- **Transient:** exponential backoff with jitter and a maximum delay.
- **Configuration:** pause the relay or event type and alert immediately.
- **Payload or schema:** quarantine after a small number of attempts.
- **Unknown:** retry conservatively, then quarantine with full diagnostics.

Quarantine is not deletion. Preserve the event ID, payload reference, aggregate
version, attempt history, and final error. Provide an audited operation to
repair and requeue the event under the same ID or replace it with a new,
traceable event.

For ordered aggregates, show that later versions are blocked behind the
quarantined event. A green global publish rate can otherwise hide a broken
customer workflow.

## Alert On Age, Not Only Count

Queue depth is useful, but it is a weak primary alert. Ten thousand events may
be normal during a burst. Ten events may be severe if the oldest has waited for
an hour in a workflow with a one-minute delivery objective.

The first dashboard I want for an outbox contains:

- age of the oldest publishable event
- pending and in-flight rows
- publish rate and end-to-end publish latency
- retry rate by error code and event type
- expired leases and claim conflicts
- quarantined rows and blocked aggregates
- table and index size
- Kafka acknowledgement latency
- events published more than once, where downstream evidence can identify them

Define the service-level objective in business terms. For example: "99.9% of
committed order events reach Kafka within 60 seconds." Alert when the oldest
event threatens that budget, not when a generic row-count threshold is crossed.

A growing backlog can come from either side of the equation:

```text
backlog growth = committed event rate - successful publish rate
```

That distinction changes the response. A traffic spike may need more relay
capacity. A flat publish rate with rising retries may indicate broker trouble,
bad credentials, a poison event, or a hot ordering key.

## Drill The Failure Windows

The outbox is recovery infrastructure. Test it by forcing recovery, not only by
showing that a happy-path event appears in Kafka.

Useful drills include:

1. Stop the broker while business transactions continue. Verify that commits
   stay fast enough, backlog age rises visibly, and publication catches up.
2. Terminate a relay after it claims work. Verify that leases expire and another
   worker recovers the rows.
3. Inject a failure after the broker acknowledgement but before the published
   update. Verify duplicate publication and idempotent consumption.
4. Insert an unsupported schema version. Verify bounded retries, quarantine,
   and the ordering policy for later events.
5. Slow one aggregate or partition. Verify that unrelated keys still progress.
6. Replay a retained event. Verify that event IDs and aggregate versions protect
   downstream state.

These tests should assert business outcomes and relay state, not just method
calls. The important evidence is that no committed event disappears, abandoned
work becomes claimable, duplicates do not duplicate the business effect, and
poison data becomes owned work.

## Keep The Table Healthy

An outbox is a write-heavy table with repeated status updates and a predictable
access path. Treat retention and database maintenance as part of the design.

Archive or delete published rows in small batches. Keep enough history for
incident reconstruction and replay policy, but do not make the hot relay query
scan years of completed records. Watch PostgreSQL autovacuum behavior, index
size, dead tuples, and query plans under realistic backlog sizes.

Keep payloads intentionally small. Large domain snapshots increase database
I/O, Kafka latency, and recovery cost. Prefer a versioned integration event with
the fields consumers need. If the payload contains personal or regulated data,
apply the same retention, access-control, and deletion requirements that govern
the business table.

## Know When Polling Is No Longer The Right Relay

A polling relay is often the simplest reliable design. It may stop being the
best design when the event rate is high, the database cannot absorb repeated
polling, or the organization already operates change data capture reliably.

Debezium's outbox event router can capture committed outbox rows from the
database log and route them to Kafka. That removes application polling, but it
does not remove the operating contract. Schema evolution, duplicate handling,
ordering scope, connector lag, poison data, monitoring, and consumer
idempotency still exist. They have moved to a different relay.

Choose between polling and CDC based on operational capability, not the desire
to make failure disappear.

## Operate The Durable Work You Created

The transactional outbox is valuable because it turns "the database committed
but the event vanished" into a durable row that the system can recover. Once
that row exists, it is a queue entry whether or not the architecture diagram
calls it a queue.

Give it the same discipline as any production queue: explicit states, leases,
bounded retries, idempotent consumers, ordering rules, backlog objectives,
retention, and failure drills.

The pattern solves data loss at the originating transaction. The operating
contract determines whether it also survives the ordinary failures that happen
afterward.

## Sources

- [PostgreSQL `SELECT` locking clause and `SKIP LOCKED`](https://www.postgresql.org/docs/current/sql-select.html#SQL-FOR-UPDATE-SHARE)
- [Apache Kafka design: message delivery semantics](https://kafka.apache.org/documentation/#semantics)
- [Spring for Apache Kafka: sending messages](https://docs.spring.io/spring-kafka/reference/kafka/sending-messages.html)
- [Debezium outbox event router](https://debezium.io/documentation/reference/stable/transformations/outbox-event-router.html)
