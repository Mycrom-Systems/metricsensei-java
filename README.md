# Metric Sensei for Java

The official Java SDK for the two Metric Sensei APIs:

- the **Admin API** (`AdminClient`): clients, people, data sources, connections, tracking, billing views and
  the paid services' operations;
- the **API/MCP Gateway** (`GatewayClient`): a client's connected data, read through tools.

It is generated from the APIs' own contracts (Admin API 2026-12-28, gateway
2026-12-05), so every operation has a method named after it (`list_clients` is `listClients`),
and it pins those versions so an API change never surprises your code. No dependencies beyond the JDK. Java 17
or newer; every client is safe to share between threads.

## Install

The package is not on Maven Central yet, so build it into your local Maven repository first:

    git clone --branch v2026.1228.1 https://github.com/Mycrom-Systems/metricsensei-java
    cd metricsensei-java && mvn -DskipTests install

Then add it to your project:

```xml
<dependency>
  <groupId>com.metricsensei</groupId>
  <artifactId>metricsensei-sdk</artifactId>
  <version>2026.1228.1</version>
</dependency>
```

Gradle: `implementation("com.metricsensei:metricsensei-sdk:2026.1228.1")`, with `mavenLocal()` among your repositories.

## Five-minute quickstart

1. **Create a key.** Sign in to the admin page, open your account menu (your picture at the top right),
   choose **API Keys**, then **Create API key**. Copy its key ID (`msk_u_...`) and secret: the secret is shown only once.
   Keep both on a server, never in code you share.

2. **Make a call** (with the key in `METRICSENSEI_KEY_ID` and `METRICSENSEI_SECRET`, the builder finds it by
   itself).

   ```java
   import com.metricsensei.sdk.*;
   import java.util.Map;

   MetricSensei ms = new MetricSensei(ClientOptions.builder()
           .keyId(System.getenv("METRICSENSEI_KEY_ID"))
           .secret(System.getenv("METRICSENSEI_SECRET"))
           .build());
   System.out.println(ms.admin().getMyAccess().object()); // your clients, your role in each, the token you called with

   for (Object client : ms.admin().iterClients(Map.of("fields", "client,name"))) {
       System.out.println(client);
   }
   ```

3. **Read a client's data.** The Admin API sets things up; the gateway reads a client's data. The same key
   works on both: on the gateway, name the client.

   ```java
   MetricSensei acme = ms.forClient("acme");

   for (Object connection : acme.gateway().iterConnections()) { // what is connected
       System.out.println(connection);
   }
   Response found = acme.gateway().searchTools(Map.of("query", "search console top queries")); // which tools read it
   Response one = acme.gateway().describeTool(Map.of("name", "list_connections")); // what one takes
   Response answer = acme.gateway().callTool("list_connections", Map.of()); // run any tool by name
   ```

   Every method takes a `Map<String, ?>` keyed by the contract's own argument names (overloads without
   arguments and without options too) and answers a `Response` (`object()`, `json()`, `text()`, `status()`,
   `header()`). JSON is read as maps, lists, strings, `Long`, `Double`, `Boolean` and null.

## What the SDK does for you

- **Sign-in with a key.** `.keyId(...)` + `.secret(...)`: the SDK swaps the secret at `/oauth/token` (OAuth 2.0
  client credentials) for a token that lasts 15 to 60 minutes, keeps it in memory, renews it about a minute
  before it runs out and once more if the API says it is no longer valid, then tries the call again. The secret
  only ever goes to `/oauth/token`. Both clients of a `MetricSensei` share one token.
- **Signed requests.** `.signRequests(true)` signs every request instead (Signature Version 4, service and
  region `metricsensei`), so no reusable token travels at all. A key made before signing existed must be
  rotated once first.
- **Other ways in.** `.token(...)` takes a short-lived `msst_...` token or an OAuth access token
  (`.tokenSource(...)` a supplier of a fresh one for each call). A retired credential is answered
  `401 key_retired`. The gateway also gets `Metric-Sensei-Client` from `.client(...)` (a key limited to one
  client may leave it out).
- **Versions.** Each client sends `Metric-Sensei-Version` with the version this SDK was generated for.
  `.version("2026-12-28")` pins a version explicitly, `.version("latest")` follows the latest. Each
  API lists the versions it still serves at `/versions` (for example https://api.metricsensei.com/versions).
- **Errors.** Every failure is an `ApiError` with the API's own fields (`status()`, `code()`,
  `plainMessage()`, `requestId()`, `field()`, `retryable()`, `kind()`) or a `ConnectionError`, both unchecked
  `MetricSenseiException`s.

  ```java
  try {
      ms.admin().getClient(Map.of("client", "nope"));
  } catch (ApiError error) {
      System.out.println(error.code() + " " + error.plainMessage() + " " + error.requestId());
  }
  ```
- **Paging.** Every list takes `limit` and `cursor` and answers `next_cursor` and `has_more`. Each list
  also has an `iter...` method that walks all pages: `for (Object c : ms.admin().iterClients())`.
- **Safe retries.** Creates and sends carry an `Idempotency-Key` (yours with
  `RequestOptions.idempotencyKey("...")`, or a new one), the same on every try, so a retry is never done twice.
  Calls are tried again (twice by default, `.maxRetries(...)`) after an error marked retryable, a `429`
  (waiting for `Retry-After`) or a `502`/`503`/`504`.
- **Background work.** Operations that start work which finishes later answer a `job`. Wait for it:

  ```java
  Response started = ms.admin().runReport(Map.of("client", "acme", "report", "weekly"));
  Map<String, Object> job = ms.admin().waitForJob(started); // polls until done; throws JobFailedError
  Response result = ms.admin().jobResult(job);
  ```

## Other addresses

    new MetricSensei(ClientOptions.builder().keyId(keyId).secret(secret)
            .baseUrl("https://api.stage.metricsensei.com").build(),
        "https://gateway.api.stage.metricsensei.com");

## Tests

    mvn -B test

The tests use a fake transport; they never call the APIs.

## Without an SDK

Both APIs answer plain HTTPS, so anything that sends a request works. With curl (7.75 or later signs the
request itself, no token to keep):

```sh
curl -s https://api.metricsensei.com/me --aws-sigv4 "aws:amz:metricsensei:metricsensei" --user "$METRICSENSEI_KEY_ID:$METRICSENSEI_SECRET"
curl -s https://gateway.api.metricsensei.com/connections --aws-sigv4 "aws:amz:metricsensei:metricsensei" \
  --user "$METRICSENSEI_KEY_ID:$METRICSENSEI_SECRET" -H "Metric-Sensei-Client: acme"
```

Postman: import https://api.metricsensei.com/docs/postman.json (Admin API) and https://gateway.api.metricsensei.com/docs/postman.json
(gateway). Each collection signs in with your key by itself.

## Changes

[CHANGELOG.md](CHANGELOG.md) lists what changed in each API version, newest first. It is made from the same
change notes the APIs serve at `/versions`.

## Reference

Every operation, argument and answer: https://api.metricsensei.com/docs (Admin API) and https://gateway.api.metricsensei.com/docs (gateway).

The SDKs for Python, JavaScript and TypeScript, Go, PHP, Java and .NET are made by one generator from the same
contracts and published together, with the same version number, after each release of the APIs. This package
is generated; changes belong in the generator, not in these files.
