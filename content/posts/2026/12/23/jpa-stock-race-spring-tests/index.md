---
title: "The JPA stock race your Spring test can hide"
date: "2026-12-23"
description: "A Spring Boot test shows how JPA dirty checking can oversell stock, why test transactions hide fixtures, and how a conditional update fixes this case."
authors:
  - "mostafa-tavassoli"
image: "hero.jpg"
categories:
  - "Java"
  - "Spring"
  - "Databases"
related_posts:
  - "paging-dto-projections-spring-data-jpa"
  - "spring-boot-jpa-vs-jdbc"
  - "the-transactional-outbox-solves-data-loss-not-operations"
---


A Spring service loads an item, sees one in stock, and reserves it. The method is `@Transactional`. There is no hand-written update in sight, just a call to `setStock`. In a test that calls the service once, the item ends up with zero stock and one reservation. So far, so good.

Now let two callers load that item before either commits. The interesting question isn't whether JPA writes the change. It does. The question is whether the write still enforces the condition that made the change valid. There's a second question for the test: did the callers even see the stock the test thought it had set up?

## What dirty checking writes

This is the naive method in the [Spring Boot example's `ReservationService`](https://github.com/mosTavassoli/pgrace/blob/76ff4c1f16a1d43ead739c47c3108e27fa5d7850/pgrace-spring-example/src/main/java/io/github/mostavassoli/pgrace/springexample/ReservationService.java#L16-L25):

```java
@Transactional
public void reserveNaive(int itemId) {
    var item = items.findById(itemId).orElseThrow(() -> new SoldOutException(itemId));
    int stock = item.getStock();
    if (stock <= 0) {
        throw new SoldOutException(itemId);
    }
    item.setStock(stock - 1); // Hibernate writes this value at flush; it does not recheck stock.
    reservations.save(new Reservation(itemId));
}
```

The item is a managed entity. There is no call to save it because [Hibernate's dirty checking](https://docs.jboss.org/hibernate/orm/7.2/javadocs/org/hibernate/Session.html) picks up the changed field and writes it at flush. That convenience hides the read-modify-write sequence. The Java `if` is not part of the update sent to the database. Hibernate writes the value the service calculated; it doesn't rerun the Java method or turn its stock check into a SQL predicate. This entity has no `@Version` field.

I turned on SQL logging in a separate local check. The naive method issued `update item set stock=? where id=?`. That last part is the point: the database checks which row to update, but doesn't check whether stock is still available. If you're reviewing similar code, follow the branch all the way to the generated write, not just to the call to the setter.

The test uses PostgreSQL at [READ COMMITTED](https://www.postgresql.org/docs/17/transaction-iso.html#XACT-READ-COMMITTED). A plain read sees committed data as of the start of that query. If both reads happen before either transaction commits, both callers can see stock equal to one. Each decides it can take the item. Each puts zero into its own managed entity.

There is still a row lock when PostgreSQL processes each write. But waiting for the first write doesn't recalculate the second caller's value or revisit its Java decision. In this example the second update can still write zero. Both service calls can then commit a reservation. The final stock value looks right even though there are too many reservations. A test that checks stock alone can miss the bug.

`@Transactional` is still useful here. The stock write and reservation insert belong in one transaction. What's missing is a condition at the write that rules out the second reservation. The transaction boundary and the stock condition do different jobs.

## Why I leave the test itself out of a transaction

In an ordinary Spring integration test, `@Transactional` on the test class or method is a convenient way to roll back setup and changes. But [Spring Test binds that transaction to the test thread](https://docs.spring.io/spring-framework/reference/testing/testcontext-framework/tx.html). The threads that call the service don't inherit it. Their calls go through the injected Spring service and run in their own transactions.

Suppose the test thread changes the stock but hasn't committed. It can read back its own change. A worker querying the same row on another connection sees the old committed value instead. That is a fixture problem, not an overselling result. The test-thread rollback also isn't a cleanup plan for reservations the workers committed. These details matter even when the test class and service use the same `DataSource`.

I checked that on the same PostgreSQL setup: after an uncommitted fixture update, the test thread read stock `7`, but the worker still read `1`. Both reads worked. The difference was which transaction did the reading.

The race test leaves `@Transactional` off the test class and methods. It keeps the annotation on the service. In this example pgrace runs the reset SQL on a separate connection and commits before releasing any workers. It waits for the calls to finish, then checks the results on fresh connections. This lets the test inspect what actually committed rather than what happens to be visible inside a test transaction.

## Move the check to the update

For this example the fix is a conditional update. Here is the method declared by [`ItemRepository`](https://github.com/mosTavassoli/pgrace/blob/76ff4c1f16a1d43ead739c47c3108e27fa5d7850/pgrace-spring-example/src/main/java/io/github/mostavassoli/pgrace/springexample/ItemRepository.java#L8-L11):

```java
@Modifying
@Query("update Item i set i.stock = i.stock - 1 where i.id = :id and i.stock > 0")
int takeOneIfAvailable(@Param("id") int id);
```

And here is the [service method that uses it](https://github.com/mosTavassoli/pgrace/blob/76ff4c1f16a1d43ead739c47c3108e27fa5d7850/pgrace-spring-example/src/main/java/io/github/mostavassoli/pgrace/springexample/ReservationService.java#L27-L33):

```java
@Transactional
public void reserveAtomic(int itemId) {
    if (items.takeOneIfAvailable(itemId) == 0) {
        throw new SoldOutException(itemId);
    }
    reservations.save(new Reservation(itemId));
}
```

The update now says both which row to change and when the change is allowed. Under PostgreSQL's READ COMMITTED rules, if a competing update waits and the first writer commits, PostgreSQL rechecks the `WHERE` condition on the updated row. With one in stock, the first committed update leaves zero. The waiting updater no longer matches `stock > 0` and reports zero updated rows.

The service uses that row count to decide whether to save a reservation. Both writes still belong to the same service transaction. The atomic method doesn't load a managed `Item` before issuing the update; it doesn't need an in-memory stock value to make the decision.

## Test the committed result

The [complete `ReservationRaceTest`](https://github.com/mosTavassoli/pgrace/blob/76ff4c1f16a1d43ead739c47c3108e27fa5d7850/pgrace-spring-example/src/test/java/io/github/mostavassoli/pgrace/springexample/ReservationRaceTest.java) uses `@SpringBootTest`, Testcontainers and `@ServiceConnection`. It sets the connection pool to 20 and uses 20 workers. Here are the atomic test and the helper it shares with the naive demo:

```java
@Test
void atomicReservationKeepsTheBusinessRules() {
    race(() -> service.reserveAtomic(1)).assertNoViolations();
}

private RaceReport race(ThrowingRunnable reserve) {
    return PgRace.on(dataSource)
            .reset("UPDATE item SET stock = 1 WHERE id = 1; DELETE FROM reservation")
            .race(20, reserve)
            .expectSuccesses(1)
            .rejectsWith(SoldOutException.class)
            .invariant("stock is 0", "SELECT stock = 0 FROM item WHERE id = 1")
            .invariant("exactly one reservation", "SELECT count(*) = 1 FROM reservation")
            .trials(20)
            .run();
}
```

The test asks three questions. Did exactly one call succeed? Is the item out of stock? Did exactly one reservation commit? A sold-out exception is expected from the other callers; it isn't a test error. The stock check alone misses extra reservations. The success count alone doesn't check what reached the database. Checking both gives you a better starting point when something goes wrong.

From the [pgrace checkout](https://github.com/mosTavassoli/pgrace/tree/76ff4c1f16a1d43ead739c47c3108e27fa5d7850), run the class with the demo enabled. You need Java 21, Maven and Docker. This checkout builds pgrace 0.1.1-SNAPSHOT locally.

```sh
mvn -pl pgrace-spring-example -am "-Dtest=ReservationRaceTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-Dpgrace.demo=true" test
```

I ran this on one Windows 11 machine with eight logical CPUs, Temurin 21.0.13, Maven 3.9.11, Spring Boot 4.0.10, and the `postgres:17.9-alpine` image. The atomic test passed all 20 trials. The demo ran twice on that machine, and both runs printed the same naive result:

```text
VIOLATED in 20 of 20 trials. Error trials: 0.

First failing trial: 1
  Successful: 20 (expected 1)
  Rejected: 0
  DB conflicts: 0
  Errors: 0

  PASS  stock is 0
  FAIL  exactly one reservation
```

In the first failing trial all 20 calls returned successfully. The stock check passed, but the reservation check failed. `Error trials: 0` doesn't mean the run was correct; it means the harness could run the operations and evaluate the checks without an unexpected error. In this case the returned results and the committed data, not a thrown exception, exposed the bug.

## What this does not prove

This is a toy shop on one machine. It uses PostgreSQL only and needs Java 21. The start gate gives the calls a chance to overlap; it doesn't force a particular sequence of SQL statements. The default build checks the atomic method. The opt-in naive demo prints the evidence and fails on unexpected errors, not on whether the race happened to show up.

A pass means the test saw no violation in those trials. It isn't proof that no violation can happen. I would start with one operation that has a clear business rule and a fixture small enough to reset between trials. Measure that rule. Don't treat the number of trials as a safety guarantee.

## How this was made

I built pgrace with AI coding tools. AI also helped draft this article. I checked the technical claims and ran both experiments myself.

I'm looking for three Java developers to try this on one Spring or JPA operation in their own app. If you have 15 minutes, try it and [tell me how it went](https://github.com/mosTavassoli/pgrace/discussions/1). No code sharing needed.
