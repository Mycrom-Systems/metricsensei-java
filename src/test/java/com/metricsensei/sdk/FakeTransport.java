package com.metricsensei.sdk;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A fake transport for the tests: answers from a queue of prepared answers (200 {} once it is empty). */
final class FakeTransport implements Transport {
    /** One request as it was sent. */
    record Sent(String method, String url, String path, Map<String, String> query, Map<String, String> headers,
            String body) {}

    private record Prepared(int status, Object body, Map<String, String> headers) {}

    final List<Sent> sent = new ArrayList<>();
    final List<Duration> waits = new ArrayList<>();
    Runnable onWait;
    private final Deque<Prepared> queue = new ArrayDeque<>();
    private static final Prepared NO_ANSWER = new Prepared(-1, null, Map.of());

    /** Queues one answer. */
    void reply(int status, Object body) {
        reply(status, body, Map.of());
    }

    /** Queues one answer with headers. */
    void reply(int status, Object body, Map<String, String> headers) {
        queue.add(new Prepared(status, body, headers));
    }

    /** Queues a request that gets no answer. */
    void fail() {
        queue.add(NO_ANSWER);
    }

    @Override
    public Answer send(String method, String url, Map<String, String> headers, byte[] body, Duration timeout)
            throws IOException {
        URI uri = URI.create(url);
        Map<String, String> query = new LinkedHashMap<>();
        if (uri.getRawQuery() != null) {
            for (String item : uri.getRawQuery().split("&")) {
                int eq = item.indexOf('=');
                query.put(URLDecoder.decode(item.substring(0, eq).replace("+", "%2B"), StandardCharsets.UTF_8),
                        URLDecoder.decode(item.substring(eq + 1).replace("+", "%2B"), StandardCharsets.UTF_8));
            }
        }
        Map<String, String> lower = new LinkedHashMap<>();
        headers.forEach((k, v) -> lower.put(k.toLowerCase(Locale.ROOT), v));
        sent.add(new Sent(method, url, uri.getScheme() + "://" + uri.getRawAuthority() + uri.getRawPath(), query,
                lower, body == null ? null : new String(body, StandardCharsets.UTF_8)));
        Prepared next = queue.isEmpty() ? new Prepared(200, Map.of(), Map.of()) : queue.poll();
        if (next == NO_ANSWER) {
            throw new IOException("connection reset");
        }
        byte[] payload = next.body() == null || next.status() == 204 ? new byte[0]
                : Json.write(next.body()).getBytes(StandardCharsets.UTF_8);
        return new Answer(next.status(), next.headers(), payload);
    }

    /** Options on this fake, with waits noted instead of waited. */
    ClientOptions.Builder options() {
        return ClientOptions.builder().transport(this).sleeper(d -> {
            waits.add(d);
            if (onWait != null) {
                onWait.run();
            }
        });
    }
}
