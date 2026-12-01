package com.metricsensei.sdk;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** A successful answer: its status, headers (lower-case names) and body. */
public final class Response {
    private final int status;
    private final Map<String, String> headers;
    private final byte[] body;

    /** An answer's parts. */
    public Response(int status, Map<String, String> headers, byte[] body) {
        this.status = status;
        this.headers = headers == null ? Map.of() : headers;
        this.body = body == null ? new byte[0] : body;
    }

    /** The HTTP status. */
    public int status() {
        return status;
    }

    /** The headers, with lower-case names. */
    public Map<String, String> headers() {
        return headers;
    }

    /** One header (any case), or null. */
    public String header(String name) {
        return headers.get(name.toLowerCase(java.util.Locale.ROOT));
    }

    /** The body as it came. */
    public byte[] body() {
        return body.clone();
    }

    /** The body as text. */
    public String text() {
        return new String(body, StandardCharsets.UTF_8);
    }

    /** The body as JSON: maps, lists, text, numbers, true/false and null (null for an empty body). */
    public Object json() {
        return body.length == 0 ? null : Json.parse(text());
    }

    /** The body as a JSON object (an empty one when it is something else). */
    @SuppressWarnings("unchecked")
    public Map<String, Object> object() {
        Object found = json();
        return found instanceof Map<?, ?> ? (Map<String, Object>) found : Map.of();
    }

    /** A list field of the body (an empty list when it isn't one). */
    @SuppressWarnings("unchecked")
    public List<Object> list(String field) {
        Object found = object().get(field);
        return found instanceof List<?> ? (List<Object>) found : List.of();
    }
}
