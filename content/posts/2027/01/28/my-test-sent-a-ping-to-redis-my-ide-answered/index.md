---
title: "My test sent a PING to Redis. My IDE answered."
date: "2027-01-28"
description: "On a Mac, a Testcontainers test can reach your IDE instead of the container. Why it happens, how to see it in ten seconds, and how to protect your tests."
authors:
  - "mohamed-ibrahim-ali"
image: "cover.jpg"
categories:
  - "Testcontainers"
  - "Testing"
  - "Debugging"
  - "IntelliJ IDEA"
related_posts:
  - "flaky-tests-a-journey-to-beat-them-all"
  - "testing-kafka-consumer-recovery-contracts-with-testcontainers-and-junit"
  - "faster-integration-tests-with-reusable-testcontainers"
---

My integration test sent a `PING` to Redis. Redis should say `+PONG`. The answer was:

```
HTTP/1.0 400 Bad Request
```

Redis doesn't speak HTTP. So who answered?

## A test that fails once and never again

I was running the same integration tests again and again on my Mac, to compare two container runtimes. Almost every run
was green. Then, in one run, Redis gave an answer that didn't look like Redis at all, and PostgreSQL said nothing for 50
seconds, until the test failed with "connection failed".

You know what we usually do now. We run it again, it's green, and we call it a flaky test. This time I took the port
number from the log and looked who was really listening there:

```bash
lsof -nP -iTCP:63139 -sTCP:LISTEN
```

It wasn't Docker. It was IntelliJ. In a later run I also caught the full answer, the `400 Bad Request` from above.

## Two programs, one port number

{{< gallery cols="1" >}}
two-programs-one-port.png | Two programs listening on the same port | My test connects to localhost:63139. The IDE listens on 127.0.0.1:63139 and gets the request. The Redis container is published on the same port for every address and hears nothing.
{{< /gallery >}}

When you start a container for a test, Docker Desktop gives it a random free port on your Mac. IntelliJ also listens on
many ports for its own work. On my Mac there were more than 20, in the same range of numbers.

You would expect an error when both get the same number. But they don't ask for exactly the same thing. IntelliJ listens
on one address, `127.0.0.1`. Docker Desktop listens on every address. My Mac accepted both, and connected my test to the
more exact one: IntelliJ.

So the container was healthy, the test was correct, and they never talked to each other.

This isn't special to IntelliJ. Any program that listens on `127.0.0.1` can do it.

## See it in ten seconds

You need a Mac with Docker Desktop, but no Java and no IDE. A small Python server takes port 55123 on `127.0.0.1`, and
then Docker starts nginx on the same port:

```bash
python3 -m http.server 55123 --bind 127.0.0.1 --directory "$(mktemp -d)" >/dev/null 2>&1 &
server=$!
sleep 1
container=$(docker run -d --rm -p 55123:80 nginx:alpine)
sleep 2
curl -sI http://127.0.0.1:55123 | grep -i server
docker stop "$container"; kill "$server"
```

Docker gives no error, and Python answers:

```
Server: SimpleHTTP/0.6 Python/3.14.4
```

I saw this with Docker Desktop 4.100.0 and 4.103.0, and reported it as
[issue 963 in docker/desktop-feedback](https://github.com/docker/desktop-feedback/issues/963).

What about the other systems?

- **Linux:** you shouldn't see it. When a program already listens on `127.0.0.1`, Linux refuses the same port for every
  address with "Address already in use".
- **Windows:** it can depend on how each program asks for the port. I haven't tested it, so please tell me what you see.

## Why the error message doesn't help

The IDE waits for an HTTP request. What you see depends on who speaks first:

- **Redis:** the client speaks first, and gets an HTTP error back.
- **PostgreSQL:** the client asks if they can encrypt, and nobody answers.
- **MySQL:** here the server speaks first. The client waits for the server, and the IDE waits for the client. Without a
  time limit, that can take forever.

None of these messages says "you are talking to your IDE".

## Say hello first, test later

The fix is simple. After a container has started, say a short hello and check the answer. When something else answers,
stop the container and start it again. A new start gets a new port.

{{< gallery cols="1" >}}
say-hello-first.png | Say hello first, then run the tests | Start the container, say hello and check the answer. If the right service answers, run the tests. If not, start the container again on another port, three times at most.
{{< /gallery >}}

For Redis, a few lines of plain Java are enough:

```java
static boolean isRedis(String host, int port) throws IOException {
    try (Socket socket = new Socket()) {
        socket.connect(new InetSocketAddress(host, port), 2_000);
        socket.setSoTimeout(2_000);
        socket.getOutputStream().write("PING\r\n".getBytes(US_ASCII));
        var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), US_ASCII));
        String answer = String.valueOf(reader.readLine());
        // A Redis that needs a password answers "-NOAUTH Authentication required."
        return answer.equals("+PONG") || answer.startsWith("-NOAUTH");
    }
}
```

An HTTP server answers something like `HTTP/1.0 400 Bad Request`, so this returns `false`. The time limit matters as well:
without it, a program that says nothing would block your test. In that case the method throws a `SocketTimeoutException`,
which also means "this is not my Redis".

One limit: this recognises the service, not the exact container. Another Redis on the same port would answer `+PONG` as
well. That is much less likely, because a Redis on your Mac normally listens on its own port 6379, and Docker Desktop
takes the random ports from 49152 up.

Every service has its own hello:

| Service | The test says | The right answer |
|---|---|---|
| Redis, Valkey | `PING` | `+PONG`, or `-NOAUTH` with a password |
| PostgreSQL | "Can we encrypt?" | `S` or `N` |
| Kafka | "What can you do?" | the number of my request |
| Artemis | `AMQP` | `AMQP` |
| MySQL | nothing, the server speaks first | its greeting |
| WireMock, an AWS emulator | a request to the health endpoint | status 200 |

Two things I learned on the way:

- **Look at the address the test uses.** The log line "ready to accept connections" comes from inside the container. It
  says nothing about who answers on your Mac.
- **Only repeat what a new port can fix.** If every failed start is repeated, a container that can never start costs you
  three times the waiting time.

## Does it really work?

A problem that happens once in many runs is hard to test. So I wrote one small Java file,
[BusyPorts.java](https://github.com/mibrahim-iti/test-support-lib/blob/main/load-test/BusyPorts.java). It behaves like
an IDE with very many open ports: it listens on `127.0.0.1`, waits for a request and answers with an HTTP error. It only
listens on your own computer.

```bash
curl -O https://raw.githubusercontent.com/mibrahim-iti/test-support-lib/main/load-test/BusyPorts.java
java BusyPorts.java 2500
```

With 2,500 ports, the problem happened in almost every run. Start your own Testcontainers tests next to it, and the
program tells you each time a test reaches it:

```
1. A client reached port 63139 instead of a container
```

With the check, all my tests stayed green. In one run, MySQL met the wrong program twice in a row, and the third start
worked.

If you want to try it yourself, all steps are on one page, also how to find the program on Linux and Windows:
[Does your test talk to your IDE?](https://github.com/mibrahim-iti/test-support-lib/blob/main/docs/port-test.md)

## What you can do today

- If a test on your Mac sometimes fails with a strange connection error, take the port from the log and run the `lsof`
  command. If you see `idea` or another program that isn't Docker, you have found it.
- Add a hello to the containers your tests use most.
- If you can reproduce it, a thumbs up or your version number on
  [the Docker issue](https://github.com/docker/desktop-feedback/issues/963) helps.

If you don't want to write this yourself, I've built the check into
[test-support-lib](https://github.com/mibrahim-iti/test-support-lib), my open-source library for Java integration tests.
One annotation starts the container, says hello and connects your test, with or without Spring Boot. Give it a try, and
if something doesn't work or is missing, please open an issue. I'm happy about every bit of feedback.

How many of your flaky tests did you ever really explain?
