---
title: "What Changes for a Java Client When Kafka Brokers Hold No Data"
date: "2026-12-14"
description: "Some Kafka-compatible services keep messages in object storage and nothing on the brokers. What a Java producer or consumer keeps, and what changes."
authors:
  - "williams-penka"
image: "featured.jpg"
categories:
  - "Kafka"
  - "Streaming"
  - "Cloud"
related_posts:
  - "reactive-messaging-on-quarkus"
  - "event-driven-architecture-in-java-and-kafka"
  - "testing-kafka-consumer-recovery-contracts-with-testcontainers-and-junit"
  - "when-not-to-use-event-driven-architecture-eda"
---

For a Java developer, Kafka is a client library and a protocol: `KafkaProducer`, `KafkaConsumer`,
consumer groups, offsets. The cluster behind it is someone else's concern until its design leaks
into your code, as a replication factor to choose or a timeout during a rebalance.

A family of Kafka-compatible services now keeps the protocol and moves the data out of the brokers,
into object storage or a database. The company I work for runs one of them. This article lists what that design
changes for the code you write against it, and what it leaves alone.

## The classic design

Each broker stores its partitions on a local disk. To survive the loss of a disk, each partition is
copied to two other brokers, often in other availability zones. Storage is sized for the peak and
kept in three copies, and every produced message crosses the network to reach its replicas.

## Brokers without data

In the diskless design, all the brokers of a cluster write to the same place: a bucket or a database
that already replicates what it stores. A message is acknowledged once it has reached that shared
storage. A broker keeps open connections and the batches in progress, so it has nothing to catch up on
after a restart.

## What your code keeps

Producers, consumers, consumer groups and offsets work with the usual `kafka-clients` library. The
connection settings are those of any secured cluster:

```properties
bootstrap.servers=orders.team-a.svc:9092
security.protocol=SASL_SSL
sasl.mechanism=SCRAM-SHA-512
sasl.jaas.config=org.apache.kafka.common.security.scram.ScramLoginModule \
  required username="billing" password="change-me";
```

```java
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.serialization.StringSerializer;

public class OrderPublisher {

    public static void main(String[] args) throws Exception {
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(Path.of("client.properties"))) {
            props.load(in);
        }
        props.put("key.serializer", StringSerializer.class.getName());
        props.put("value.serializer", StringSerializer.class.getName());

        try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
            RecordMetadata written = producer
                    .send(new ProducerRecord<>("orders", "order-1042", "{\"total\": 129.90}"))
                    .get();
            System.out.printf("partition %d, offset %d%n", written.partition(), written.offset());
        }
    }
}
```

Nothing in that class knows where the bytes end up. The same goes for a consumer: `subscribe`,
`poll` and `commitSync` behave as they do against a classic cluster.

## What changes

### The acknowledgement is slower

A message is confirmed once it is written to a bucket or a database, which is further away than a
local disk. How much slower depends on the service and on its storage. A database in the same
network adds a few milliseconds per write. A service that groups records before writing them to
object storage can add several hundred. Ask the provider for its produce latency, then measure it
with your own client: orders, invoices or telemetry usually tolerate the delay, and a trading engine
that counts in microseconds does not.

For the client, this shifts two settings. `linger.ms` and `batch.size` matter more, because a larger
batch spreads the cost of one storage write over more records. And a producer that calls `get()`
after every `send()`, as the example above does for the sake of clarity, pays the full round trip
each time. Use the callback form of `send()` when throughput matters.

### The replication factor leaves your topic definitions

Copies are handled by the storage, at the durability it already has. A topic declares its partitions
and its retention, by time or by size. Code that creates topics through `AdminClient` with a
replication factor of 3 still runs. The value has no effect.

### Adding a broker moves no data

A broker added to a classic cluster is useless until partitions are moved to it, and that move
copies data while the cluster is already busy. A broker that holds nothing serves clients as soon as
it starts, and removing one loses nothing. Seen from the client, a change in the number of brokers
is a reconnection.

### Storage placement becomes a latency setting

The latency of the cluster follows the latency of its storage. Keep the bucket in the same region as
the brokers, and measure the produce latency from where your application runs before you set its
timeouts.

## What to verify before you migrate

A service that speaks the Kafka protocol is a different program from Apache Kafka. The core paths
are covered, but an application may depend on a feature that a given service implements differently
or leaves out. Before moving an application, run its real client against a real cluster and check
what it relies on:

- transactions and exactly-once semantics (`transactional.id`, `isolation.level=read_committed`);
- compacted topics;
- the `AdminClient` calls made at startup;
- the SASL mechanisms your clients are configured for;
- Kafka Streams or Kafka Connect, which use internal topics and more of the protocol than a plain
  producer or consumer.

## Where the messages are

Since the brokers store nothing, the messages are in the storage the cluster is configured with.
Where that storage is yours, they stay in your account and in the region you chose, under your own
encryption keys. Check this for the service you use, because designs differ: some write to several
buckets, and some keep metadata such as offsets outside your account. List every storage location
and the keys that protect it before you describe your data flows to an auditor.

The design gives up some write latency and gets a cluster whose brokers have
no data to move. The reasoning behind that choice is laid out in a longer piece,
[Kafka without disks](https://blog.camelx.io/kafka-without-disks/).
