package com.metricsensei.sdk;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

/**
 * Sends one HTTP request. {@link HttpClientTransport} is the default; tests pass their own. A transport must not
 * follow redirects: a token is never sent to another address.
 */
public interface Transport {
    /** What came back: the status, the headers with lower-case names, and the body. */
    record Answer(int status, Map<String, String> headers, byte[] body) {}

    /** Sends one request ({@code body} may be null) and returns what came back; IOException means no answer. */
    Answer send(String method, String url, Map<String, String> headers, byte[] body, Duration timeout)
            throws IOException;
}
