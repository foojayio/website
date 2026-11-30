---
title: "Reliable Event-Driven Applications with Spring Boot and Namastack Outbox 2.0"
date: "2026-12-08"
description: "Use a transactional outbox to commit an order and its event together in PostgreSQL, then process shipments and cancellations in order with Spring Boot."
authors:
  - "roland-beisel"
image: "cover.jpg"
categories:
  - "Java Core"
  - "Spring"
  - "Design Patterns"
  - "Tutorials"
related_posts:
  - "spring-boot-4-2"
  - "spring-boot-4-http-interface-clients"
  - "spring-boot-slow-but-not-down-reading-hikaricp-in-a-thread-dump"
  - "when-the-producer-is-gone"
---

A customer places an order for a book and cancels it a moment later. Both requests succeed. The warehouse has to process those two events in order. Until it creates the shipment, there's nothing to cancel. Yet fulfillment can miss the placement altogether if the order service stops after saving the order and before telling the warehouse.

Publishing first leaves a different gap. The warehouse might prepare a shipment and then the order transaction rolls back. A Spring after-commit listener prevents that particular mistake, but once the transaction commits, the process can still stop before the listener sends anything. On restart, the database has the order and no record of the unfinished work.

![An order commits successfully. The process can stop before the separate publish step, leaving the order stored without a published event.](dual-write.png)

## Commit an order and a piece of work

A transactional outbox gives the unfinished work a row of its own. In the transaction that inserts the order, the service also inserts an outbox record describing the event. PostgreSQL commits both writes together. A worker can now find the record after a restart, call the handler, and store the outcome.

![The order service writes business data and an outbox record in one PostgreSQL transaction. After commit, a worker reads the outbox record and invokes a handler.](architecture.png)

I created and maintain Namastack, an open-source project for developers building event-driven applications. Namastack Outbox packages the polling, retries, and coordination that this pattern needs once several workers share a database. It's an Apache 2.0 licensed library for Java and Kotlin that runs inside a Spring Boot application. The embedded worker reads from PostgreSQL, so there's no separate relay or change data capture service to deploy. A handler can still send a message through a broker when another application needs the event. [Namastack project](https://www.namastack.io/)

## Wire Outbox into a Spring Boot service

We'll keep fulfillment in the same application so you can inspect the order and its shipment with one SQL query. In an application where these two rows must *always* change together, a single synchronous transaction would be simpler. Here the service can accept an order as soon as it has durably recorded the work for fulfillment.

The [companion project](https://github.com/namastack/namastack-outbox/tree/5d219984e0fb8fab8b2e4fb413ccf84c82d36cad/namastack-outbox-examples/namastack-outbox-example-java-orders) uses JDK 17, Spring Boot 4.2.0, Namastack Outbox 2.0.0, and PostgreSQL 18. With Docker running, you can run its six PostgreSQL integration tests from the project directory with `./gradlew test`. To add the same pieces to an existing Boot application, start with these entries in the Gradle `dependencies` block. The web starter serves the example's HTTP endpoints.

```groovy
implementation 'org.springframework.boot:spring-boot-starter-jdbc'
implementation 'org.springframework.boot:spring-boot-starter-webmvc'
implementation 'io.namastack:namastack-outbox-starter-jdbc:2.0.0'
runtimeOnly 'org.postgresql:postgresql'
```

In `src/main/resources/application.yml`, point Boot at the local Compose database. The project's `schema.sql` creates two application tables, `orders` and `shipments`. Setting `spring.sql.init.mode` to `always` tells Boot to run that script against PostgreSQL. Outbox separately creates its own JDBC tables by default. The last setting makes that default explicit.

```yaml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/orders
    username: orders
    password: orders
  sql:
    init:
      mode: always

namastack:
  outbox:
    jdbc:
      schema-initialization:
        enabled: true
```

The credentials above belong to the local example. If your team manages DDL with Flyway or Liquibase, include the outbox tables and indexes in those migrations. [Outbox schema management](https://www.namastack.io/outbox/reference/database/)

### Give placement and cancellation the same key

The payloads are two Java records, each in its own file.

```java
public record OrderPlaced(UUID orderId, String sku) {}
```

```java
public record OrderCancelled(UUID orderId) {}
```

The controller calls a Spring-managed `OrderService` with a `JdbcTemplate` and an `io.namastack.outbox.Outbox`. Its placement method does both writes inside the transaction opened by Spring's `@Transactional` interceptor.

```java
@Transactional
public UUID placeOrder(String sku) {
    UUID orderId = UUID.randomUUID();
    jdbc.update("insert into orders (id, sku) values (?, ?)", orderId, sku);
    outbox.schedule(new OrderPlaced(orderId, sku), orderKey(orderId));
    return orderId;
}
```

Here `schedule` participates in the existing transaction. If the order insert succeeds but scheduling throws and the transaction rolls back, even the order row disappears. If you have several datasources or transaction managers, make sure both writes use the same database transaction.

Cancelling an order starts a new transaction. Only an order still in the `PLACED` state can make that transition. The two requests produce different payloads, but both pass the same business key to `schedule`.

```java
@Transactional
public void cancelOrder(UUID orderId) {
    int updated = jdbc.update(
        "update orders set status = 'CANCELLED' where id = ? and status = 'PLACED'", orderId);
    if (updated == 0) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, "Order is not open");
    }
    outbox.schedule(new OrderCancelled(orderId), orderKey(orderId));
}

private String orderKey(UUID orderId) {
    return "order-" + orderId;
}
```

### Let the worker update the shipment

Register these methods on a Spring `@Component` using `io.namastack.outbox.annotation.OutboxHandler`. The worker calls the method for the stored delivery. An explicit handler ID lets you later rename the Java method without losing the association with pending records.

```java
@OutboxHandler(id = "orders.prepare-shipment")
public void handle(OrderPlaced event) {
    jdbc.update("insert into shipments (order_id, status) values (?, 'READY')", event.orderId());
    log.info("Prepared shipment for order {}", event.orderId());
}

@OutboxHandler(id = "orders.cancel-shipment")
public void handle(OrderCancelled event) {
    int updated = jdbc.update(
        "update shipments set status = 'CANCELLED' where order_id = ?", event.orderId());
    if (updated != 1) {
        throw new IllegalStateException("Shipment missing for order " + event.orderId());
    }
    log.info("Cancelled shipment for order {}", event.orderId());
}
```

The row count in the cancellation handler matters. An update against a missing shipment succeeds in SQL and affects zero rows. Returning normally would tell the worker that cancellation succeeded. Throwing gives it a failure it can record and retry.

## Place two orders and cancel the first

Start with a fresh demo database. In the companion project directory, run PostgreSQL and then the application. The starter launches the worker automatically.

```bash
docker compose up -d --wait
./gradlew bootRun
```

In a second terminal, place both orders. The first command uses `jq` to capture the order ID from the JSON response. The last command uses it to cancel that particular order.

```bash
ORDER_ID=$(curl -fsS -X POST http://localhost:8080/orders/BOOK-1 | jq -er '.orderId')
curl -i -X POST http://localhost:8080/orders/BOOK-2
curl -i -X POST "http://localhost:8080/orders/${ORDER_ID}/cancel"
```

The second placement returns HTTP 201, and the cancellation returns HTTP 204. At that point the order cancellation has committed. The shipment update can still be pending. Once the worker has logged both shipment preparations and the cancellation, inspect the two tables.

```bash
docker compose exec -T postgres psql -U orders -d orders <<'SQL'
select o.sku, o.status as order_status, s.status as shipment_status
from orders o
left join shipments s on s.order_id = o.id
order by o.sku;
SQL
```

| SKU | Order status | Shipment status |
| --- | --- | --- |
| BOOK-1 | CANCELLED | CANCELLED |
| BOOK-2 | PLACED | READY |

The left join is deliberate. If you run the query before the worker handles a placement, you can see an order with an empty shipment column. Refresh the query after the worker runs. In the integration suite, one test holds placement and cancellation in an open transaction, commits both events, and verifies the order of the two handler calls. Another makes the first handler invocation throw and checks that the retry completes the record.

## What waits when a handler fails?

Suppose preparing the first shipment fails just as the customer cancels it. Outbox supports fixed, linear, and exponential retry delays. With the default stop-on-first-failure setting, the cancellation for that order waits behind the failed placement. Other order keys can keep moving. If the retry policy is exhausted, a fallback can handle the failure or the record can end up `FAILED` and need operator attention. The customer's committed order survives each attempt.

## If the handler succeeds and the worker stops

Now suppose shipment preparation succeeds. PostgreSQL commits the shipment insert, then the worker stops before it records completion. On restart, the worker finds the pending record and can call the placement handler again. That's at-least-once delivery. In this example the second insert hits the shipment's primary-key constraint. The constraint prevents a second shipment row, but the worker still sees a failed attempt.

For local business writes, Namastack Once can commit a duplicate-detection marker and the protected update in the same transaction. With a stable event ID, a later delivery can recognize that the update already committed. If the update rolls back, so does the marker. [Namastack Once](https://github.com/namastack/namastack-once)

The same outbox handler could call a carrier's API, send a notification, or publish an integration event to Kafka. For a broker send, wait for the acknowledgement before returning success. For a carrier that accepts idempotency keys, send the same key on each attempt. A timeout can mean the carrier created the shipment and its reply was lost. A local database transaction cannot settle that ambiguity on the carrier's behalf.

## How instances share the work

When several application instances share the outbox, they need to agree on which instance handles each order. Outbox hashes each order key to a partition and assigns partitions to instances. Both events for one order therefore reach the same partition. When another instance joins, or a failed one is detected, the library can redistribute ownership. Even two different keys in one partition can be processed concurrently. The diagram shows one possible assignment if both customers cancel.

![Instance A handles placement before cancellation for order A in partition 3. Instance B handles the same sequence for order B in partition 7. The orders can progress concurrently.](ordering.png)

Within a key, Outbox processes visible records by creation time, then record ID. Each instance timestamps the events it schedules, so if their clocks differ, a cancellation recorded on one instance can sort ahead of a still-pending placement recorded on another. Even with synchronized clocks, one transaction can commit after a worker has already processed the other transaction's record. In this example a customer can cancel only an order that has already been placed. Applications with several independent writers need to enforce their own business sequence. Micrometer metrics and distributed tracing can help you investigate a growing backlog or a slow handler. The library also provides a MongoDB starter. [Delivery and ordering guarantees](https://www.namastack.io/outbox/reference/guarantees/)

## What 2.0 changes for the worker

Outbox 2.0 can read records in bulk and defer deserializing their payloads until they're needed. Optional JDBC completion batching lets several order keys share a completion commit. A worker still waits for its current record's completion to commit before advancing that key under the default ordering rules. The project's local PostgreSQL benchmark exercises this with concurrent producers and consumers, lightweight handlers, synchronous commits, and no external broker. It includes the runner and raw measurements. [2.0 release notes](https://github.com/namastack/namastack-outbox/releases/tag/v2.0.0) · [PostgreSQL benchmark](https://www.namastack.io/outbox/reference/postgresql-benchmark/)

## Using Spring Modulith for event externalization

If you already publish Spring application events between modules, Spring Modulith has supported outbox-backed *event externalization* since 2.1. For a relational database, add `spring-modulith-starter-namastack` alongside the appropriate broker integration and set `spring.modulith.events.externalization.mode` to `outbox`. Your module can keep publishing its `@Externalized` event. Modulith routes the outgoing delivery through Namastack. Use the versions managed by your Modulith release. For example, its 2.2.0 starter declares Outbox 1.10.1. This tutorial uses 2.0.0 directly. [Spring Modulith event externalization](https://docs.spring.io/spring-modulith/reference/events.html#externalization.namastack)

## Applying the pattern to an existing service

If you want to try this in an existing service, pick one after-commit listener whose work must survive a restart. Give its pending work a row and a business key. Test both sides of the boundary. Roll back the originating transaction and check that no work survives. Then fail the handler after commit and check that the worker can retry it. Those tests are a useful specification whichever outbox implementation you choose. [Namastack Outbox quickstart](https://www.namastack.io/outbox/quickstart/) · [Source and examples](https://github.com/namastack/namastack-outbox)
