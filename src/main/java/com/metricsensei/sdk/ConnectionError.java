package com.metricsensei.sdk;

/** A request that got no answer, after every try. */
public class ConnectionError extends MetricSenseiException {
    /** No answer, and why. */
    public ConnectionError(String message, Throwable cause) {
        super(message, cause);
    }
}
