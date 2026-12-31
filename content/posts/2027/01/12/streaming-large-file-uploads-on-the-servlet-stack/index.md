---
title: "Streaming Large File Uploads on the Servlet Stack"
date: "2027-01-12"
description: "The same guarantees without WebFlux: request.getInputStream(), the multipart resolver out of the way, bounded buffers, and a 512MB upload through a 256MB heap."
authors:
  - "denis-kalgushkin"
image: "cover.jpg"
categories:
  - "Spring"
  - "Streaming"
  - "Performance"
related_posts:
  - "streaming-large-file-uploads"
  - "better-error-handling-for-your-spring-boot-rest-apis"
  - "debugging-virtual-threads-java-25"
  - "demystifying-jvm-memory-management"
canonical: "https://denis111.hashnode.dev/streaming-large-file-uploads-on-the-servlet-stack"
---

## Introduction

[Part 1](https://foojay.io/today/streaming-large-file-uploads/) ended with a promise: you don't have to move to WebFlux to stop buffering uploads.

That matters because most Spring applications are not reactive. They are Spring MVC and Tomcat, with JPA repositories, JDBC templates and a dozen libraries that were never written for `Flux` and `Mono`. Rewriting an upload endpoint in WebFlux buys you a reactive island in a blocking application, and a great deal of pain at the boundary — a slower, riskier change than the upload endpoint itself. Most teams can't make that move, and shouldn't have to.

So this is the other half of the story: the same guarantees, on the stack you already have.

- Why `MultipartFile` — and even a handler that avoids it — buffers the whole upload before you get to touch it
- How to keep Spring's multipart resolver away from one upload path while the rest of the application keeps normal multipart handling
- How to read the request as a real stream and parse `multipart/form-data` incrementally, in a bounded buffer
- One-pass storage with your own size ceiling, SHA-256 and cleanup that survives a client disconnect
- The part that is genuinely harder than WebFlux: backpressure. On the servlet stack it is a thread-pool policy you have to design, not a property of the framework.

The companion code for this post lives in `servlet/`, next to the Part 1 WebFlux module (Spring Boot 4.2.1, Tomcat 11, JDK 25). Every behavioural claim about this code is pinned by a test; if a future Spring or Tomcat version changes the behaviour, the build will say so.

**Part 3** picks up the stream where this leaves it: storage to S3, file-type detection from the first few hundred bytes, bounded antivirus scanning, and a pipeline that fans out over a single read of the request — including the failure mode worth knowing about before you put an upload endpoint on the public internet.

---

## The Good News and the Bad News

The good news is that the servlet API can stream. `HttpServletRequest.getInputStream()` is a real stream, delivered as the client sends it. There is no `PartEvent` equivalent to learn, because you never needed one — the servlet stack's mistake is not that streaming is impossible. It is that `MultipartFile` exists and is so convenient that nobody reaches for the stream underneath.

The bad news is that the framework actively works against you.

Spring MVC parses a `multipart/form-data` request before your handler runs, regardless of what the handler declares. The sequence is:

1. `DispatcherServlet` calls `checkMultipart(request)`.
2. The `MultipartResolver` (`StandardServletMultipartResolver` in a Boot servlet application) decides the request is multipart.
3. Unless `spring.servlet.multipart.resolve-lazily=true`, the resolver eagerly calls into the servlet container (`request.getParts()`).
4. The container — Tomcat, in the companion project — reads the **entire** request body and spools each part to memory or a temp file, depending on `spring.servlet.multipart.file-size-threshold`.

Only then is your handler method invoked. By that point the bytes have been received, copied and stored somewhere, and `request.getInputStream()` has nothing left in it.

This is the snippet that gets shared as the fix, and it does not work:

```java
@PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
public ResponseEntity<UploadResult> upload(HttpServletRequest request,
                                           @RequestParam("metadata") String metadataJson) {
    // No MultipartFile here on purpose — but the multipart resolver has already parsed the body.
    try (InputStream in = request.getInputStream()) {   // reads 0 bytes
        ...
    }
}
```

It is pinned as a deliberately broken endpoint in the companion project:

```bash
curl -X POST http://localhost:8080/api/legacy/input-stream \
  -F 'metadata={"filename":"buffered.bin","contentType":"application/octet-stream"}' \
  -F 'file=@512k.bin'

{"streamedBytes":0,"partBytes":524288}
```

The handler's input stream yielded **0 bytes**. The container had already parsed the 524,288-byte file into the `file` part, because the resolver parsed the body before the handler was called. The `@RequestParam` alone is enough to make Spring resolve the multipart request — and with the default eager resolver, even a handler with no parameters at all would get an already-consumed stream.

### What `MultipartFile` actually costs

The conventional endpoint has the same problem with a friendlier face:

```java
@PostMapping(value = "/api/legacy/multipart-file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
public ResponseEntity<UploadResult> multipartFile(@RequestParam("metadata") String metadataJson,
                                                  @RequestParam("file") MultipartFile file)
        throws IOException {
    // The whole body has been received and spooled before this line runs.
    ...
}
```

Be precise about where the bytes are, because the two settings fail differently:

- **`file-size-threshold: 0` (the Boot default)** spools every part to a temp file as it arrives. Ten concurrent 2GB uploads is 20GB of temp disk you didn't plan for, and the handler still does not run until the last byte lands. The companion test sends half a 512KB body over a raw socket and watches a non-empty temp file appear under `spring.servlet.multipart.location` while nothing has reached storage and the controller has not run.
- **A threshold above the file size** keeps the part in the heap instead. That is the version that kills the JVM — and every other in-flight request with it. The proof IT runs the same 512MB upload through a 256MB heap with `file-size-threshold=1GB`; the servlet streaming endpoint returns 201, and this endpoint dies with `OutOfMemoryError`.

And the limits are Spring's, not yours: Spring Boot's defaults are `spring.servlet.multipart.max-file-size=1MB` and `max-request-size=10MB`. Raise them to accept real files and you have bought more spooling; set a per-tenant quota or a policy check before the bytes land and you can't, because the handler hasn't run yet.

---

## Keeping the Resolver Away from the Upload

There are three honest ways to get a raw stream out of a servlet request. Pick one deliberately:

| Approach | What it takes | Trade-off |
|---|---|---|
| **Raw client body** (`application/octet-stream`, filename in a header or query) | Just call `request.getInputStream()`; the request is not multipart, so the resolver never engages | Simplest, but every client and the browser `FormData` path must change format |
| **Disable multipart resolution globally** (`spring.servlet.multipart.enabled=false`) | No multipart parsing anywhere; parse the framing yourself | One setting, but every other controller in the application loses `MultipartFile` too |
| **A dedicated servlet mapped to the upload path** (what this project does) | Register a plain `HttpServlet` at the exact path `/api/upload` | Upload framing is yours to parse, but the rest of the application keeps normal Spring MVC multipart support |

The third option is a scoped bypass. Servlet mapping rules say an exact path mapping wins over `DispatcherServlet`'s `/` mapping, so a request to `/api/upload` never enters `DispatcherServlet` at all — and the multipart resolver, which only runs inside `DispatcherServlet`, never sees it. Every other path keeps working the way it always did.

```java
@Configuration(proxyBeanMethods = false)
public class UploadServletConfig {

    public static final String UPLOAD_PATH = "/api/upload";

    @Bean
    ServletRegistrationBean<StreamingUploadServlet> streamingUploadServlet(
            StreamingUploadService uploads,
            UploadConcurrencyGate gate,
            ProblemDetailsWriter problems,
            JsonMapper jsonMapper) {
        StreamingUploadServlet servlet = new StreamingUploadServlet(uploads, gate, problems, jsonMapper);
        ServletRegistrationBean<StreamingUploadServlet> registration =
                new ServletRegistrationBean<>(servlet, UPLOAD_PATH);
        registration.setName("streamingUploadServlet");
        registration.setLoadOnStartup(1);
        return registration;
    }
}
```

Two details make the bypass airtight: the servlet is registered **without** a `MultipartConfigElement`, and it only ever calls `request.getInputStream()` — never `getParameter()` or `getPart()`, which are the calls that would make Tomcat itself parse a multipart body.

Keeping `multipart/form-data` also means the wire format is unchanged. The same `curl -F` command works, the same browser `FormData` works, and the request shape matches Part 1: `metadata` first, `file` second.

### Proof, not faith

The companion test `ResolverBypassTest` sets Spring's multipart limits to **1KB per file and 4KB per request**, installs a counting `MultipartResolver` in place of the standard one, and uploads 4MB to `POST /api/upload`:

- the response is **201** and the digest matches;
- the resolver was called **zero** times;
- the multipart temp directory stays empty.

Then the same test sends a tiny request to a legacy Spring MVC multipart endpoint, and the counter goes up. The resolver is alive and installed; it is the routing that keeps it away from the upload. A 3KB file sent to that legacy endpoint on the same server gets **413** from the 1KB limit, while the streaming endpoint accepted 4MB.

---

## The Streaming Endpoint

What the dedicated servlet does is small on purpose. Cheap checks first — method, content type, a boundary parameter, a free upload slot — then hand the raw input stream to the service:

```java
public class StreamingUploadServlet extends HttpServlet {

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            response.setHeader(HttpHeaders.ALLOW, "POST");
            problems.write(response, HttpStatus.METHOD_NOT_ALLOWED, "Method not allowed",
                    "Uploads are accepted with POST only");
            return;
        }
        handleUpload(request, response);
    }

    private void handleUpload(HttpServletRequest request, HttpServletResponse response) throws IOException {
        // Content-Type must be multipart/form-data with a boundary, and a slot must be free,
        // before a single body byte is read.
        ...
        if (!gate.tryAcquire()) {
            response.setHeader(HttpHeaders.RETRY_AFTER, "5");
            problems.write(response, HttpStatus.SERVICE_UNAVAILABLE, "Too many uploads in progress",
                    "All " + gate.maxConcurrentUploads() + " upload slots are busy; retry shortly");
            return;
        }
        long startedAt = System.nanoTime();
        try {
            UploadResult result;
            try (InputStream body = request.getInputStream()) {
                result = uploads.store(body, boundary, startedAt);
            }
            writeResult(response, result);
        } catch (UploadTooLargeException ex) {
            problems.write(response, HttpStatus.CONTENT_TOO_LARGE, "Upload too large", ex.getMessage());
        } catch (UploadTimedOutException ex) {
            problems.write(response, HttpStatus.REQUEST_TIMEOUT, "Upload timed out", ex.getMessage());
        } catch (InvalidUploadException ex) {
            problems.write(response, HttpStatus.BAD_REQUEST, "Invalid upload request", ex.getMessage());
        } catch (StorageException ex) {
            // The exception message names server-side paths; log it, do not echo it to the caller.
            log.error("Storage failure", ex);
            problems.write(response, HttpStatus.INTERNAL_SERVER_ERROR, "Storage failure",
                    "The upload could not be stored; the server logged the details");
        } catch (IOException ex) {
            log.debug("Upload aborted before completion: {}", ex.toString());
            writeProblemQuietly(response, HttpStatus.BAD_REQUEST, "Invalid upload request",
                    "The upload body ended before the multipart request was complete");
        } finally {
            gate.release();
        }
    }
}
```

Because this servlet is not a Spring MVC handler, `@RestControllerAdvice` never sees its failures; it writes RFC 9457 problem details itself (`ProblemDetailsWriter`), including `408` for a timed-out upload. A storage failure is logged server-side and answered with a generic `500` detail — the path-bearing exception message never reaches the caller. Error responses set `Connection: close`, because we stopped parsing at the first error and deliberately did not drain the remainder of the body.

### Parsing multipart without buffering

Here is the price of keeping `multipart/form-data`: you have to parse the framing yourself. The alternative — switching clients to a raw body — makes this section disappear, at the cost of changing every client.

The parser is small because the endpoint's shape is small. Parts arrive in order; `metadata` comes first, `file` second; there is one pass, so there is no looking back. Only those two parts are accepted: an unexpected part is rejected with 400 before its body is read, so an attacker cannot keep a worker thread busy sending a part that is never stored. Requests are capped at `upload.max-parts` (8), the preamble at 8KB, and every byte read from the socket counts against a total request ceiling of `max-bytes + max-metadata-bytes + 64KB`. A file part is exposed as an `InputStream` that ends at the next boundary marker.

The subtle part is that a boundary marker can straddle two reads. If you read 64KB at a time and emit everything except what you have scanned, a marker split across the boundary loses the file's bytes or corrupts the framing. `MultipartParser` keeps the last `delimiter.length - 1` bytes of every refill uncommitted until it has seen enough following bytes to know whether they are the start of a marker or just file content:

```java
int idx = indexOf(buffer, pos, limit, delimiter);
if (idx >= 0) {
    int available = idx - pos;
    if (available > 0) {
        int toCopy = Math.min(len, available);
        System.arraycopy(buffer, pos, b, off, toCopy);
        pos += toCopy;
        return toCopy;
    }
    // At a candidate marker. A real delimiter is followed by CRLF or "--"; anything else is
    // boundary-like content (RFC 2046 forbids the prefix, but short boundaries occur in files).
    int afterDelimiter = idx + delimiter.length;
    if (limit - afterDelimiter < 2 && !eof) {
        refill(); // keep the candidate bytes; read enough to inspect its suffix
        continue;
    }
    if (isDelimiterSuffix(afterDelimiter)) {
        finishPart();
        ended = true;
        return -1;
    }
    b[off] = buffer[pos++];
    return 1;
}
// No complete marker in the buffer. Hold back the only bytes that could be its start, and
// emit only what is provably part content.
int available = limit - pos - (delimiter.length - 1);
if (available > 0) {
    int toCopy = Math.min(len, available);
    System.arraycopy(buffer, pos, b, off, toCopy);
    pos += toCopy;
    return toCopy;
}
if (eof) {
    throw truncatedBody();
}
refill();
```

The buffer is `read-buffer-size + delimiter.length + 8` bytes, so there is always room for the hold-back plus one full read (and the two-byte lookahead after a candidate marker). A boundary-like line such as `--boundary-chapter` is not a delimiter: only CRLF or `--` after the marker ends a part. The parser also bounds everything an attacker could inflate cheaply: boundary length (70 characters, printable ASCII), part header line length (8KB), total headers (16KB) and the preamble (8KB). It is deliberately strict about CRLF line endings and malformed framing.

One honest caveat: this parser handles the shape this endpoint accepts — an optional preamble, parts with `Content-Disposition` and optional `Content-Type`, CRLF endings, and the closing boundary. It does not implement every corner of RFC 7578 (nested `multipart/mixed`, `filename*` decoding, transport padding, bare-LF headers). If you need those, use a reviewed parser, or change the client to send a raw body. "Parse multipart yourself" should be a scoped decision, not an accident.

The service routes parts in one pass:

```java
int parts = 0;
while (parser.nextPart()) {
    if (++parts > maxParts) {
        throw new InvalidUploadException(
                "Multipart request contains more than " + maxParts + " parts");
    }
    String partName = parser.name();
    switch (partName) {
        case METADATA_PART -> metadata = readMetadata(parser);
        case FILE_PART -> {
            metadata = requireMetadataBeforeFile(metadata);
            if (stored != null) {
                throw new InvalidUploadException("Only one '" + FILE_PART + "' part is supported");
            }
            String declared = metadata.filename();
            String safeDeclared = sanitize(declared);
            spec = new StorageSpec(UUID.randomUUID().toString(), safeDeclared,
                    metadata.contentType());
            stored = storage.store(parser.body(), spec);
        }
        default -> throw new InvalidUploadException(
                "Unexpected multipart part '" + sanitize(partName) + "'");
    }
}
```

Metadata is read into a bounded buffer (`upload.max-metadata-bytes`, 64KB) and decoded as JSON. The file part is handed straight to storage as an `InputStream`. Because it is a single pass, `metadata` must arrive before `file` — the same constraint as Part 1, for the same reason.

---

## Streaming to Storage

The storage backend is the servlet-stack mirror of Part 1's `FileSystemStorageBackend`: one fixed buffer, one pass for hashing and writing, a `.part` file that only becomes visible under the final key by rename, and cleanup in a `finally` block.

```java
@Override
public StoredUpload store(InputStream content, StorageSpec spec) throws IOException {
    // Keys are server-generated UUIDs; the client's filename never touches this path.
    String key = spec.key() == null || spec.key().isBlank() ? UUID.randomUUID().toString() : spec.key();
    Path tempFile = root.resolve(key + ".part");
    Path targetFile = root.resolve(key);
    MessageDigest digest = sha256();
    long written = 0;
    boolean committed = false;
    OutputStream out = null;

    try {
        Files.createDirectories(root);
        out = Files.newOutputStream(tempFile, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        byte[] buffer = new byte[bufferSize];
        int read;
        while ((read = content.read(buffer)) != -1) {
            long total = written + read;
            if (total > maxBytes) {
                throw new UploadTooLargeException(maxBytes, total);   // before writing the chunk
            }
            digest.update(buffer, 0, read);
            out.write(buffer, 0, read);
            written = total;
        }
        out.close();
        out = null;
        moveIntoPlace(tempFile, targetFile);                          // atomic rename
        committed = true;
    } finally {
        if (out != null) {
            try { out.close(); } catch (IOException ignored) { /* best effort */ }
        }
        if (!committed) {
            deleteQuietly(tempFile);
        }
    }
    return new StoredUpload(targetFile.getFileName().toString(), written,
            HexFormat.of().formatHex(digest.digest()));
}
```

Four things there are worth naming, because each is a bug in the naive version:

- **A bounded buffer, not the file.** `read-buffer-size` (64KB by default) is the read/write chunk. The parser holds one buffer and the storage backend holds one, so memory per in-flight upload is roughly 128KB regardless of whether the upload is 5MB or 50GB. (The production code wraps the OS-level failures in `StorageException` and falls back to a plain move on filesystems without atomic rename; the real class is in the repository.)
- **The size ceiling is enforced mid-stream**, before the offending chunk is written. An oversized upload is rejected while the bytes are still arriving instead of after the whole file has been received. The trade-off is the same as Part 1's: when you abort mid-upload, the client may see the connection drop before the error body arrives.
- **The digest is computed in the same pass** and costs nothing extra. If the bytes on disk ever differ from what the client sent, you find out immediately.
- **A partial file never survives a failure.** The `finally` block deletes the `.part` file for every exit path: the size limit, a storage error, a malformed trailing part, an `IOException` from the client, or a connection reset mid-body. The final file appears only by rename, after the stream is closed — which also matters on Windows, where an open file cannot be moved.

There is one more failure mode worth handling: if the file part completes and a later part then makes the request invalid, the service rolls back the already-committed object with `storage.delete(key)` so a request that returned an error leaves nothing behind.

### A client that disappears

On the servlet stack the server learns about a disconnect in one of two ways: `request.getInputStream().read()` throws an `IOException` (Tomcat's `ClientAbortException`, usually a reset), or the stream ends cleanly at the wrong place and the parser raises `InvalidUploadException`. Either way the `finally` block removes the partial file, and the servlet maps the failure to a 400 if anyone is still there to read it.

The companion test `ClientDisconnectTest` sends headers, metadata and 1MB of a 4MB upload over a raw socket, waits until the `.part` file exists, then resets the socket with `SO_LINGER=0`. Within the polling window the storage directory is empty: no `.part`, no final file.

The error mapping is also split by who failed. A `StorageException` (disk full, permission denied, failed rename) is our fault and becomes a 500 with a generic detail — the exception message names server paths, so it is logged server-side and not echoed. An `IOException` read from the request stream is the client's connection and becomes a quiet 400. Keeping those separate matters when a storage failure would otherwise look like a client disconnect. An upload that runs past `upload.max-duration` becomes a 408 "Upload timed out".

---

## Backpressure Is Yours

This is where the servlet version is genuinely harder than WebFlux.

In WebFlux, the file writer requests the next buffer only when the previous write completes, and that demand propagates back through the parser to the socket. A slow disk slows the client down without occupying a thread.

On the servlet stack there is no demand signal from the framework. One container worker thread runs the whole transfer, and it is parked for the entire duration:

- **A slow client** parks the thread in `read()` while waiting for bytes.
- **A slow disk** parks the thread in `write()`. Because the thread stops reading the socket while it is parked, TCP flow control does eventually slow the sender too — but the thread stays occupied the whole time.

So the concurrency ceiling is not connections; it is threads, and the cost of a slow client is a held thread. If you do nothing, enough slow uploads occupy every thread in Tomcat's pool and starve the rest of the application.

The policy has to be explicit. This project chooses **reject, don't queue**:

```java
if (!gate.tryAcquire()) {
    response.setHeader(HttpHeaders.RETRY_AFTER, "5");
    problems.write(response, HttpStatus.SERVICE_UNAVAILABLE, "Too many uploads in progress",
            "All " + gate.maxConcurrentUploads() + " upload slots are busy; retry shortly");
    return;
}
```

`UploadConcurrencyGate` is a `Semaphore` sized by `upload.max-concurrent-uploads` (default 8). A request that cannot get a permit gets **503** with `Retry-After: 5` immediately, before a byte of its body is read — no queue inside the application. Queueing a multi-gigabyte upload behind slow transfers usually means it times out anyway, and fail-fast gives the caller a clear signal to back off. Tomcat's own pool is bounded underneath: 32 worker threads (`server.tomcat.threads.max`), an executor queue capped at 64 (`server.tomcat.threads.max-queue-capacity` — unbounded by default), 1024 max connections and an OS accept backlog of 32. Requests beyond the executor queue are rejected rather than accumulating in memory; note that `accept-count` only bounds the listen backlog once `max-connections` is reached, it is not the request queue.

A permit is only bounded in time if the transfer itself is. Two limits do that: `upload.read-stall-timeout` (default 30s) switches on Tomcat's dedicated upload read timeout, so a connection that stops sending is aborted with an `IOException`; and `upload.max-duration` (default 2h) is a wall-clock deadline checked on every read, so a client that trickles a byte at a time — never stalling long enough for the read timeout — is cut off too, with a 408. A blocked read cannot be interrupted from application code, which is why the stall timeout lives in Tomcat and the deadline sits in the metered input stream around it. Both paths release the worker thread, the upload permit and the partial file.

The tests pin the behaviour: with one slot, a first upload is parked mid-body, a second attempt gets 503 with `Retry-After: 5` and the "Too many uploads" problem detail, the first then finishes with 201, and the next upload is accepted once the slot is free. In `UploadTimeoutTest` (limits shortened to milliseconds), a trickling client gets 408 at the deadline, a silent client is ended at the stall timeout, and in both cases the `.part` file is deleted and the next upload is accepted immediately.

The trade-off table, stated plainly so you can pick deliberately:

| | WebFlux (`Flux<PartEvent>`) | Servlet (`request.getInputStream()`) |
|---|---|---|
| Whole file in memory | Never | Never |
| Backpressure | Built in, demand-driven end to end | Implicit through TCP + bounded threads/permits; the policy is yours |
| Threads per upload | None parked while waiting on I/O | One container worker thread, held for the transfer |
| Concurrency ceiling | Connections | Thread pool size and upload permits |
| Cost of a slow client | Cheap | A held thread, until the stall timeout / upload deadline |
| Cost of slow storage | Async write; no thread parked | A held thread; the TCP window throttles the sender while it waits |
| Wire format for `multipart/form-data` | Parsed by `PartEvent` | You parse the framing yourself (small here) |
| Migration cost from a blocking app | High | Zero — once the upload path is routed around `DispatcherServlet` |

Neither column is strictly better. For an upload service that is mostly uploads, WebFlux's backpressure and thread economy win. For an upload endpoint bolted onto an otherwise blocking application, holding a bounded number of threads is a perfectly good engineering answer, and shipping it this quarter beats rewriting the application. (Virtual threads change the price of a parked thread, but not the need for a policy about how many uploads you are willing to let in.)

---

## Limits and Knobs

The servlet stack has more knobs that look relevant than WebFlux does, and most of them are not:

| Setting | What it really controls | Applies to `POST /api/upload`? |
|---|---|---|
| `upload.max-bytes` | Our own ceiling for the file part, enforced as bytes flow past (default 5GB) | **Yes** — the 413 with a useful detail |
| `upload.max-metadata-bytes` | Largest `metadata` part accepted (default 64KB) | **Yes** — 413 before the file is read |
| `upload.max-parts` | Maximum multipart parts in a request (default 8); only `metadata` and `file` are accepted | **Yes** — 400 above the cap or on an unexpected part |
| `upload.read-buffer-size` | Read/write chunk size (default 64KB, validated ≤ 16MB) | **Yes** — memory per in-flight upload is ~2× this |
| `upload.max-concurrent-uploads` | Upload slots before rejecting with 503 + `Retry-After` (default 8) | **Yes** |
| `upload.max-duration` | Wall-clock deadline for a whole upload (default 2h), checked between reads | **Yes** — 408 when exceeded |
| `upload.read-stall-timeout` | Tomcat read timeout while a request body is uploading (default 30s) | **Yes** — aborts a read that receives no bytes and frees its thread |
| `spring.servlet.multipart.max-file-size` / `max-request-size` | Spring MVC multipart limits (Boot defaults: 1MB / 10MB) | **No** — only endpoints where the resolver parses |
| `spring.servlet.multipart.file-size-threshold` | Memory held per part before spooling (default 0 = spool at once) | **No** — only the legacy endpoints |
| `server.tomcat.threads.max`, `threads.max-queue-capacity`, `accept-count`, `max-connections` | Worker threads, executor queue depth, connection limits and OS backlog | Bounds the whole server; upload permits are the tighter gate |
| `server.tomcat.max-swallow-size` | Unread body Tomcat drains after an early error response (default 2MB) | Decides whether a client sees a 413 cleanly or a closed connection |

The whole request body — preamble, headers, metadata and file together — is capped at `max-bytes + max-metadata-bytes + 64KB`, so no combination of individually valid parts can keep a thread reading forever; a request with an unexpected part is rejected before that part's body is read.

A few limit lessons from the servlet side:

- **`Content-Length` is not a limit you can trust.** It is optional (`Transfer-Encoding: chunked` is what the tests send) and trivial to lie about. The server never uses it to enforce size; the count of bytes actually read is the authority, and a request without a length header streams just fine.
- **`spring.servlet.multipart.*` still exists in Boot 4, with the same defaults.** It applies only when the container parses a multipart request — which the streaming endpoint never asks it to do. Raising `max-file-size` does nothing for `POST /api/upload`; it only buys more spooling for the legacy `MultipartFile` endpoints.
- **Early rejection has a container knob.** When the size ceiling trips, we stop reading and answer. Tomcat drains at most `max-swallow-size` (2MB by default) of the unread remainder so the error response can still be delivered; an upload with more than that still in flight may see the connection close before the 413 body arrives. That is the same honest trade-off as Part 1, with a concrete boundary you can tune.
- **`accept-count` is not the request queue.** Tomcat's NIO connector keeps accepting connections up to `max-connections` and queues their requests in its executor, whose queue is unbounded by default; `accept-count` only bounds the OS listen backlog once `max-connections` is reached. Set `server.tomcat.threads.max-queue-capacity` (64 here) if you want a hard bound on queued work, and remember a single read timeout is per read, not per upload: pair it with the wall-clock `upload.max-duration`.

Container-level per-part limits (`max-part-count`, `max-part-header-size`) likewise only apply when Tomcat parses the multipart body itself — the legacy path. The streaming parser carries its own bounds (boundary ≤ 70 characters, header line ≤ 8KB, headers ≤ 16KB, preamble ≤ 8KB, metadata ≤ 64KB, parts ≤ 8).

---

## Does It Actually Stream? Measuring Instead of Asserting

The same two adversarial proofs as Part 1, plus the servlet-specific ones.

**Bytes hit the disk before the upload finishes.** `WritesWhileUploadingTest` sends the metadata and 512KB of a 4MB upload over a raw socket, then stops and waits until a non-empty `.part` file appears in storage before sending the rest. A buffering implementation cannot pass: it would never write anything before the body completed, and the client would wait forever. The servlet path passes, and the final digest matches the 4MB payload.

**A file several times larger than the heap.** `LargeUploadMemoryIT` spawns the packaged jar as a separate process with `-Xmx256m`, generates the payload on the fly so nothing giant sits on disk or in the test heap, and uploads it:

| Endpoint | Payload at a 256MB heap | Result |
|---|---|---|
| `POST /api/upload` (streaming servlet) | 512MB | **201**, digest matches, process alive |
| `POST /api/legacy/multipart-file` (`MultipartFile`, 1GB in-memory threshold) | 512MB | **OutOfMemoryError**, process exits |

Same bytes, same heap, only the endpoint changes. The legacy row is the proof of the `file-size-threshold` failure mode from earlier: a threshold above the file size holds the part in the heap, and the JVM does not survive it.

**The resolver bypass, the cleanup, the request bounds and the thread cap** are pinned by `ResolverBypassTest` (4MB upload through a 1KB Spring multipart limit, resolver called zero times, nothing spooled), `ClientDisconnectTest` (reset mid-upload leaves no file), `ConcurrencyGateTest` (503 while the only slot is held, then accepted once it is free), `UploadTimeoutTest` (408 at `upload.max-duration` for a trickling client; the stall timeout ends a silent one; both free the slot), the limit tests (unexpected part → 400 with rollback; 9th part → 400; padded metadata plus file over the total ceiling → 413) and `StorageFailureTest` (500 without the server path), as described above.

**The parser** is unit-tested separately: boundary markers split across read sizes of 1–16, 31, 64, 257, 1024 and 8192 bytes (with parser buffers as small as 7 bytes), boundary-like lines without a CRLF/`--` suffix treated as content, content with every byte value, content ending in CRLF, empty files, preambles (including an oversized one), missing closing boundaries and malformed framing.

### Throughput notes

Measured on the machine used for Part 1 (Windows 11, JDK 25, loopback), uploading to `POST /api/upload` through a 256MB heap with curl:

| Payload | Wall time | Server-reported | Throughput |
|---|---|---|---|
| 128MB | ~3.0s | 2.9s | ~45MB/s |
| 512MB | ~19.4s | 18.6s | ~28MB/s |

The digest is computed during the same single pass, so it costs nothing extra. For scale, Part 1's WebFlux endpoint did the same 512MB upload in ~14.5s on the same machine — the servlet version pays for blocking reads and writes plus an extra copy through the parser, but both are bound by disk and hashing rather than by the streaming design, and both keep memory flat.

One measurement worth repeating, because it is a trap for anyone benchmarking their own upload endpoint: the first version of the proof test used `java.net.http.HttpClient`'s chunked `InputStream` body publisher and took **124s** for 512MB. `curl` against the same server took **19s**. The difference was the test client, not the server; the proof now streams the generated payload over a raw socket. Measure the server, not the client's body publisher.

---

## What's Next

Next comes the paid follow-up: the pipeline those uploads feed into, built on the same single-read discipline.

- **Storage**: streaming the same bytes to S3 via multipart upload, still without buffering — using `AsyncRequestBody.fromPublisher()` rather than dropping back to an `InputStream` bridge
- **Type detection**: reading ~500 bytes instead of the whole file to decide whether you accept it at all, and why running Apache Tika as an embedded library is a liability against hostile input (and how `tika-server` fixes it)
- **Antivirus**: bounding ClamAV scans so a 100GB upload can't choke the scanner, and what to do about the files that are too big to scan in full
- **Fan-out**: feeding storage, type detection and scanning from one read of the request
- **Quarkus**: the same pipeline on a different runtime

The Part 2 code stands on its own in the meantime: `servlet/` in the companion repository, with the same `metadata`-then-`file` request shape as Part 1's `webflux/` module.

---

## Conclusion

The constraints were never about WebFlux. They are about the upload itself, and the servlet stack can meet every one of them:

- **A bounded buffer, not the file.** One fixed read buffer in the parser and one in storage, never the upload.
- **Your own size ceiling, enforced mid-stream.** Checked before the offending chunk is written, with a useful problem detail — not left to a framework setting that may not even apply.
- **Cleanup that survives a dead client.** A `.part` file deleted on every failure path, including a connection reset, and a final object that only appears by atomic rename.
- **Backpressure you build yourself.** One worker thread per blocking transfer; a bounded pool, an explicit reject-with-503 policy, and stall and deadline timeouts in place of the reactive demand signal.

There are two real costs compared with Part 1: a blocking upload holds a thread for its whole duration (so bound the threads and decide the queue policy), and keeping `multipart/form-data` means parsing the framing yourself (keep the accepted shape small, or switch the client to a raw body). Neither is a reason to rewrite your application. For the many teams on Spring MVC with blocking JPA and JDBC, the servlet version is the practical answer — the same guarantees, on the stack you already have.

The full source code for both parts, including the tests that pin every claim in this post, is on GitHub: **[denis111/spring-boot-large-file-upload](https://github.com/denis111/spring-boot-large-file-upload)**

---

*Found this useful? [Part 1](https://foojay.io/today/streaming-large-file-uploads/) covers the WebFlux side (`Flux<PartEvent>`), and the paid Part 3 picks up the stream with S3 multipart upload, tika-server, bounded antivirus scanning and the Quarkus implementation.*
