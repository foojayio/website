---
title: "Serving HTTPS and Changing Routes at Runtime with AppRook"
date: "2026-12-30"
description: "Add v2 of an orders API, serve both versions, then retire v1. Six HTTPS requests show which Java handler answers on the same port."
authors:
  - "muharrem-ugurelli"
image: "https-live-routes-cover.jpg"
categories:
  - "Tutorials"
  - "Microservices"
related_posts:
  - "discovery-messaging-and-caching-in-one-java-runtime"
  - "explore-spring-framework-7-features-api-versioning"
  - "your-tls-stack-is-lying-about-zero-copy"
  - "tomcat-tlsv13-cipher-configuration-spring-boot"
---

Suppose two clients need different versions of an orders API for a week. One still calls `GET /v1/orders`. The other is ready for `GET /v2/orders`. Can the Java service introduce the new endpoint, serve both, then retire the old one while keeping its HTTPS listener open?

We tried that sequence over six HTTPS requests. The orders application bound one address, the client stayed pointed at it, and the successful responses named the API version that actually handled the request. We maintain AppRook. For this example we used the embedded HTTP server in its web module.

## Let the Java application own the port

An AppRook `RestAPIApplication` takes an `HttpServerConfig`. The application opens the listening socket during deployment. A client can send requests straight to that socket. For a small service on a machine you control, the deployment can consist of a Java process and its configuration. The Java process can serve HTTPS on its own. If your reverse proxy already handles public certificates and ingress, you can keep it.

Here is the listener configuration from the experiment. `app` is the orders application. `tls` is a test fixture that generates a short-lived certificate whose subject alternative names include `localhost` and `127.0.0.1`.

```java
var endpoint = HttpServerConfig.of("127.0.0.1", 0, "/");
endpoint.setWorkerThreads(1);
endpoint.setSsl(true);
endpoint.setSslConfiguration(tls.serverConfig());
endpoint.setOnNotFoundHandleParentPath(useFallback);
app.setEndPointConfig(endpoint);
ExampleSupport.deploy(app);
```

Port zero asks the OS for an available port. The client reads the assigned port once and connects over loopback. It trusts the test certificate and keeps hostname verification on. A public deployment would use its service hostname, corresponding certificate and intended bind address. [TLS fixture](https://github.com/approok/AppRook/blob/cefaea7b5e12fb8491c3951165e6aff16d28dd48/approok-examples/src/main/java/com/approok/examples/support/LoopbackTls.java)

The repository includes a smaller example for testing the transport on its own. Its HTTP and HTTPS profiles both served a greeting. In our run, both returned `200` to a GET, `201` to a POST with a name, and `400` to a POST missing the name. The secure client reported TLS 1.2 in that run. [REST launcher](https://github.com/approok/AppRook/blob/cefaea7b5e12fb8491c3951165e6aff16d28dd48/approok-examples/src/main/java/com/approok/examples/web/RestExampleLauncher.java)

## Give each version a name

The companion program starts with v1. Once the client has made its first two requests, the program registers v2 on the running router. The helper connects each GET path to a handler. Later we use the route name to remove that version.

```java
static void addOrders(RestAPIApplication app, String version) throws Exception {
    var route = app.getRouter().route("orders-" + version, "/" + version + "/orders", HttpMethod.GET);
    route.handler(ctx -> HttpUtil.endResponse(ctx.response(), HttpResponseStatus.OK,
            new JsonObject().put("version", version)));
    ExampleSupport.await(route.whenApplied());
}
```

After `addOrders(app, "v2")` completes, the client queries both paths again. Only after verifying two successful results with different version fields does the program withdraw v1.

```java
ExampleSupport.await(app.getRouter().removeRouteAsync("orders-v1"));
```

Both waits run on the demo's main thread. By the time the client sends its next request, the router has applied the change. In a rollout, the overlap gives clients a migration window. The service operator still decides when v1 consumers have finished migrating.

**Who supplies the 404?** At the tested revision, AppRook's default response to an unmatched direct request was `403 Resource not found`. The companion makes the API's missing-route policy explicit. It enables parent-path matching and registers a GET handler on `/`. When that handler is the selected terminal route, it sends HTTP 404 with a JSON error. When a more specific route is selected, it calls `ctx.next()`. This handler stays in place throughout the run. The program actually adds and removes the versioned routes. Run it with `--default-missing` to see the framework's default response to the same two unmatched requests. [Router matching and mutation](https://github.com/approok/AppRook/blob/cefaea7b5e12fb8491c3951165e6aff16d28dd48/approok-web/src/main/java/com/approok/web/http/route/HttpRouter.java) · [Default response implementation](https://github.com/approok/AppRook/blob/cefaea7b5e12fb8491c3951165e6aff16d28dd48/approok-web/src/main/java/com/approok/web/HttpUtil.java)

## Watch the same listener through all three phases

| Phase | GET /v1/orders | GET /v2/orders |
| --- | --- | --- |
| Before adding v2 | 200 · `{"version":"v1"}` | 404 |
| Both routes registered | 200 · `{"version":"v1"}` | 200 · `{"version":"v2"}` |
| After removing v1 | 404 | 200 · `{"version":"v2"}` |

Here is the output from one run. The ephemeral port and PID will vary. The client checked the TLS session on every response and decoded the JSON for each successful GET. The program also checked that the server object and bound port were the same at the end.

```text
PID 902552, listener https://127.0.0.1:56116
before GET /v1/orders -> 200 {"version":"v1"}
before GET /v2/orders -> 404 {"error":"Route not found"}
overlap GET /v1/orders -> 200 {"version":"v1"}
overlap GET /v2/orders -> 200 {"version":"v2"}
after GET /v1/orders -> 404 {"error":"Route not found"}
after GET /v2/orders -> 200 {"version":"v2"}
```

We sent all six requests to the listener, one at a time. What happens to a request already in flight, or to a gateway's copy of the route table, needs a separate test. AppRook's cluster tests exercise a gateway with an active request and a queued request while a service withdraws a route. [Gateway withdrawal test](https://github.com/approok/AppRook/blob/cefaea7b5e12fb8491c3951165e6aff16d28dd48/approok-web/src/test/java/com/approok/web/app/GatewayRouteWithdrawalTest.java)

## Run it yourself

Use a fresh AppRook source checkout at `cefaea7b5e12fb8491c3951165e6aff16d28dd48`. Download [OrdersLiveRoutes.java](https://gist.githubusercontent.com/savmm/20af1d3e43bf635eec8dac68b4b4a84b/raw/11fcbdd79cdfbf406b8e3fb9fd5ce6f6287dc931/OrdersLiveRoutes.java) and put it next to the checkout directory. The demo uses the repository's example helpers for starting and stopping the runtime and provisioning its local certificate. We used Temurin JDK 25.0.4.1 and Maven 3.10.0. From the checkout root, build once.

```sh
mvn -pl approok-examples -am -DskipTests package
```

In PowerShell, run the repository's transport check and then the companion program.

```powershell
$cp = 'approok-examples/target/classes;approok-examples/target/dependency/*'
java -cp "$cp" com.approok.examples.web.RestExampleLauncher
java -cp "$cp" ../OrdersLiveRoutes.java
```

In a POSIX shell, the classpath separator is a colon.

```sh
cp='approok-examples/target/classes:approok-examples/target/dependency/*'
java -cp "$cp" com.approok.examples.web.RestExampleLauncher
java -cp "$cp" ../OrdersLiveRoutes.java
```

When you try this on your own API, call both versions during the overlap. A health check can tell you the Java process is alive. The version field shows which handler answered the client on the port it already uses.
