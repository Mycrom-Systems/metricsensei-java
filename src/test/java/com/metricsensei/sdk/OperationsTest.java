package com.metricsensei.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * Every generated method, called once: it must send its operation's method, address and arguments.
 * operations.json (written by the generator) lists each operation of both APIs with a made-up value for every
 * argument.
 */
class OperationsTest {
    @SuppressWarnings("unchecked")
    static Map<String, List<Map<String, Object>>> operations() throws IOException {
        try (InputStream in = OperationsTest.class.getResourceAsStream("/operations.json")) {
            return (Map<String, List<Map<String, Object>>>) Json.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    static BaseClient clientFor(String api, FakeTransport fake) {
        ClientOptions options = fake.options().token("msst_test").client("acme").build();
        return api.equals("admin") ? new AdminClient(options) : new GatewayClient(options);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> paramsOf(Map<String, Object> entry, String skip) {
        Map<String, Object> params = new LinkedHashMap<>();
        for (Object item : (List<Object>) entry.get("args")) {
            Map<String, Object> arg = (Map<String, Object>) item;
            if (!arg.get("wire").equals(skip)) {
                params.put((String) arg.get("key"), arg.get("sample"));
            }
        }
        return params;
    }

    static Object invoke(BaseClient client, String name, Map<String, Object> params) throws Exception {
        Method method = client.getClass().getMethod(name, Map.class);
        try {
            return method.invoke(client, params);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw (Exception) e.getCause();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyMethodSendsItsOperation() throws Exception {
        for (Map.Entry<String, List<Map<String, Object>>> api : operations().entrySet()) {
            for (Map<String, Object> e : api.getValue()) {
                String name = (String) e.get("name");
                FakeTransport fake = new FakeTransport();
                if (Boolean.TRUE.equals(e.get("noContent"))) {
                    fake.reply(204, null);
                }
                BaseClient client = clientFor(api.getKey(), fake);
                invoke(client, name, paramsOf(e, ""));
                assertEquals(1, fake.sent.size(), name);
                FakeTransport.Sent sent = fake.sent.get(0);
                Object body = sent.body() == null ? null : Json.parse(sent.body());
                List<Map<String, Object>> args = new ArrayList<>();
                for (Object a : (List<Object>) e.get("args")) {
                    args.add((Map<String, Object>) a);
                }
                if (e.get("tool") != null) {
                    Map<String, Object> want = new LinkedHashMap<>();
                    args.forEach(a -> want.put((String) a.get("wire"), a.get("sample")));
                    assertEquals("POST", sent.method(), name);
                    assertEquals(client.baseUrl() + "/tools/" + e.get("tool"), sent.path(), name);
                    assertEquals(want, body, name);
                    continue;
                }
                String path = (String) e.get("path");
                Map<String, String> query = new LinkedHashMap<>();
                Map<String, Object> fields = new LinkedHashMap<>();
                Object whole = null;
                Object extra = null;
                boolean hasWhole = false;
                for (Map<String, Object> arg : args) {
                    String wire = (String) arg.get("wire");
                    Object sample = arg.get("sample");
                    switch ((String) arg.get("where")) {
                        case "path" -> path = path.replace("{" + wire + "}", BaseClient.text(sample));
                        case "query" -> query.put(wire, BaseClient.text(sample));
                        case "header" -> assertEquals(BaseClient.text(sample),
                                sent.headers().get(wire.toLowerCase(Locale.ROOT)), name + " header");
                        case "body" -> fields.put(wire, sample);
                        case "body_whole" -> {
                            whole = sample;
                            hasWhole = true;
                        }
                        case "body_extra" -> extra = sample;
                        default -> throw new AssertionError(arg);
                    }
                }
                assertEquals(e.get("method"), sent.method(), name);
                assertEquals(client.baseUrl() + path, sent.path(), name);
                assertEquals(query, sent.query(), name + " query");
                if (hasWhole) {
                    assertEquals(whole, body, name + " body");
                } else if (extra != null || !fields.isEmpty()) {
                    Map<String, Object> want = new LinkedHashMap<>();
                    if (extra instanceof Map<?, ?> m) {
                        m.forEach((k, v) -> want.put((String) k, v));
                    }
                    want.putAll(fields);
                    assertEquals(want, body, name + " body " + sent.body());
                } else {
                    assertNull(sent.body(), name + " unexpected body");
                }
                assertEquals(Boolean.TRUE.equals(e.get("takesKey")), sent.headers().containsKey("idempotency-key"),
                        name + " idempotency key");
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyListHasAnIteratorThatFollowsTheCursor() throws Exception {
        for (Map.Entry<String, List<Map<String, Object>>> api : operations().entrySet()) {
            for (Map<String, Object> e : api.getValue()) {
                String iterator = (String) e.get("iterator");
                if (iterator == null) {
                    continue;
                }
                String key = e.get("listKey") instanceof String k && !k.isEmpty() ? k : "items";
                FakeTransport fake = new FakeTransport();
                Map<String, Object> first = new LinkedHashMap<>();
                first.put(key, List.of(1, 2));
                first.put("next_cursor", "next-page");
                first.put("has_more", true);
                Map<String, Object> second = new LinkedHashMap<>();
                second.put(key, List.of(3));
                second.put("next_cursor", null);
                second.put("has_more", false);
                fake.reply(200, first);
                fake.reply(200, second);
                Iterable<Object> items = (Iterable<Object>) invoke(clientFor(api.getKey(), fake), iterator, paramsOf(e, "cursor"));
                List<Object> found = new ArrayList<>();
                items.forEach(found::add);
                assertEquals(List.of(1L, 2L, 3L), found, iterator);
                assertEquals(2, fake.sent.size(), iterator);
                Object cursor = e.get("tool") != null
                        ? ((Map<String, Object>) Json.parse(fake.sent.get(1).body())).get("cursor")
                        : fake.sent.get(1).query().get("cursor");
                assertEquals("next-page", cursor, iterator + " cursor");
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void noMethodIsMissingFromTheList() throws Exception {
        for (Map.Entry<String, List<Map<String, Object>>> api : operations().entrySet()) {
            TreeSet<String> known = new TreeSet<>();
            for (Map<String, Object> e : api.getValue()) {
                known.add((String) e.get("name"));
                if (e.get("iterator") != null) {
                    known.add((String) e.get("iterator"));
                }
            }
            TreeSet<String> have = new TreeSet<>();
            Class<?> cls = clientFor(api.getKey(), new FakeTransport()).getClass();
            for (Method m : cls.getDeclaredMethods()) {
                if (Modifier.isPublic(m.getModifiers()) && !m.getName().equals("callTool") && !m.getName().equals("forClient")) {
                    have.add(m.getName());
                }
            }
            assertEquals(known, have, api.getKey());
        }
    }

    @Test
    void waitForJobPollsTheStatusAddress() {
        FakeTransport fake = new FakeTransport();
        fake.reply(200, Map.of("job", Map.of("id", "j1", "status", "running", "status_url",
                "https://api.metricsensei.com/jobs/j1", "result_url", "/jobs/j1/result")));
        fake.reply(200, Map.of("job", Map.of("status", "done")));
        fake.reply(200, Map.of("rows", List.of(1)));
        BaseClient client = clientFor("admin", fake);
        Response started = client.call(Operation.of("POST", "/start"), Map.of(), RequestOptions.NONE);
        Map<String, Object> job = client.waitForJob(started);
        assertEquals("done", job.get("status"));
        assertEquals("{\"rows\":[1]}", client.jobResult(job).text());
        assertEquals(List.of(Duration.ofSeconds(2)), fake.waits);
        assertThrows(IllegalArgumentException.class, () -> client.getUrl("https://elsewhere.example.com/x"),
                "the token was sent to another host");
    }

    @Test
    void aFailedJobThrowsWithItsJob() {
        FakeTransport fake = new FakeTransport();
        BaseClient client = clientFor("admin", fake);
        Map<String, Object> answer = Map.of("job", Map.of("id", "j2", "status", "failed", "status_url", "/jobs/j2"));
        JobFailedError error = assertThrows(JobFailedError.class, () -> client.waitForJob(answer));
        assertEquals("j2", error.job().get("id"));
    }

    @Test
    void retriesAfterNoAnswerThenGivesUp() {
        FakeTransport fake = new FakeTransport();
        fake.fail();
        fake.fail();
        fake.fail();
        BaseClient client = clientFor("admin", fake);
        assertThrows(ConnectionError.class, () -> client.call(Operation.of("GET", "/x"), Map.of(), RequestOptions.NONE));
        assertEquals(3, fake.sent.size());
        assertEquals(2, fake.waits.size());
    }

    /** A PATCH may add to what is there: without an Idempotency-Key it is sent again only after a 429. */
    @Test
    void aPatchWithoutAKeyIsSentAgainOnlyAfterARateLimit() {
        FakeTransport fake = new FakeTransport();
        BaseClient client = clientFor("admin", fake);
        Operation patch = Operation.of("PATCH", "/me/profile");
        Map<String, Object> busy = Map.of("error", Map.of("code", "unavailable", "message", "x", "retryable", true));
        fake.reply(503, busy, Map.of());
        assertThrows(ApiError.class, () -> client.call(patch, Map.of(), RequestOptions.NONE));
        assertEquals(1, fake.sent.size());
        fake.fail();
        assertThrows(ConnectionError.class, () -> client.call(patch, Map.of(), RequestOptions.NONE));
        assertEquals(2, fake.sent.size());
        fake.reply(429, Map.of("error", Map.of("code", "rate_limited", "message", "x", "retryable", true)), Map.of());
        client.call(patch, Map.of(), RequestOptions.NONE);
        assertEquals(4, fake.sent.size());
        fake.reply(503, busy, Map.of());
        client.call(Operation.of("PATCH", "/me/profile", "key"), Map.of(), RequestOptions.NONE);
        assertEquals(6, fake.sent.size());
    }

    @Test
    void aCreateKeepsOneIdempotencyKeyOnEveryTry() {
        FakeTransport fake = new FakeTransport();
        fake.reply(503, Map.of("error", Map.of("code", "unavailable", "message", "x", "retryable", true)),
                Map.of("retry-after", "1"));
        GatewayClient client = (GatewayClient) clientFor("gateway", fake);
        client.callTool("search_tools", Map.of("query", "ads"), RequestOptions.idempotencyKey("mine"));
        assertEquals("mine", fake.sent.get(0).headers().get("idempotency-key"));
        assertEquals("mine", fake.sent.get(1).headers().get("idempotency-key"));
        assertEquals(List.of(Duration.ofSeconds(1)), fake.waits);
    }

    @Test
    void jsonReadsAndWritesWhatTheApisSend() {
        Object parsed = Json.parse("{\"a\":[1,2.5,true,null,\"x\\n\\u00e9\"],\"b\":{}}");
        assertEquals("{\"a\":[1,2.5,true,null,\"x\\né\"],\"b\":{}}", Json.write(parsed));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\":}"));
        assertNotNull(Json.parse(" [ ] "));
    }
}
