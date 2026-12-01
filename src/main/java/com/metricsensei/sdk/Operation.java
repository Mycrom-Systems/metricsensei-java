package com.metricsensei.sdk;

import java.util.ArrayList;
import java.util.List;

/**
 * Where one operation's arguments go: its method and address, and which arguments fill the address ({@code p:}),
 * the query ({@code q:}), headers ({@code h:}) and the JSON body ({@code b:}). {@code whole} means the body is the
 * argument "body" itself, {@code extra} that "extraBody" holds further free fields of the body, {@code key} that
 * the operation gets an Idempotency-Key. The generated clients write these; you only need one to call an
 * operation this version of the package doesn't know.
 */
public record Operation(String method, String path, List<String> pathParams, List<String> query,
        List<String> headers, List<String> body, boolean wholeBody, boolean extraBody, boolean takesKey) {

    /** An operation from its method, address and parts written as above. */
    public static Operation of(String method, String path, String... parts) {
        List<String> pathParams = new ArrayList<>();
        List<String> query = new ArrayList<>();
        List<String> headers = new ArrayList<>();
        List<String> body = new ArrayList<>();
        boolean whole = false;
        boolean extra = false;
        boolean key = false;
        for (String part : parts) {
            if (part.startsWith("p:")) {
                pathParams.add(part.substring(2));
            } else if (part.startsWith("q:")) {
                query.add(part.substring(2));
            } else if (part.startsWith("h:")) {
                headers.add(part.substring(2));
            } else if (part.startsWith("b:")) {
                body.add(part.substring(2));
            } else if (part.equals("whole")) {
                whole = true;
            } else if (part.equals("extra")) {
                extra = true;
            } else if (part.equals("key")) {
                key = true;
            } else {
                throw new IllegalArgumentException("Unknown part " + part);
            }
        }
        return new Operation(method, path, List.copyOf(pathParams), List.copyOf(query), List.copyOf(headers),
                List.copyOf(body), whole, extra, key);
    }
}
