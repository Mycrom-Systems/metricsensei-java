package com.metricsensei.sdk;

/**
 * Options for one call. {@code idempotencyKey}: the key a create or a send carries on every try (a new one is made
 * when you give none), so the API does it once even when the answer is lost and the call is tried again.
 */
public record RequestOptions(String idempotencyKey) {
    /** No options. */
    public static final RequestOptions NONE = new RequestOptions(null);

    /** Options naming the idempotency key. */
    public static RequestOptions idempotencyKey(String key) {
        return new RequestOptions(key);
    }
}
