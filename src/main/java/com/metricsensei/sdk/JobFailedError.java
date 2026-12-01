package com.metricsensei.sdk;

import java.util.Map;

/** Background work that ended with status "failed"; {@link #job()} is its last job object. */
public class JobFailedError extends MetricSenseiException {
    private final Map<String, Object> job;

    /** The failed job. */
    public JobFailedError(Map<String, Object> job) {
        super("The job " + job.get("id") + " failed.");
        this.job = job;
    }

    /** The job object as last read. */
    public Map<String, Object> job() {
        return job;
    }
}
