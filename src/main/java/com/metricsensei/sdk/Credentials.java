package com.metricsensei.sdk;

/**
 * How a client signs in: {@link BearerAuth} (a fixed token, or a function giving a fresh one) or
 * {@link KeyCredentials} (a key ID and its secret). {@code toString()} never shows a secret or a token.
 */
public sealed interface Credentials permits BearerAuth, KeyCredentials {}
