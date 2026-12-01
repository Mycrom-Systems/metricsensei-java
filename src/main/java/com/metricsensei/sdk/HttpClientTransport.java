package com.metricsensei.sdk;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The default transport: the JDK's HttpClient, never following redirects. */
public final class HttpClientTransport implements Transport {
    private final HttpClient http;

    /** A transport with its own HttpClient. */
    public HttpClientTransport() {
        this(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10)).build());
    }

    /** A transport on your HttpClient (it should not follow redirects). */
    public HttpClientTransport(HttpClient http) {
        this.http = http;
    }

    /** {@inheritDoc} */
    @Override
    public Answer send(String method, String url, Map<String, String> headers, byte[] body, Duration timeout)
            throws IOException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(body));
        headers.forEach(request::header);
        try {
            HttpResponse<byte[]> answer = http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
            Map<String, String> found = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> entry : answer.headers().map().entrySet()) {
                found.put(entry.getKey().toLowerCase(Locale.ROOT), String.join(", ", entry.getValue()));
            }
            return new Answer(answer.statusCode(), found, answer.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
    }
}
