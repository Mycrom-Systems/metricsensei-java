package com.metricsensei.sdk;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * A fixed token (a short-lived msst_ token or an OAuth access token you got yourself), or a function that returns
 * a fresh one for each request. Sent as {@code Authorization: Bearer}.
 */
public final class BearerAuth implements Credentials {
    private final Supplier<String> source;

    /** Signs in with a fixed token. */
    public BearerAuth(String token) {
        Objects.requireNonNull(token, "token");
        this.source = () -> token;
    }

    /** Signs in with a function that returns the token to send now. */
    public BearerAuth(Supplier<String> source) {
        this.source = Objects.requireNonNull(source, "source");
    }

    /** The token to send now. */
    public String token() {
        return source.get();
    }

    /** Never shows the token. */
    @Override
    public String toString() {
        return "BearerAuth(...)";
    }
}
