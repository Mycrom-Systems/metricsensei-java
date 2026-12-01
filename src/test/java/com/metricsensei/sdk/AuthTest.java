package com.metricsensei.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Signing in with a key ID and secret: short-lived tokens that renew themselves, and signed requests. */
class AuthTest {
    /** A time the test moves by hand. */
    static final class Clock {
        Instant now;

        Clock(long seconds) {
            now = Instant.ofEpochSecond(seconds);
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> cases() throws IOException {
        try (InputStream in = AuthTest.class.getResourceAsStream("/sigv4_cases.json")) {
            return (Map<String, Object>) Json.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    static KeyCredentials keys(Clock clock, boolean sign) {
        return new KeyCredentials("msk_u_0123456789abcdef", "s3cret/with+chars=", sign, SigV4.REGION, () -> clock.now);
    }

    static Map<String, Object> tokenAnswer(String token, int lasts) {
        return Map.of("access_token", token, "token_type", "Bearer", "expires_in", lasts);
    }

    static Map<String, Object> errorAnswer(String code) {
        return Map.of("error", Map.of("code", code, "message", code + " happened", "request_id", "r"));
    }

    static AdminClient admin(FakeTransport fake, Credentials credentials) {
        return new AdminClient(fake.options().credentials(credentials).build());
    }

    static boolean isExchange(FakeTransport.Sent sent) {
        return sent.path().endsWith("/oauth/token");
    }

    static List<String> used(FakeTransport fake) {
        return fake.sent.stream().filter(s -> !isExchange(s)).map(s -> s.headers().get("authorization")).toList();
    }

    @Test
    @SuppressWarnings("unchecked")
    void signaturesMatchTheSharedCases() throws IOException {
        Map<String, Object> all = cases();
        for (Object item : (List<Object>) all.get("cases")) {
            Map<String, Object> c = (Map<String, Object>) item;
            Map<String, String> headers = new LinkedHashMap<>();
            ((Map<String, Object>) c.get("headers")).forEach((k, v) -> headers.put(k, (String) v));
            Map<String, String> out = SigV4.headers((String) c.get("method"), (String) c.get("url"), headers,
                    ((String) c.get("body")).getBytes(StandardCharsets.UTF_8), (String) all.get("key_id"),
                    (String) all.get("secret"), (String) c.get("region"),
                    Instant.ofEpochSecond(((Number) all.get("now")).longValue()));
            assertEquals(c.get("authorization"), out.get("Authorization"), (String) c.get("name"));
            assertEquals(c.get("x_amz_date"), out.get("X-Amz-Date"));
            assertEquals(c.get("content_sha256"), out.get("X-Amz-Content-Sha256"));
        }
    }

    @Test
    void theSecretIsSwappedForATokenOnceAndKept() {
        FakeTransport fake = new FakeTransport();
        fake.reply(200, tokenAnswer("msst_one", 1800));
        AdminClient client = admin(fake, keys(new Clock(1_000_000), false));
        client.listClients();
        client.listClients();
        assertEquals(3, fake.sent.size());
        FakeTransport.Sent exchange = fake.sent.get(0);
        assertTrue(isExchange(exchange));
        assertEquals("POST", exchange.method());
        assertEquals("grant_type=client_credentials", exchange.body());
        String basic = new String(Base64.getDecoder().decode(exchange.headers().get("authorization").split(" ")[1]),
                StandardCharsets.UTF_8);
        String[] parts = basic.split(":", 2);
        assertEquals("msk_u_0123456789abcdef", URLDecoder.decode(parts[0], StandardCharsets.UTF_8));
        assertEquals("s3cret/with+chars=", URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        for (FakeTransport.Sent sent : fake.sent.subList(1, 3)) {
            assertEquals("Bearer msst_one", sent.headers().get("authorization"));
            assertFalse(sent.toString().contains("s3cret"), "the secret travelled");
        }
    }

    @Test
    void aTokenIsRenewedAMinuteBeforeItRunsOut() {
        Clock clock = new Clock(1_000_000);
        FakeTransport fake = new FakeTransport();
        fake.reply(200, tokenAnswer("msst_one", 900));
        AdminClient client = admin(fake, keys(clock, false));
        client.listClients();
        clock.now = clock.now.plusSeconds(839);
        client.listClients();
        clock.now = clock.now.plusSeconds(2);
        fake.reply(200, tokenAnswer("msst_two", 1800));
        client.listClients();
        assertEquals(List.of("Bearer msst_one", "Bearer msst_one", "Bearer msst_two"), used(fake));
    }

    @Test
    void anUnknownTokenIsRenewedOnceAndTheCallTriedAgain() {
        FakeTransport fake = new FakeTransport();
        fake.reply(200, tokenAnswer("msst_one", 1800));
        fake.reply(401, errorAnswer("unauthorized"));
        fake.reply(200, tokenAnswer("msst_two", 1800));
        fake.reply(200, Map.of("clients", List.of()));
        Response answer = admin(fake, keys(new Clock(1_000_000), false)).listClients();
        assertEquals("{\"clients\":[]}", answer.text());
        assertEquals(4, fake.sent.size());
        assertEquals("Bearer msst_two", fake.sent.get(3).headers().get("authorization"));
    }

    @Test
    void onlyOneRenewalPerCall() {
        FakeTransport fake = new FakeTransport();
        fake.reply(200, tokenAnswer("msst_one", 1800));
        fake.reply(401, errorAnswer("unauthorized"));
        fake.reply(200, tokenAnswer("msst_two", 1800));
        fake.reply(401, errorAnswer("unauthorized"));
        ApiError error = assertThrows(ApiError.class, () -> admin(fake, keys(new Clock(1_000_000), false)).listClients());
        assertEquals("unauthorized", error.code());
        assertEquals("authentication", error.kind());
        assertEquals(4, fake.sent.size());
    }

    @Test
    void aSuspendedOrExpiredKeyIsNeverRetried() {
        for (String code : List.of("key_suspended", "key_expired", "key_retired", "bad_signature")) {
            FakeTransport fake = new FakeTransport();
            fake.reply(200, tokenAnswer("msst_one", 1800));
            fake.reply(401, errorAnswer(code));
            ApiError error = assertThrows(ApiError.class, () -> admin(fake, keys(new Clock(1_000_000), false)).listClients());
            assertEquals(code, error.code());
            assertEquals(2, fake.sent.size(), code);
        }
    }

    @Test
    void aRefusedSecretUsesOauthsOwnError() {
        FakeTransport fake = new FakeTransport();
        fake.reply(401, Map.of("error", "invalid_client", "error_description", "That key ID and secret don't match."));
        ApiError error = assertThrows(ApiError.class, () -> admin(fake, keys(new Clock(1_000_000), false)).listClients());
        assertEquals("invalid_client", error.code());
        assertTrue(error.plainMessage().contains("don't match"));
        assertEquals(1, fake.sent.size());
    }

    @Test
    void bothApisShareOneToken() {
        FakeTransport fake = new FakeTransport();
        fake.reply(200, tokenAnswer("msst_one", 1800));
        MetricSensei ms = new MetricSensei(fake.options().keyId("msk_u_0123456789abcdef").secret("s").client("acme").build());
        ms.admin().listClients();
        ms.gateway().listConnections();
        ms.forClient("other").gateway().listConnections();
        assertEquals(1, fake.sent.stream().filter(AuthTest::isExchange).count());
        assertNull(fake.sent.get(1).headers().get("metric-sensei-client"), "the Admin API got the client header");
        assertEquals("acme", fake.sent.get(2).headers().get("metric-sensei-client"));
        assertEquals("other", fake.sent.get(3).headers().get("metric-sensei-client"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void signedRequestsCarryNoTokenAndSignEveryTry() throws IOException {
        Map<String, Object> all = cases();
        Clock clock = new Clock(((Number) all.get("now")).longValue());
        FakeTransport fake = new FakeTransport();
        fake.onWait = () -> clock.now = clock.now.plusSeconds(1);
        fake.reply(503, Map.of("error", Map.of("code", "unavailable", "message", "x", "retryable", true)));
        GatewayClient client = new GatewayClient(fake.options().credentials(keys(clock, true)).client("acme").build());
        client.listConnections();
        assertEquals(2, fake.sent.size());
        String sha = (String) ((Map<String, Object>) ((List<Object>) all.get("cases")).get(0)).get("content_sha256");
        for (FakeTransport.Sent sent : fake.sent) {
            String auth = sent.headers().get("authorization");
            assertTrue(auth.startsWith("AWS4-HMAC-SHA256 Credential=msk_u_0123456789abcdef/") && auth.contains("metric-sensei-client"), auth);
            assertEquals(sha, sent.headers().get("x-amz-content-sha256"));
        }
        assertNotEquals(fake.sent.get(0).headers().get("x-amz-date"), fake.sent.get(1).headers().get("x-amz-date"),
                "the retry was not signed again");
    }

    @Test
    void aSignedRequestPutsTheQueryInTheAddressAsSigned() throws IOException {
        Map<String, Object> all = cases();
        Instant now = Instant.ofEpochSecond(((Number) all.get("now")).longValue());
        FakeTransport fake = new FakeTransport();
        Clock clock = new Clock(now.getEpochSecond());
        admin(fake, keys(clock, true)).listClients(Map.of("limit", 5, "cursor", "a/b c"));
        FakeTransport.Sent sent = fake.sent.get(0);
        assertTrue(sent.url().endsWith("/clients?limit=5&cursor=a%2Fb%20c"), sent.url());
        Map<String, String> plain = new LinkedHashMap<>();
        sent.headers().forEach((k, v) -> {
            if (!k.equals("authorization") && !k.startsWith("x-amz-")) {
                plain.put(k, v);
            }
        });
        Map<String, String> want = SigV4.headers("GET", sent.url(), plain, new byte[0], (String) all.get("key_id"),
                (String) all.get("secret"), SigV4.REGION, now);
        assertEquals(want.get("Authorization"), sent.headers().get("authorization"));
        assertTrue(want.get("Authorization").contains("metric-sensei-version"));
    }

    @Test
    void aReplayedSignatureIsSignedAgainOnce() {
        FakeTransport fake = new FakeTransport();
        fake.reply(401, errorAnswer("replayed_request"));
        fake.reply(200, Map.of("ok", true));
        admin(fake, keys(new Clock(1_000_000), true)).listClients();
        assertEquals(2, fake.sent.size());
    }

    @Test
    void signatureRequiredIsReturnedAsItIs() {
        FakeTransport fake = new FakeTransport();
        fake.reply(200, tokenAnswer("msst_one", 1800));
        fake.reply(403, errorAnswer("signature_required"));
        ApiError error = assertThrows(ApiError.class, () -> admin(fake, keys(new Clock(1_000_000), false)).listClients());
        assertEquals("signature_required", error.code());
        assertEquals("permission_denied", error.kind());
    }

    @Test
    void keysComeFromTheEnvironment() {
        Map<String, String> env = Map.of("METRICSENSEI_KEY_ID", "msk_s_0011223344556677", "METRICSENSEI_SECRET", "from-env");
        Credentials found = BaseClient.credentialsFrom(ClientOptions.builder().build(), env::get);
        assertTrue(found instanceof KeyCredentials k && k.keyId().equals("msk_s_0011223344556677"));
        Credentials token = BaseClient.credentialsFrom(ClientOptions.builder().build(), Map.of("METRICSENSEI_TOKEN", "t")::get);
        assertTrue(token instanceof BearerAuth b && b.token().equals("t"));
    }

    @Test
    void noSignInAtAllIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> BaseClient.credentialsFrom(ClientOptions.builder().build(), name -> null));
        assertThrows(IllegalArgumentException.class, () -> new AdminClient(ClientOptions.builder().keyId("msk_u_1").build()));
    }

    @Test
    void theSecretIsNeverShown() {
        KeyCredentials keys = keys(new Clock(0), false);
        keys.remember(tokenAnswer("msst_kept", 1800));
        String shown = keys + " " + new BearerAuth("msst_bearer") + " "
                + ClientOptions.builder().secret("s3cret").token("msst_x").build();
        assertFalse(shown.contains("s3cret") || shown.contains("msst_"), shown);
    }

    @Test
    void plainHttpIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new AdminClient(ClientOptions.builder().token("t").baseUrl("http://api.example.com").build()));
        new AdminClient(ClientOptions.builder().token("t").baseUrl("http://localhost:8080").build());
    }
}
