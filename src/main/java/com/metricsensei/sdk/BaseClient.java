package com.metricsensei.sdk;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;

/**
 * The HTTP side both clients share: sign-in headers, version pinning, errors, retries, paging and job polling.
 * AdminClient and GatewayClient (generated from the APIs' contracts) are thin: each method names its operation and
 * hands its arguments to {@link #call} here.
 *
 * <p>Arguments are a {@code Map<String, Object>} keyed by the contract's own names ("body" holds a body that isn't
 * a plain object, "extraBody" further free fields of one that is); null values are left out. Answers are
 * {@link Response}s; {@code response.object()} reads the JSON.
 */
public abstract class BaseClient {
    /** The header that pins an API version. */
    public static final String VERSION_HEADER = "Metric-Sensei-Version";
    /** The header that names the client whose data the gateway reads. */
    public static final String CLIENT_HEADER = "Metric-Sensei-Client";
    /** The header that makes a create or a send happen once. */
    public static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    /** The version of this package. */
    public static final String SDK_VERSION = "2026.1205.16";

    private static final Duration MAX_RETRY_WAIT = Duration.ofSeconds(60);
    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "::1", "[::1]");
    private static final Set<Integer> RETRY_STATUSES = Set.of(429, 502, 503, 504);

    private final String baseUrl;
    private final String version;
    private final Credentials credentials;
    private final String client;
    private final boolean sendsClient;
    private final int maxRetries;
    private final Duration timeout;
    private final Transport transport;
    private final String userAgent;
    private final ClientOptions.Sleeper sleeper;
    private final ClientOptions options;

    /** A client from its options, with the API's own address, version and whether it reads the client header. */
    protected BaseClient(ClientOptions options, String defaultBaseUrl, String defaultVersion, boolean sendsClient) {
        this(options, credentialsFrom(options, System::getenv), options.baseUrl, options.client, defaultBaseUrl,
                defaultVersion, sendsClient);
    }

    /** A client sharing {@code credentials}, with its own address and client (MetricSensei uses this). */
    BaseClient(ClientOptions options, Credentials credentials, String baseUrl, String client, String defaultBaseUrl,
            String defaultVersion, boolean sendsClient) {
        this.options = options;
        this.credentials = credentials;
        String base = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.baseUrl = base.isEmpty() ? defaultBaseUrl : base;
        httpsOnly(this.baseUrl);
        if (options.version == null || options.version.isEmpty()) {
            this.version = defaultVersion;
        } else {
            this.version = options.version.equals("latest") ? null : options.version;
        }
        this.client = client;
        this.sendsClient = sendsClient;
        this.maxRetries = options.maxRetries;
        this.timeout = options.timeout;
        this.transport = options.transport == null ? new HttpClientTransport() : options.transport;
        this.userAgent = options.userAgent;
        this.sleeper = options.sleeper;
    }

    /** The options this client was made with. */
    protected ClientOptions options() {
        return options;
    }

    /** The API's address. */
    public String baseUrl() {
        return baseUrl;
    }

    /** The pinned API version (null means the latest). */
    public String version() {
        return version;
    }

    /** How this client signs in (never shows a secret or a token). */
    public Credentials credentials() {
        return credentials;
    }

    /** The client whose data the gateway reads, or null. */
    public String client() {
        return client;
    }

    /**
     * The sign-in a client was given: credentials, else a key ID and secret, else a token, else the environment
     * (read through {@code env}).
     */
    static Credentials credentialsFrom(ClientOptions o, Function<String, String> env) {
        if (o.credentials != null) {
            return o.credentials;
        }
        if (notEmpty(o.keyId) || notEmpty(o.secret)) {
            return new KeyCredentials(o.keyId, o.secret, o.signRequests, o.region, java.time.Instant::now);
        }
        if (o.tokenSource != null) {
            return new BearerAuth(o.tokenSource);
        }
        if (notEmpty(o.token)) {
            return new BearerAuth(o.token);
        }
        String envKey = env.apply("METRICSENSEI_KEY_ID");
        String envSecret = env.apply("METRICSENSEI_SECRET");
        if (notEmpty(envKey) && notEmpty(envSecret)) {
            return new KeyCredentials(envKey, envSecret, o.signRequests, o.region, java.time.Instant::now);
        }
        String envToken = env.apply("METRICSENSEI_TOKEN");
        if (notEmpty(envToken)) {
            return new BearerAuth(envToken);
        }
        throw new IllegalArgumentException("Sign in with keyId and secret (or a token): none was given.");
    }

    private static boolean notEmpty(String value) {
        return value != null && !value.isEmpty();
    }

    /** Refuses a plain http address (other than this computer), which would send the token unencrypted. */
    private static void httpsOnly(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("The API address must start with https:// (got " + url + ").");
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (host != null && ("https".equals(scheme) || ("http".equals(scheme) && LOCAL_HOSTS.contains(host)))) {
            return;
        }
        throw new IllegalArgumentException("The API address must start with https:// (got " + url + ").");
    }

    /** The User-Agent header: this package and its version, then yours. */
    protected String agent() {
        return "metricsensei-java/" + SDK_VERSION + (userAgent != null ? " " + userAgent : "");
    }

    /** The headers every call carries apart from the sign-in. */
    protected Map<String, String> baseHeaders() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        headers.put("User-Agent", agent());
        if (version != null) {
            headers.put(VERSION_HEADER, version);
        }
        if (sendsClient && client != null && !client.isEmpty()) {
            headers.put(CLIENT_HEADER, client);
        }
        return headers;
    }

    /**
     * Runs one operation and returns its answer. A create or a send gets an Idempotency-Key (yours in
     * {@code options}, or a new one), the same for every try, so a retry is never done twice.
     */
    public Response call(Operation op, Map<String, ?> params, RequestOptions options) {
        Map<String, ?> args = params == null ? Map.of() : params;
        String path = op.path();
        for (String name : op.pathParams()) {
            Object value = args.get(name);
            if (value == null || text(value).isEmpty()) {
                throw new IllegalArgumentException(name + " is required.");
            }
            path = path.replace("{" + name + "}", SigV4.encode(text(value), false));
        }
        List<String[]> pairs = new ArrayList<>();
        for (String name : op.query()) {
            addQuery(pairs, name, args.get(name));
        }
        Map<String, String> headers = baseHeaders();
        for (String name : op.headers()) {
            if (args.get(name) != null) {
                headers.put(name, text(args.get(name)));
            }
        }
        byte[] body = null;
        if (op.wholeBody()) {
            if (args.get("body") != null) {
                body = Json.write(args.get("body")).getBytes(StandardCharsets.UTF_8);
            }
        } else if (!op.body().isEmpty() || op.extraBody()) {
            Map<String, Object> payload = new LinkedHashMap<>();
            if (op.extraBody() && args.get("extraBody") instanceof Map<?, ?> extra) {
                extra.forEach((k, v) -> payload.put(String.valueOf(k), v));
            }
            for (String name : op.body()) {
                if (args.get(name) != null) {
                    payload.put(name, args.get(name));
                }
            }
            body = Json.write(payload).getBytes(StandardCharsets.UTF_8);
        }
        if (body != null) {
            headers.put("Content-Type", "application/json");
        }
        if (op.takesKey()) {
            String key = options == null ? null : options.idempotencyKey();
            headers.put(IDEMPOTENCY_HEADER, notEmpty(key) ? key : UUID.randomUUID().toString());
        }
        // The query is written exactly as the signature reads it (%20, never +), so a signed request is sent byte
        // for byte as signed.
        StringBuilder url = new StringBuilder(baseUrl).append(path);
        for (int i = 0; i < pairs.size(); i++) {
            url.append(i == 0 ? '?' : '&').append(SigV4.encode(pairs.get(i)[0], false)).append('=')
                    .append(SigV4.encode(pairs.get(i)[1], false));
        }
        return send(op.method(), url.toString(), headers, body);
    }

    /**
     * Sends a request, trying again after retryable errors: an answer whose error says retryable, a 429, a 502,
     * 503 or 504, and a request that got no answer. The wait is Retry-After when given, else it doubles from half
     * a second.
     */
    protected Response send(String method, String url, Map<String, String> headers, byte[] body) {
        boolean renewed = false;
        boolean safe = guarded(method, headers);
        for (int attempt = 0; ; attempt++) {
            String[] used = new String[1];
            Map<String, String> sent = signedIn(method, url, headers, body, used);
            Transport.Answer answer;
            try {
                answer = transport.send(method, url, sent, body, timeout);
            } catch (IOException e) {
                if (attempt >= maxRetries || !safe) {
                    throw new ConnectionError("No answer: " + e.getMessage(), e);
                }
                pause(backoff(attempt));
                continue;
            }
            if (answer.status() >= 200 && answer.status() < 300) {
                return new Response(answer.status(), answer.headers(), answer.body());
            }
            ApiError error = ApiError.from(answer.status(), parse(answer.body()), answer.headers());
            if (!renewed && again(error, used[0])) {
                renewed = true;
                attempt--; // signing in again is not one of the retries
                continue;
            }
            if (attempt >= maxRetries || !retryable(error) || (!safe && error.status() != 429)) {
                throw error;
            }
            pause(waitFor(error, attempt));
        }
    }

    /**
     * Whether sending a request twice is safe: anything but a PATCH, or a PATCH carrying an Idempotency-Key. A
     * PATCH may add to what is there, so without a key one that may have run is never sent again; only one a 429
     * turned away (nothing was done) is.
     */
    private static boolean guarded(String method, Map<String, String> headers) {
        if (!"PATCH".equalsIgnoreCase(method)) {
            return true;
        }
        return headers.keySet().stream().anyMatch(name -> "idempotency-key".equalsIgnoreCase(name));
    }

    private static boolean retryable(ApiError e) {
        return e.retryable() || RETRY_STATUSES.contains(e.status());
    }

    private static Duration waitFor(ApiError e, int attempt) {
        Duration asked = e.retryAfter();
        if (asked == null) {
            return backoff(attempt);
        }
        return asked.compareTo(MAX_RETRY_WAIT) > 0 ? MAX_RETRY_WAIT : asked;
    }

    private void pause(Duration wait) {
        try {
            sleeper.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ConnectionError("Interrupted while waiting to try again.", e);
        }
    }

    /** One try's headers with its sign-in; the token used goes in {@code used[0]} (so a refusal forgets it). */
    private Map<String, String> signedIn(String method, String url, Map<String, String> headers, byte[] body,
            String[] used) {
        if (credentials instanceof KeyCredentials key) {
            if (key.signRequests()) {
                return key.sign(method, url, headers, body);
            }
            String token = key.current();
            if (token == null) {
                token = key.remember(exchange(key));
            }
            used[0] = token;
            Map<String, String> out = new LinkedHashMap<>(headers);
            out.put("Authorization", "Bearer " + token);
            return out;
        }
        String token = ((BearerAuth) credentials).token();
        used[0] = token;
        Map<String, String> out = new LinkedHashMap<>(headers);
        out.put("Authorization", "Bearer " + token);
        return out;
    }

    /** True when the sign-in, not the request, was the trouble and one more try signed in afresh can work. */
    private boolean again(ApiError e, String token) {
        if (!(credentials instanceof KeyCredentials key)) {
            return false;
        }
        if (key.signRequests()) {
            return e.code().equals("replayed_request");
        }
        if (!e.code().equals("unauthorized")) {
            return false;
        }
        key.forget(token);
        return true;
    }

    /**
     * Swaps the secret for a short-lived token: the answer of POST /oauth/token (tried again after no answer, a
     * 429 or a 5xx; a refused secret is an error at once).
     */
    private Object exchange(KeyCredentials key) {
        String url = KeyCredentials.tokenUrl(baseUrl);
        Map<String, String> headers = key.exchangeHeaders(agent());
        byte[] body = "grant_type=client_credentials".getBytes(StandardCharsets.UTF_8);
        for (int attempt = 0; ; attempt++) {
            Transport.Answer answer;
            try {
                answer = transport.send("POST", url, headers, body, timeout);
            } catch (IOException e) {
                if (attempt >= maxRetries) {
                    throw new ConnectionError("No answer: " + e.getMessage(), e);
                }
                pause(backoff(attempt));
                continue;
            }
            if (answer.status() >= 200 && answer.status() < 300) {
                return parse(answer.body());
            }
            ApiError error = ApiError.from(answer.status(), parse(answer.body()), answer.headers());
            if (attempt >= maxRetries || !retryable(error)) {
                throw error;
            }
            pause(waitFor(error, attempt));
        }
    }

    /**
     * GETs an address the API gave us (a job's status_url), which must be on this API's host: the token is never
     * sent anywhere else.
     */
    public Response getUrl(String url) {
        URI base = URI.create(baseUrl);
        String origin = base.getScheme() + "://" + base.getRawAuthority();
        String target = url.startsWith("/") && !url.startsWith("//") ? origin + url : url;
        URI found;
        try {
            found = URI.create(target);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(url + " is not on " + origin + "; refusing to send the token there.");
        }
        if (!base.getScheme().equals(found.getScheme()) || !base.getHost().equals(found.getHost())
                || base.getPort() != found.getPort()) {
            throw new IllegalArgumentException(url + " is not on " + origin + "; refusing to send the token there.");
        }
        return send("GET", target, baseHeaders(), null);
    }

    /** One page's call, for {@link #paginate}. */
    @FunctionalInterface
    protected interface Page {
        /** Fetches the page these arguments name. */
        Response fetch(Map<String, Object> params);
    }

    /**
     * Every item of a list, fetching page after page as the loop asks for them (cursor in, next_cursor out).
     * {@code key} is the answer's field that holds the items; null means the one field that is a list.
     */
    protected Iterable<Object> paginate(Page page, String key, Map<String, ?> params) {
        return () -> new Iterator<>() {
            private final Map<String, Object> args = params == null ? new LinkedHashMap<>() : new LinkedHashMap<>(params);
            private Iterator<?> items = List.of().iterator();
            private boolean last;

            @Override
            public boolean hasNext() {
                while (!items.hasNext() && !last) {
                    Map<String, Object> found = page.fetch(args).object();
                    String field = key != null ? key : listField(found);
                    items = found.get(field) instanceof Collection<?> c ? c.iterator() : List.of().iterator();
                    Object next = found.get("next_cursor");
                    if (!(next instanceof String cursor) || cursor.isEmpty() || Boolean.FALSE.equals(found.get("has_more"))) {
                        last = true;
                    } else {
                        args.put("cursor", cursor);
                    }
                }
                return items.hasNext();
            }

            @Override
            public Object next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                return items.next();
            }
        };
    }

    /** Waits up to 10 minutes, reading every 2 seconds; see {@link #waitForJob(Object, Duration, Duration, boolean)}. */
    public Map<String, Object> waitForJob(Object answer) {
        return waitForJob(answer, Duration.ofMinutes(10), Duration.ofSeconds(2), false);
    }

    /**
     * Waits for background work to finish and returns its job object. Operations that start work which carries
     * on after the answer answer {@code {job: {id, status, status_url, result_url}}}; pass that answer (a
     * Response or its parsed map). status_url is read every {@code poll} until the status is done or failed; a
     * failed job throws {@link JobFailedError} unless {@code keepFailed}, and one still running after
     * {@code timeout} throws {@link JobTimeoutError}.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> waitForJob(Object answer, Duration timeout, Duration poll, boolean keepFailed) {
        Object top = answer instanceof Response r ? r.json() : answer;
        Object inner = top instanceof Map<?, ?> m && m.get("job") instanceof Map<?, ?> j ? j : top;
        if (!(inner instanceof Map<?, ?> map) || !(map.get("status_url") instanceof String)) {
            throw new IllegalArgumentException("This answer has no job (no status_url).");
        }
        Map<String, Object> job = new LinkedHashMap<>((Map<String, Object>) map);
        Duration waited = Duration.ZERO;
        while (!"done".equals(job.get("status")) && !"failed".equals(job.get("status"))) {
            if (waited.compareTo(timeout) >= 0) {
                throw new JobTimeoutError(job);
            }
            pause(poll);
            waited = waited.plus(poll);
            Map<String, Object> latest = getUrl((String) job.get("status_url")).object();
            if (!(latest.get("job") instanceof Map<?, ?> fresh)) {
                job.put("status", "done"); // no work running any more: nothing left to wait for
                break;
            }
            job.putAll((Map<String, Object>) fresh);
        }
        if ("failed".equals(job.get("status")) && !keepFailed) {
            throw new JobFailedError(job);
        }
        return job;
    }

    /** Reads the result of finished background work: what its result_url answers. */
    public Response jobResult(Map<String, Object> job) {
        if (!(job.get("result_url") instanceof String url)) {
            throw new IllegalArgumentException("This job has no result_url.");
        }
        return getUrl(url);
    }

    /** Adds one query argument: a list comma-joined, a map spread as further arguments (sorted by name). */
    private static void addQuery(List<String[]> pairs, String name, Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof Collection<?> list) {
            List<String> parts = new ArrayList<>();
            for (Object item : list) {
                parts.add(text(item));
            }
            pairs.add(new String[] {name, String.join(",", parts)});
        } else if (value instanceof Map<?, ?> map) {
            TreeMap<String, Object> sorted = new TreeMap<>();
            map.forEach((k, v) -> sorted.put(String.valueOf(k), v));
            sorted.forEach((k, v) -> addQuery(pairs, k, v));
        } else {
            pairs.add(new String[] {name, text(value)});
        }
    }

    /** A value as the APIs read it in an address: numbers without exponents, true/false. */
    public static String text(Object value) {
        if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                return String.valueOf(d);
            }
            return new BigDecimal(Double.toString(d)).stripTrailingZeros().toPlainString();
        }
        if (value instanceof BigDecimal big) {
            return big.stripTrailingZeros().toPlainString();
        }
        return String.valueOf(value);
    }

    /** An answer's body: parsed JSON, null when empty, the text itself when it isn't JSON. */
    static Object parse(byte[] body) {
        if (body == null || body.length == 0) {
            return null;
        }
        String text = new String(body, StandardCharsets.UTF_8);
        try {
            return Json.parse(text);
        } catch (IllegalArgumentException e) {
            return text;
        }
    }

    /** The wait before the next try: 0.5 s, 1 s, 2 s ... with a little spread. */
    private static Duration backoff(int attempt) {
        double seconds = Math.min(60.0, 0.5 * Math.pow(2, attempt)) * (1 + ThreadLocalRandom.current().nextDouble() / 4);
        return Duration.ofMillis((long) (seconds * 1000));
    }

    /** The one field of a page that is a list. */
    private static String listField(Map<String, Object> page) {
        List<String> lists = new ArrayList<>();
        page.forEach((k, v) -> {
            if (v instanceof List<?>) {
                lists.add(k);
            }
        });
        if (lists.size() != 1) {
            lists.sort(null);
            throw new IllegalStateException("Can't tell which field holds the items (lists: "
                    + String.join(", ", lists) + "); page through it yourself.");
        }
        return lists.get(0);
    }
}
