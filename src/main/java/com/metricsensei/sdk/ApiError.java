package com.metricsensei.sdk;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * An error answer. Both APIs answer every failure with one object,
 * {@code {"error": {code, message, request_id, field, retryable, provider_status}}}; its fields are here, and
 * {@link #kind()} names the class (bad_request, authentication, payment_required, permission_denied, not_found,
 * conflict, rate_limit, server, other).
 *
 * <p>Codes worth knowing: 401 unauthorized (renewed once by itself), invalid_client (a key ID and secret that
 * don't match), key_suspended, key_expired, key_retired, bad_signature; 403 ip_not_allowed, signature_required.
 */
public class ApiError extends MetricSenseiException {
    private final int status;
    private final String code;
    private final String plainMessage;
    private final String requestId;
    private final String field;
    private final boolean retryable;
    private final Integer providerStatus;
    private final Object body;
    private final Map<String, String> headers;

    /** An error answer's parts. {@code headers} have lower-case names. */
    public ApiError(int status, String code, String message, String requestId, String field, boolean retryable,
            Integer providerStatus, Object body, Map<String, String> headers) {
        super(code + " (" + status + "): " + message);
        this.status = status;
        this.code = code;
        this.plainMessage = message;
        this.requestId = requestId;
        this.field = field;
        this.retryable = retryable;
        this.providerStatus = providerStatus;
        this.body = body;
        this.headers = headers == null ? Map.of() : headers;
    }

    /** Reads an error answer (both APIs' error object, or OAuth's own shape from the token address). */
    public static ApiError from(int status, Object body, Map<String, String> headers) {
        Map<?, ?> found = Map.of();
        if (body instanceof Map<?, ?> map) {
            Object error = map.get("error");
            if (error instanceof String text) {
                Object description = map.get("error_description");
                found = description == null ? Map.of("code", text) : Map.of("code", text, "message", description);
            } else if (error instanceof Map<?, ?> inner) {
                found = inner;
            }
        }
        String requestId = text(found.get("request_id"));
        if (requestId == null && headers != null) {
            requestId = headers.get("metric-sensei-request-id");
        }
        Object provider = found.get("provider_status");
        String message = text(found.get("message"));
        String code = text(found.get("code"));
        return new ApiError(status, code == null ? "http_error" : code,
                message == null ? "The API answered HTTP " + status + "." : message, requestId,
                text(found.get("field")), Boolean.TRUE.equals(found.get("retryable")),
                provider instanceof Number n ? n.intValue() : null, body, headers);
    }

    private static String text(Object value) {
        return value instanceof String s && !s.isEmpty() ? s : null;
    }

    /** The HTTP status. */
    public int status() {
        return status;
    }

    /** The error's code, such as {@code not_found} or {@code unauthorized}. */
    public String code() {
        return code;
    }

    /** The API's own message, without the code and status. */
    public String plainMessage() {
        return plainMessage;
    }

    /** The request's ID, worth quoting to support. */
    public String requestId() {
        return requestId;
    }

    /** The argument the error is about, when it is about one. */
    public String field() {
        return field;
    }

    /** Whether the API says another try may work. */
    public boolean retryable() {
        return retryable;
    }

    /** The status a provider (an ad network, a store ...) answered, when the error came from one. */
    public Integer providerStatus() {
        return providerStatus;
    }

    /** The parsed answer body. */
    public Object body() {
        return body;
    }

    /** The answer's headers, with lower-case names. */
    public Map<String, String> headers() {
        return headers;
    }

    /** The class of error, from its status. */
    public String kind() {
        if (status == 400) return "bad_request";
        if (status == 401) return "authentication";
        if (status == 402) return "payment_required";
        if (status == 403) return "permission_denied";
        if (status == 404) return "not_found";
        if (status == 409) return "conflict";
        if (status == 429) return "rate_limit";
        if (status >= 500) return "server";
        return "other";
    }

    /** How long Retry-After asks to wait, or null when it doesn't say. */
    public Duration retryAfter() {
        String value = headers.get("retry-after");
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Duration.ofMillis((long) (Double.parseDouble(value.trim()) * 1000));
        } catch (NumberFormatException notSeconds) {
            try {
                ZonedDateTime at = ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME);
                Duration left = Duration.between(ZonedDateTime.now(at.getZone()), at);
                return left.isNegative() ? Duration.ZERO : left;
            } catch (RuntimeException notADate) {
                return null;
            }
        }
    }
}
