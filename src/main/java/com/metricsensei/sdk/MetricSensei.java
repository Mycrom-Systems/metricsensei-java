package com.metricsensei.sdk;

/**
 * Both APIs with one sign-in: {@link #admin()} (the Admin API) and {@link #gateway()} (the API/MCP Gateway). With
 * a key ID and secret they share one short-lived token, because a token works on both.
 *
 * <pre>{@code
 * MetricSensei ms = new MetricSensei(ClientOptions.builder().keyId("msk_u_...").secret("mss_...").build());
 * for (Object c : ms.admin().iterClients()) { ... }
 * Response rows = ms.forClient("acme").gateway().callTool("ga4_run_report", Map.of("property_id", "123"));
 * }</pre>
 *
 * <p>baseUrl in the options is used for the Admin API only; set the gateway's with {@code gatewayBaseUrl}.
 */
public final class MetricSensei {
    private final ClientOptions options;
    private final Credentials credentials;
    private final String gatewayBaseUrl;
    private final AdminClient admin;
    private final GatewayClient gateway;

    /** Both clients with these options. */
    public MetricSensei(ClientOptions options) {
        this(options, null);
    }

    /** Both clients with these options and the gateway's address, if not production. */
    public MetricSensei(ClientOptions options, String gatewayBaseUrl) {
        this(options, BaseClient.credentialsFrom(options, System::getenv), gatewayBaseUrl, options.client);
    }

    private MetricSensei(ClientOptions options, Credentials credentials, String gatewayBaseUrl, String client) {
        this.options = options;
        this.credentials = credentials;
        this.gatewayBaseUrl = gatewayBaseUrl;
        this.admin = new AdminClient(options, credentials, options.baseUrl, null);
        this.gateway = new GatewayClient(options, credentials, gatewayBaseUrl, client);
    }

    /** The Admin API. */
    public AdminClient admin() {
        return admin;
    }

    /** The API/MCP Gateway. */
    public GatewayClient gateway() {
        return gateway;
    }

    /** The same sign-in, with the gateway reading {@code client}'s data. */
    public MetricSensei forClient(String client) {
        return new MetricSensei(options, credentials, gatewayBaseUrl, client);
    }
}
