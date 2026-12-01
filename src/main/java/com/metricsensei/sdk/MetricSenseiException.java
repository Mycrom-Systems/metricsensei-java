package com.metricsensei.sdk;

/** Every error this package throws: {@link ApiError} (the API said no), {@link ConnectionError} (no answer), or a
 * job that failed or took too long. */
public class MetricSenseiException extends RuntimeException {
    /** An error with a message. */
    public MetricSenseiException(String message) {
        super(message);
    }

    /** An error with a message and its cause. */
    public MetricSenseiException(String message, Throwable cause) {
        super(message, cause);
    }
}
