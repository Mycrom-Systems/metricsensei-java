package com.metricsensei.sdk;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * How a client is set up. Everything is optional; with no sign-in given, METRICSENSEI_KEY_ID and
 * METRICSENSEI_SECRET (or METRICSENSEI_TOKEN) are read from the environment.
 *
 * <pre>{@code
 * AdminClient admin = new AdminClient(ClientOptions.builder()
 *         .keyId(System.getenv("METRICSENSEI_KEY_ID"))
 *         .secret(System.getenv("METRICSENSEI_SECRET"))
 *         .build());
 * }</pre>
 */
public final class ClientOptions {
    /** Waits between tries; tests pass one that only notes the wait. */
    @FunctionalInterface
    public interface Sleeper {
        /** Waits {@code duration}. */
        void sleep(Duration duration) throws InterruptedException;
    }

    final String keyId;
    final String secret;
    final boolean signRequests;
    final String region;
    final String token;
    final Supplier<String> tokenSource;
    final Credentials credentials;
    final String client;
    final String baseUrl;
    final String version;
    final int maxRetries;
    final Duration timeout;
    final Transport transport;
    final String userAgent;
    final Sleeper sleeper;

    private ClientOptions(Builder b) {
        keyId = b.keyId;
        secret = b.secret;
        signRequests = b.signRequests;
        region = b.region;
        token = b.token;
        tokenSource = b.tokenSource;
        credentials = b.credentials;
        client = b.client;
        baseUrl = b.baseUrl;
        version = b.version;
        maxRetries = b.maxRetries;
        timeout = b.timeout;
        transport = b.transport;
        userAgent = b.userAgent;
        sleeper = b.sleeper;
    }

    /** A new builder. */
    public static Builder builder() {
        return new Builder();
    }

    /** Never shows a secret or a token. */
    @Override
    public String toString() {
        return "ClientOptions(...)";
    }

    /** Builds ClientOptions. */
    public static final class Builder {
        private String keyId;
        private String secret;
        private boolean signRequests;
        private String region = SigV4.REGION;
        private String token;
        private Supplier<String> tokenSource;
        private Credentials credentials;
        private String client;
        private String baseUrl;
        private String version;
        private int maxRetries = 2;
        private Duration timeout = Duration.ofSeconds(30);
        private Transport transport;
        private String userAgent;
        private Sleeper sleeper = d -> Thread.sleep(d.toMillis());

        private Builder() {}

        /** The API key's public ID (msk_u_... or msk_s_...). */
        public Builder keyId(String value) {
            keyId = value;
            return this;
        }

        /** The API key's secret (mss_...). It is swapped for a short-lived token that renews itself. */
        public Builder secret(String value) {
            secret = value;
            return this;
        }

        /** Sign every request with the key (Signature Version 4) instead of using tokens. */
        public Builder signRequests(boolean value) {
            signRequests = value;
            return this;
        }

        /** The region in signatures' scope; leave it as "metricsensei". */
        public Builder region(String value) {
            region = value;
            return this;
        }

        /** A fixed token (a short-lived msst_ token or an OAuth access token you got yourself). */
        public Builder token(String value) {
            token = value;
            return this;
        }

        /** A function that returns the token to send with each request. */
        public Builder token(Supplier<String> value) {
            tokenSource = value;
            return this;
        }

        /** Credentials shared with other clients (they then share one short-lived token). */
        public Builder credentials(Credentials value) {
            credentials = value;
            return this;
        }

        /** The client whose data the gateway reads (may be left out with a key limited to one client). */
        public Builder client(String value) {
            client = value;
            return this;
        }

        /** The API's address, if not production. */
        public Builder baseUrl(String value) {
            baseUrl = value;
            return this;
        }

        /** The API version to pin (default: the one this package was made for; "latest" follows the latest). */
        public Builder version(String value) {
            version = value;
            return this;
        }

        /** How many times a retryable failure is tried again (default 2). */
        public Builder maxRetries(int value) {
            maxRetries = Math.max(0, value);
            return this;
        }

        /** How long one try may take (default 30 seconds). */
        public Builder timeout(Duration value) {
            timeout = value;
            return this;
        }

        /** How requests are sent (default: the JDK's HttpClient). */
        public Builder transport(Transport value) {
            transport = value;
            return this;
        }

        /** Added to the User-Agent header. */
        public Builder userAgent(String value) {
            userAgent = value;
            return this;
        }

        /** How waits between tries are done (tests). */
        public Builder sleeper(Sleeper value) {
            sleeper = value;
            return this;
        }

        /** The options. */
        public ClientOptions build() {
            return new ClientOptions(this);
        }
    }
}
