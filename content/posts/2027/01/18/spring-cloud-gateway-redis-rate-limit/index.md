---
title: "How a Spring Cloud Gateway upgrade gave one user two rate limits"
date: "2027-01-18"
description: "Request 21 hit the limit. Request 22 got through. A Java 17 test shows what changed in the Redis keys when we upgraded Spring Cloud Gateway."
authors:
  - "ken-ahrens"
image: "gateway.jpg"
categories:
  - "Spring"
  - "Testing"
canonical: "https://speedscale.com/blog/ai-agent-spring-boot-rate-limit/"
related_posts:
  - "jpa-stock-race-spring-tests"
  - "async-mdc-cleanup-test"
  - "when-http-200-lies"
  - "the-148-ms-was-waiting-not-work"
---

Our demo banking app gives a user 20 requests in a burst. What happens if the user spends all 20 looking at accounts, gets a 429 and clicks over to transactions?

The answer changed when we upgraded Spring Cloud Gateway from 4.1.5 to 4.2.7. Here are the last four calls from one run against each version. The number in parentheses comes from `X-RateLimit-Remaining`.

| Request | Gateway 4.1.5 | Gateway 4.2.7 |
| --- | --- | --- |
| 20. Accounts | 200 (0) | 200 (0) |
| 21. Accounts | 429 (0) | 429 (0) |
| **22. Transactions** | **429 (0)** | **200 (19)** |
| 23. Accounts | 429 (0) | 429 (0) |

Request 23 is the one I'd keep if you adapt this test. Our limiter adds 10 tokens a second. If we stopped at request 22, we'd have to ask how much time had passed. We went straight back to accounts and it was still out of tokens. We also checked the Redis clock before and after each run.

## The user ID stayed the same

We'd asked a coding agent to upgrade Spring Boot from 3.2.12 to 3.4.13. It upgraded Spring Cloud too. All seven tests on the new build passed.

Our [gateway configuration](https://github.com/speedscale/microsvc/blob/5b5980c439c85465da7a415a167b22d219df618e/backend/api-gateway/src/main/java/com/banking/apigateway/config/GatewayConfig.java#L34-L46) still used the same key resolver for both routes. It read the user ID from a header. A test that checked whether the resolver returned `100` both times would have passed.

Look at the call to `getKeys` in `RedisRateLimiter.isAllowed` in [4.1.5](https://github.com/spring-cloud/spring-cloud-gateway/blob/v4.1.5/spring-cloud-gateway-server/src/main/java/org/springframework/cloud/gateway/filter/ratelimit/RedisRateLimiter.java#L248) and [4.2.7](https://github.com/spring-cloud/spring-cloud-gateway/blob/v4.2.7/spring-cloud-gateway-server/src/main/java/org/springframework/cloud/gateway/filter/ratelimit/RedisRateLimiter.java#L249).

```diff
- List<String> keys = getKeys(id);
+ List<String> keys = getKeys(id, routeId);
```

Here's the token key we found in Redis on the old build for test user 100.

```text
request_rate_limiter.{100}.tokens
```

Here are the two we found on the new build.

```text
request_rate_limiter.{accounts-service.100}.tokens
request_rate_limiter.{transactions-service.100}.tokens
```

The user's first request to transactions spent the first token in a fresh bucket. That's where the 19 came from.

## Why we looked in Redis

We'd replayed 1,452 requests against both builds with the dependencies mocked. Every HTTP status matched between builds. Four differed from the original recording in the same way on both builds.

The clue was in the requests going out of the gateway. All 1,075 rate limit checks used different keys on the new build. The Redis mock had replies for the old keys. When the lookup failed, this gateway let the requests through and reported `-1` remaining. We needed a working Redis server to find out how many requests a user could actually make.

## Try the route switch in Java 17

We ran both builds locally. Each had an empty Redis server of its own. The banking services were HTTP stubs that returned 200 and counted calls. We used a fresh test user for every sequence. Each request costs one token.

If you have a gateway with the same settings, save this as `CheckQuota.java`. Set `TEST_TOKEN` to a valid local test token without the `Bearer` prefix. The client connects to loopback on port 8080 unless you set `PORT`. Change the two paths and authentication to match your test service. Both routes need to return 200 when allowed.

```java
import java.net.URI;
import java.net.http.*;
import java.time.Duration;

public class CheckQuota {
    public static void main(String[] args) throws Exception {
        var port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        var token = System.getenv("TEST_TOKEN");
        if (token == null || token.isBlank()) throw new IllegalArgumentException("Set TEST_TOKEN");
        var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        String first = "accounts", second = "transactions";
        if (args.length > 0 && args[0].equals("reverse")) {
            first = "transactions";
            second = "accounts";
        }

        boolean shared = false;
        for (int n = 1; n <= 23; n++) {
            var route = n == 22 ? second : first;
            var uri = URI.create("http://127.0.0.1:" + port + "/api/" + route);
            var request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(5))
                .header("Authorization", "Bearer " + token)
                .build();
            var response = client.send(request, HttpResponse.BodyHandlers.discarding());
            int status = response.statusCode();
            int left = Integer.parseInt(response.headers()
                .firstValue("X-RateLimit-Remaining").orElseThrow());
            System.out.printf("%d %s %d %d%n", n, route, status, left);
            if (n == 22) {
                shared = status == 429 && left == 0;
                if (!shared && !(status == 200 && left == 19)) {
                    throw new IllegalStateException("Unexpected response on request 22");
                }
            } else if (status != (n <= 20 ? 200 : 429) || left != Math.max(0, 20 - n)) {
                throw new IllegalStateException("Check the starting quota and refill timing");
            }
        }
        if (!shared) throw new AssertionError("Expected a shared quota on request 22");
    }
}
```

```sh
javac --release 17 CheckQuota.java
java CheckQuota
```

Give the test a fresh user's token and run `java CheckQuota reverse` to start on transactions. A starting balance or refill error invalidates the run. On request 22 we expect either 429 with zero left or 200 with 19 left. Any other pair invalidates the run too. For example, a 200 with `-1` left tells us to check Redis before drawing a conclusion about the quota.

The final assertion assumes you want one shared quota. If your contract gives each route its own allowance, check for 200 and 19 on the switch instead.

We ran three sequences in each direction on each build. All 23 requests in each sequence fit inside one Redis clock second. The old gateway blocked request 22 six times out of six. The new gateway let it through six times out of six and failed the shared quota assertion. The stub counted 20 calls per run before the upgrade and 21 after.

That's one extra call in our test. We didn't measure sustained throughput.

If your API promises “20 requests per user,” put a second route in the acceptance test. Once I use up my allowance on accounts, can I still get a list of my transactions?

*Adapted from [our original investigation at Speedscale](https://speedscale.com/blog/ai-agent-spring-boot-rate-limit/) with a new Java check.*
