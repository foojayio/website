---
title: "Java EventBus Request-Reply with AppRook"
date: "2026-12-23"
description: "Run a Java 25 request-reply example in one JVM, then trace an EventBus request to a consumer on another AppRook node."
authors:
  - "engin-arif-yilmazturk"
image: "eventbus-request-reply.png"
categories:
  - "Java Core"
  - "Microservices"
related_posts:
  - "discovery-messaging-and-caching-in-one-java-runtime"
  - "reactive-messaging-on-quarkus"
  - "cloud-agnostic-microservices-with-halyx"
  - "distributed-cache-invalidation-patterns"
---

An HTTP handler that needs a price quote has three outcomes to handle. The pricing rule can accept the request, reject it, or fail to return a reply before the caller's deadline. Start with the first two outcomes in one JVM. Then move the consumer to another node and check what a network hop adds to the same exchange.

We developed AppRook from WiLabs as a modular Java framework for backend services. This example uses its EventBus to send a message to one consumer and receive a reply. [AppRook overview](https://approok.com/docs/0.1.0/overview/)

## Build the examples

Use JDK 25 and Maven. Both examples were run on Windows with Temurin 25.0.2 and Maven 3.10.0 against the public AppRook `v0.1.0` tag. The release also publishes its library artifacts to Maven Central. [AppRook 0.1.0 release notes](https://approok.com/docs/0.1.0/release-notes/) · [Browser simulator](https://approok.com/?lang=en#rook-bus-lab)

Clone the release tag and package the example module and its dependencies.

```bash
git clone --depth 1 --branch v0.1.0 https://github.com/approok/AppRook.git
cd AppRook
mvn -pl approok-examples -am -DskipTests package
```

Set the classpath to the example classes and the copied runtime dependencies. In Bash on Linux or macOS, separate the entries with a colon.

```bash
exampleCp='approok-examples/target/classes:approok-examples/target/dependency/*'
```

In PowerShell on Windows, use a semicolon between the entries.

```powershell
$exampleCp = 'approok-examples/target/classes;approok-examples/target/dependency/*'
```

## Send a quote request inside one JVM

The repository's `EventBusExample` registers a consumer on `quotes.calculate`. The caller sends a quantity. The consumer accepts quantities from 1 to 25 and charges 750 cents per unit. It returns a JSON object on success and a failure reply for an out-of-range quantity. The caller checks the reply before reading the JSON body. [Quote walkthrough](https://approok.com/docs/0.1.0/how-to/request-a-quote/)

Run the same command in either shell.

```bash
java -cp "$exampleCp" com.approok.examples.eventbus.EventBusExample
```

Look for these four lines after the startup banner. The last two come from the audit and metrics consumers after the accepted quote is published to their separate topics.

```text
Quote accepted for 2 units totaling 1500 cents
Quote rejected. Quantity must be between 1 and 25
Audit received quote for 2 units
Metrics received total of 1500 cents
```

A local consumer and its reply callback can both run inline, before `request` returns. Initialize any state the callback needs before sending the message and keep the callback short. [EventBus delivery and callback behavior](https://approok.com/docs/0.1.0/api/eventbus-request-reply/)

## Send a request to a second node

Run the caller and consumer on connected AppRook nodes. Register the topic only on the consumer node for this check. The default request overload prefers a matching local consumer, so having a registration on the caller as well can change which path you exercise. Check which node handled the message as well as the payload the caller received. [EventBus request–reply API](https://approok.com/docs/0.1.0/api/eventbus-request-reply/)

The consumer hosts HTTP discovery on `127.0.0.1:44601`. The caller joins through that endpoint. The two runtimes use loopback ports `44301` and `44302` for cluster communication. Use two terminals and leave those three ports free.

Save the following as `ClusteredQuote.java` in the repository root. The Java launcher compiles the file in source-file mode. The helper `ExampleSupport` comes from the example module built above and bounds the wait on the launcher thread.

```java
import java.util.List;

import com.approok.core.app.EventBusApplication;
import com.approok.core.async.Promise;
import com.approok.core.cluster.ClusterConfig;
import com.approok.core.cluster.discovery.DiscoveryConfig;
import com.approok.core.eventbus.EventBusMessage;
import com.approok.core.json.JsonObject;
import com.approok.core.socket.SocketAddress;
import com.approok.core.socket.spi.CommunicationSpiConfig;
import com.approok.core.type.DiscoveryType;
import com.approok.examples.support.ExampleSupport;
import com.approok.web.config.HttpDiscoveryServerConfig;
import com.approok.web.http.discoveryV2.HttpDiscoveryV2;

public class ClusteredQuote {
    private static final String HOST = "127.0.0.1";
    private static final String TOPIC = "quotes.calculate";

    public static void main(String[] args) {
        int exitCode = 0;
        try {
            run(args);
        } catch (Exception failure) {
            failure.printStackTrace(System.err);
            exitCode = 1;
        }
        // This launcher owns its JVM. Discovery can leave peer client threads behind.
        System.exit(exitCode);
    }

    private static void run(String[] args) throws Exception {
        if (args.length != 1 || !List.of("consumer", "caller").contains(args[0])) {
            throw new IllegalArgumentException("Use consumer or caller");
        }

        boolean consumer = args[0].equals("consumer");
        var endpoint = new HttpDiscoveryServerConfig().setHost(HOST).setPort(44601);
        endpoint.setWorkerThreads(1);
        var discovery = new DiscoveryConfig().setDiscoveryType(DiscoveryType.HTTP);
        if (consumer) {
            discovery.setHttpDiscoveryServerConfig(endpoint);
        } else {
            discovery.setDiscoveryServerAddress("http://" + HOST + ":44601" + endpoint.getRootPath() + "/");
        }
        var transport = new CommunicationSpiConfig(SocketAddress.inetSocketAddress(
                consumer ? 44301 : 44302, HOST));
        transport.getServerConfig().setWorkerThreads(1);

        var app = new EventBusApplication("quote-" + args[0], ExampleSupport.appRookConfig());
        app.setClusterConfig(new ClusterConfig("article-quotes")
                .setDiscoverySpiConfig(discovery).setCommunicationSpiConfig(transport));

        try (AutoCloseable stopLoops = () -> ExampleSupport.shutdown(app)) {
            ExampleSupport.deploy(app);
            try {
                if (consumer) {
                    app.eventBus().consumer(TOPIC, request -> {
                        int quantity = request.getBodyAsJsonObject().getInteger("quantity", 0);
                        if (quantity < 1 || quantity > 25) {
                            request.replyFail("Quantity must be between 1 and 25");
                            return;
                        }
                        System.out.println("quote-consumer: received quantity " + quantity);
                        request.replySuccess(new JsonObject()
                                .put("totalCents", quantity * 750)
                                .put("handledBy", app.name()));
                    });
                    System.out.println("quote-consumer: ready. Press Enter to stop.");
                    System.in.read();
                } else {
                    var response = Promise.<EventBusMessage>promise();
                    app.eventBus().request(TOPIC, new JsonObject().put("quantity", 2), response::complete);
                    EventBusMessage reply = ExampleSupport.await(response.future());
                    if (reply.failed()) {
                        throw new IllegalStateException("Remote quote failed", reply.cause());
                    }
                    JsonObject quote = reply.getBodyAsJsonObject();
                    int total = quote.getInteger("totalCents", -1);
                    String node = quote.getString("handledBy");
                    if (total != 1500 || !"quote-consumer".equals(node)) {
                        throw new IllegalStateException("Unexpected remote quote: " + quote);
                    }
                    System.out.printf("quote-caller: %d cents from %s%n", total, node);
                }
            } finally {
                try {
                    if (consumer && app.cluster().getDiscoverySpi() instanceof HttpDiscoveryV2 server
                            && server.getHttpServer() != null) {
                        ExampleSupport.await(server.getHttpServer().stopGracefully());
                    }
                } finally {
                    ExampleSupport.<Void>await(app::stopApplication);
                }
            }
        }
    }
}
```

From the first terminal, start the consumer. Set `exampleCp` again if this is a new shell.

```bash
java -cp "$exampleCp" ClusteredQuote.java consumer
```

When the first terminal prints `quote-consumer: ready. Press Enter to stop.`, open the second terminal in the same directory, set `exampleCp`, and run the caller.

```bash
java -cp "$exampleCp" ClusteredQuote.java caller
```

The consumer and caller print these lines in their respective terminals.

```text
quote-consumer: received quantity 2
quote-caller: 1500 cents from quote-consumer
```

The caller exits after checking the quote and the name returned by the consumer. Press Enter in the first terminal to stop the consumer. Both processes exited with status `0` in the verification run. The runtime logged communication socket closure during shutdown.

A business rejection carries a reply from the consumer. A remote request can also expire while it waits for a reply. Keep those cases distinct when mapping the result back to an HTTP response. The right deadline depends on how long the caller can wait and how much time its downstream work needs.

For a full HTTP-to-EventBus trace, the invoice example passes a request through the AppRook Gateway, an HTTP node, and a remote EventBus consumer. It follows the same request with a trace ID. [Invoice tracing walkthrough](https://approok.com/docs/0.1.0/how-to/trace-an-invoice-from-the-gateway-to-its-eventbus-log/)
