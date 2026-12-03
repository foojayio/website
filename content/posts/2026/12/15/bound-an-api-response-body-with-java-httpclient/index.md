---
title: "Bound an API response body with Java HttpClient"
date: "2026-12-15"
description: "Cap an upstream API response before JSON parsing with Java HttpClient. A local HTTP fixture verifies the exact size boundary and an oversized response."
authors:
  - "zhang-bo"
image: "response-byte-limit.jpg"
categories:
  - "Java Core"
related_posts:
  - "spring-boot-4-http-interface-clients"
  - "one-base-url-many-coding-agents-what-an-openai-compatible-gateway-looks-like-from-java-net-http"
  - "your-java-app-is-full-of-zombies"
  - "what-jstack-misses-when-your-java-service-uses-virtual-threads"
---

An API lookup can return a successful status and still deliver more data than an importer is prepared to process. A worker that buffers the whole response can spend memory on data it will eventually discard. In Java, you can stream the body and enforce a limit before passing bytes to a JSON parser.

Consider a tool that previews media from public posts. I maintain EasyDown, a paid developer API for this use case. The [EasyDown API documentation](https://easydown.org/docs/en/api) is one reference for how an upstream lookup fits into an importer. The example below uses a loopback server and synthetic bytes, so you can reproduce the boundary locally.

## Decide what counts toward the limit

The caller chooses a byte limit for this endpoint. A small metadata response and a media file usually need different limits. This example allows 64 KiB for an HTTP 200 body and returns the bytes only when the response fits.

`HttpResponse.BodyHandlers.ofInputStream()` makes the response body available as a stream. Once you have checked the status, read up to the limit plus one byte. If a body contains exactly 65,536 bytes, it passes. A single extra byte gives the importer enough information to reject it. This works when the response arrives in chunks as well.

## Run a local boundary check

Save the following as `BoundedApiResponse.java`. The program runs an HTTP server on an available loopback port. Its fixtures include a short response, an exact-limit response, one extra byte, and a service failure.

```java
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

public class BoundedApiResponse {
    private static final int MAX_BODY_BYTES = 64 * 1024;

    static byte[] readMetadata(HttpClient client, HttpRequest request)
            throws IOException, InterruptedException {
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream body = response.body()) {
            if (response.statusCode() != 200) {
                throw new IOException("Unexpected HTTP status " + response.statusCode());
            }
            byte[] bytes = body.readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) {
                throw new IOException("Metadata body exceeds " + MAX_BODY_BYTES + " bytes");
            }
            return bytes;
        }
    }

    public static void main(String[] args) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/short", exchange -> {
            try (exchange) {
                byte[] data = new byte[] {1, 2, 3};
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        server.createContext("/exact", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write(new byte[MAX_BODY_BYTES]);
            }
        });
        server.createContext("/oversized", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write(new byte[MAX_BODY_BYTES + 1]);
            }
        });
        server.createContext("/unavailable", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(503, -1);
            }
        });
        server.start();

        String origin = "http://127.0.0.1:" + server.getAddress().getPort();
        try (var client = HttpClient.newHttpClient()) {
            checkLength(client, origin + "/short", 3);
            checkLength(client, origin + "/exact", MAX_BODY_BYTES);
            checkFailure(client, origin + "/oversized",
                    "Metadata body exceeds " + MAX_BODY_BYTES + " bytes");
            checkFailure(client, origin + "/unavailable", "Unexpected HTTP status 503");
            System.out.println("Four response fixtures passed");
        } finally {
            server.stop(0);
        }
    }

    private static void checkLength(HttpClient client, String url, int expected)
            throws Exception {
        if (readMetadata(client, request(url)).length != expected) {
            throw new AssertionError("Unexpected body length");
        }
    }

    private static void checkFailure(HttpClient client, String url, String expected)
            throws Exception {
        try {
            readMetadata(client, request(url));
        } catch (IOException failure) {
            if (expected.equals(failure.getMessage())) {
                return;
            }
            throw failure;
        }
        throw new AssertionError("Expected a response failure");
    }

    private static HttpRequest request(String url) {
        return HttpRequest.newBuilder(URI.create(url)).GET().build();
    }
}
```

Run `java --add-modules jdk.httpserver BoundedApiResponse.java` with JDK 21. The program reports four passing fixtures. The loopback server sends the large fixtures with chunked transfer encoding, so the boundary check operates on the bytes that arrive.

## Carry the same rule into the importer

Keep the check at the boundary where the caller owns the response stream. The try-with-resources block closes it after a status failure, an oversized body, or a successful read. A live integration can record the outcome and byte limit without retaining response data in its logs. After a successful read, it can run content-type and JSON validation before accepting any fields.

Set the deadline for receiving the body independently of the size limit. The size check limits bytes consumed by this reader. A response can still take time to deliver each byte.

*AI assisted with drafting. The code uses only the JDK and was run locally against the four fixtures.*
