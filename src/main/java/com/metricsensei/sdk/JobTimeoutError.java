package com.metricsensei.sdk;

import java.util.Map;

/** Background work still unfinished when the wait ran out; it carries on, so wait again or read it later. */
public class JobTimeoutError extends MetricSenseiException {
    private final Map<String, Object> job;

    /** The unfinished job. */
    public JobTimeoutError(Map<String, Object> job) {
        super("The job " + job.get("id") + " hasn't finished yet.");
        this.job = job;
    }

    /** The job object as last read. */
    public Map<String, Object> job() {
        return job;
    }
}
