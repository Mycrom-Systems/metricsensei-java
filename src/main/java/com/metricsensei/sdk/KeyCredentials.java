package com.metricsensei.sdk;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * A key ID and its secret, with the short-lived token they were last swapped for.
 *
 * <ul>
 *   <li>Short-lived tokens (the default): the secret is swapped at {@code POST /oauth/token} (OAuth 2.0 client
 *       credentials) for a token lasting 15 to 60 minutes, kept in memory, renewed about a minute before it runs
 *       out and once more if the API says it is no longer valid (code {@code unauthorized}). The secret itself only
 *       ever goes to /oauth/token.
 *   <li>Signed requests ({@code signRequests}): every try of every request is signed with Signature Version 4
 *       (service and region {@code metricsensei}), so no reusable token travels at all.
 * </ul>
 *
 * <p>One KeyCredentials can be shared by several clients ({@link MetricSensei} does): they then share one token,
 * because a token works on both APIs. It is safe to share between threads.
 */
public final class KeyCredentials implements Credentials {
    /** How long before a short-lived token runs out it is renewed. */
    public static final Duration RENEW_BEFORE = Duration.ofMinutes(1);

    private final String keyId;
    private final char[] secret;
    private final boolean signRequests;
    private final String region;
    private final Supplier<Instant> clock;
    private String token;
    private Instant until = Instant.EPOCH;

    /** A key that swaps its secret for short-lived tokens. */
    public KeyCredentials(String keyId, String secret) {
        this(keyId, secret, false);
    }

    /** A key; with {@code signRequests} every request is signed instead of using tokens. */
    public KeyCredentials(String keyId, String secret, boolean signRequests) {
        this(keyId, secret, signRequests, SigV4.REGION, Instant::now);
    }

    /**
     * A key, with the region in signatures' scope (leave it as "metricsensei") and the clock to read (tests pass a
     * fake).
     *
     * @param keyId the key's public ID (msk_u_... user key, msk_s_... server key)
     * @param secret the key's secret (mss_...), shown once when the key was made
     */
    public KeyCredentials(String keyId, String secret, boolean signRequests, String region, Supplier<Instant> clock) {
        if (keyId == null || keyId.isEmpty() || secret == null || secret.isEmpty()) {
            throw new IllegalArgumentException("Both a key ID and its secret are required.");
        }
        this.keyId = keyId;
        this.secret = secret.toCharArray();
        this.signRequests = signRequests;
        this.region = region == null || region.isEmpty() ? SigV4.REGION : region;
        this.clock = clock;
    }

    /** The key's public ID. */
    public String keyId() {
        return keyId;
    }

    /** Whether every request is signed instead of using short-lived tokens. */
    public boolean signRequests() {
        return signRequests;
    }

    /** The time now. */
    Instant now() {
        return clock.get();
    }

    /** The kept token while it has more than a minute left, else null (time to renew). */
    synchronized String current() {
        if (token != null && now().isBefore(until.minus(RENEW_BEFORE))) {
            return token;
        }
        return null;
    }

    /** Drops the kept token, only if it is still {@code used} (a token another thread just got is kept). */
    synchronized void forget(String used) {
        if (used == null || used.equals(token)) {
            token = null;
            until = Instant.EPOCH;
        }
    }

    /** Keeps the token from an exchange's answer and returns it. */
    synchronized String remember(Object answer) {
        Object found = answer instanceof Map<?, ?> map ? map.get("access_token") : null;
        if (!(found instanceof String text) || text.isEmpty()) {
            throw new MetricSenseiException("The token answer has no access_token.");
        }
        Object lasts = answer instanceof Map<?, ?> map ? map.get("expires_in") : null;
        double seconds = lasts instanceof Number n ? n.doubleValue() : 0;
        if (seconds <= 0) {
            seconds = 900; // a missing lifetime is read as the shortest the APIs give (15 minutes)
        }
        token = text;
        until = now().plusMillis((long) (seconds * 1000));
        return token;
    }

    /** The POST /oauth/token request's address on {@code baseUrl}'s host. */
    static String tokenUrl(String baseUrl) {
        URI base = URI.create(baseUrl);
        return base.getScheme() + "://" + base.getRawAuthority() + "/oauth/token";
    }

    /** The token request's headers: the key ID and secret by HTTP Basic, each form-encoded first (RFC 6749 2.3.1). */
    Map<String, String> exchangeHeaders(String userAgent) {
        String basic = URLEncoder.encode(keyId, StandardCharsets.UTF_8) + ":"
                + URLEncoder.encode(new String(secret), StandardCharsets.UTF_8);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Basic " + Base64.getEncoder().encodeToString(basic.getBytes(StandardCharsets.UTF_8)));
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        headers.put("Accept", "application/json");
        headers.put("User-Agent", userAgent);
        return headers;
    }

    /** {@code headers} plus the Signature Version 4 headers for this one try ({@code url} holds the query). */
    Map<String, String> sign(String method, String url, Map<String, String> headers, byte[] body) {
        return SigV4.headers(method, url, headers, body, keyId, new String(secret), region, now());
    }

    /** Never shows the secret or the token. */
    @Override
    public String toString() {
        return "KeyCredentials(key_id=" + keyId + ", sign_requests=" + signRequests + ")";
    }
}
