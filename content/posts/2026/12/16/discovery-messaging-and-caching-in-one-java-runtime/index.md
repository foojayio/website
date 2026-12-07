---
title: "Why We Built Discovery, Messaging, and Caching into One Java Runtime"
date: "2026-12-16"
description: "Follow a low-stock query from a Java reporting node to the node that holds the inventory, then check what each node stores."
authors:
  - "muharrem-ugurelli"
image: "stock-cache-cover.jpg"
categories:
  - "Microservices"
  - "Java Core"
related_posts:
  - "distributed-cache-invalidation-patterns"
  - "when-should-you-use-a-cache-with-mongodb"
  - "cloud-agnostic-microservices-with-halyx"
  - "reactive-messaging-on-quarkus"
---

A stationery shop has three pencils and twelve notebooks left. Its buyer wants to know which items have fewer than five units in stock. In one Java app, that takes a filter over two entries. If the buyer runs the report in a separate app, how does the filter reach the stock?

We maintain AppRook, a Java backend framework. The reporting node asks for stock by cache name. The runtime finds the node that holds it. We built cache and messaging on the same cluster membership so the team can add a report without maintaining another service directory or writing a protocol to read inventory. [AppRook design background](https://github.com/approok/AppRook/blob/cefaea7b5e12fb8491c3951165e6aff16d28dd48/docs/developer/overview/README.md)

## Start with the stock on the same node

The local example creates an in-memory cache named `stock`, with integer values. We add both items, then ask for quantities below five. `ExampleSupport.await` is the example's helper for waiting on the launcher thread.

```java
ExampleSupport.await(stock.put("pencils", 3));
ExampleSupport.await(stock.put("notebooks", 12));
```

```java
var lowStock = stock.localQuery((item, quantity) -> quantity < 5);
```

The result is `[pencils=3]`. For an application that owns its inventory and reads it in the same process, the example can stop there. [Local cache example](https://github.com/approok/AppRook/blob/cefaea7b5e12fb8491c3951165e6aff16d28dd48/approok-examples/src/main/java/com/approok/examples/cache/LocalCacheExample.java)

## Give reporting its own node

The second launcher creates three AppRook runtimes in one JVM. Each has its own cluster TCP address on loopback. The discovery node also exposes an HTTP discovery endpoint. The inventory node and the reporting node use the same cluster name and discovery URL to join. This lets us exercise actual node-to-node messages on a laptop. Keep these cluster TCP listeners on loopback for the demo. If you run the nodes on separate hosts, restrict their cluster ports to trusted peers on a private network.

The inventory node creates the cache and chooses where the data belongs. In this excerpt, `CACHE_NAME` is `"stock"` and `STORE_NODE` is `"cache-store"`.

```java
var config = new CacheConfig<Integer>(CACHE_NAME)
        .setCacheMode(CacheMode.PARTITIONED)
        .setStoreGroup(CacheGroup.nodeName(STORE_NODE));
config.setValueType(Integer.class);
```

The placement rule determines where the stock entries live. Both pencils and notebooks live on the designated inventory node in this example. The reporting node joins **after** those entries have been written. During the join it receives the cache descriptor, including its name and configuration. It can now look up `stock` by name while its own local store is empty. The application supplied one discovery URL and a placement rule. It has no file of inventory hostnames to keep current. [Distributed cache example](https://github.com/approok/AppRook/blob/cefaea7b5e12fb8491c3951165e6aff16d28dd48/approok-examples/src/main/java/com/approok/examples/cache/DistributedCacheExample.java)

## Follow one query through the runtime

For the remote query, we send the threshold as data so the inventory node can apply it. This is the reporting node’s code from the example. The lookup and query excerpts omit the intervening check that the descriptor arrived.

```java
WiCache<Integer> stock = app.caching().getCache(CACHE_NAME);
```

```java
var lowStock = Q.val().lt(5).end();
var result = ExampleSupport.<EvalResult<Integer>>await(handler -> stock.query(lowStock, handler));
```

The cache looks up eligible store nodes using the runtime's view of the cluster. Here there is exactly one. It puts the expression in a cache-query message, sends it over the cluster TCP connection, and delivers the reply to the callback. On the inventory node, the cache message handler evaluates the expression against the local store and returns the result. AppRook's application-facing EventBus also uses cluster communication for remote requests. The cache uses its own message type, `TCP_COM_CACHE_QUERY`. The reporting application needs no EventBus topic, forwarding handler or HTTP route for this query. [Outgoing query](https://github.com/approok/AppRook/blob/cefaea7b5e12fb8491c3951165e6aff16d28dd48/approok-core/src/main/java/com/approok/cache/CacheWrapper.java) · [Store-side evaluation](https://github.com/approok/AppRook/blob/cefaea7b5e12fb8491c3951165e6aff16d28dd48/approok-core/src/main/java/com/approok/cache/CacheMessageHandlerImpl.java) · [Remote EventBus requests](https://github.com/approok/AppRook/blob/cefaea7b5e12fb8491c3951165e6aff16d28dd48/approok-core/src/main/java/com/approok/core/eventbus/EventBus.java)

Our favourite assertion in the example is the one about the reporting node’s *own* cache. The launcher checks that the reply identifies exactly one matching item from two stored entries, then checks that the reporting node still holds zero entries. It also asks for a scalar count using the same predicate. The store returns `1`. That is a useful option for a dashboard that only displays the number of items to reorder.

The buyer's report now needs the inventory node to be reachable. With the sole designated store unavailable, an empty reporting cache cannot answer the question from a local copy. Discovery and messaging take care of finding and contacting the configured store. The application team still owns the decision about where stock should live.

## Run both examples

Both launchers were tested on Windows with Temurin 25.0.4.1 and Maven 3.10.0. The commands below build the examples and their dependencies from the [v0.1.0 release tag](https://github.com/approok/AppRook/tree/v0.1.0). A separate check ran the same launchers against the [AppRook Core 0.1.0 package on Maven Central](https://repo.maven.apache.org/maven2/com/approok/approok-core/0.1.0/). Make sure Maven uses JDK 25.

```sh
git clone https://github.com/approok/AppRook.git
cd AppRook
git checkout --detach v0.1.0
mvn -pl approok-examples -am -DskipTests package
```

Set the classpath in your shell. In PowerShell use

```powershell
$cp = 'approok-examples/target/classes;approok-examples/target/dependency/*'
```

In a POSIX shell use

```sh
cp='approok-examples/target/classes:approok-examples/target/dependency/*'
```

Then run each launcher from the repository root.

```sh
java -cp "$cp" com.approok.examples.cache.LocalCacheExample
java -cp "$cp" com.approok.examples.cache.DistributedCacheExample
```

These are selected lines from the two runs, in order.

```text
Items with fewer than five in stock = [pencils=3]
Cache store wrote pencils=3 and notebooks=12
Cache client queried pencils=3 and holds 0 local entries
Cache store returned a scalar low-stock count of 1
Distributed cache example verified
```

On Windows, the distributed launcher also logged socket closures during shutdown. It verified the query and exited with status 0.

To see how the store applies the threshold, change the row query in `DistributedCacheExample.java` from `Q.val().lt(5)` to `Q.val().lt(3)`. Predict which rows will match. Rerun `mvn -pl approok-examples -am -DskipTests package` to compile the edit, then launch the distributed example again with the same classpath. The strict threshold excludes pencils at exactly three. The example still expects `pencils=3`, so its assertion fails.
