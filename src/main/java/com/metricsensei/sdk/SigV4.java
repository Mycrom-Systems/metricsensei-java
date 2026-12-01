package com.metricsensei.sdk;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signature Version 4, the way both APIs check it: service and region "metricsensei".
 *
 * <p>The canonical request follows AWS's rules for services other than S3: the path is encoded once more (the APIs
 * accept it encoded once or twice), the query is decoded, re-encoded and sorted, and the payload hash is the real
 * body's SHA-256 (never UNSIGNED-PAYLOAD, which is refused). Besides host, x-amz-date and x-amz-content-sha256,
 * content-type, idempotency-key, metric-sensei-client and metric-sensei-version are signed when a request carries
 * them, so nobody on the way can change which client, version or idempotency key it names.
 */
public final class SigV4 {
    /** The service name both APIs check. */
    public static final String SERVICE = "metricsensei";
    /** The region in a signature's scope: always "metricsensei". */
    public static final String REGION = "metricsensei";

    private static final Set<String> SIGNED_EXTRA =
            Set.of("content-type", "idempotency-key", "metric-sensei-client", "metric-sensei-version");
    private static final DateTimeFormatter AMZ_DATE =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private SigV4() {}

    /** RFC 3986 encoding as SigV4 wants it: everything but A-Z a-z 0-9 - _ . ~ as %XX. */
    public static String encode(String value, boolean keepSlash) {
        StringBuilder out = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xff;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~' || (c == '/' && keepSlash)) {
                out.append((char) c);
            } else {
                out.append('%').append(String.format("%02X", c));
            }
        }
        return out.toString();
    }

    /** A query string in SigV4's canonical form: each name and value decoded, encoded again, sorted. */
    public static String canonicalQuery(String query) {
        List<String[]> pairs = new ArrayList<>();
        if (query != null) {
            for (String item : query.split("&")) {
                if (item.isEmpty()) {
                    continue;
                }
                int eq = item.indexOf('=');
                String name = eq < 0 ? item : item.substring(0, eq);
                String value = eq < 0 ? "" : item.substring(eq + 1);
                pairs.add(new String[] {
                    encode(URLDecoder.decode(name, StandardCharsets.UTF_8), false),
                    encode(URLDecoder.decode(value, StandardCharsets.UTF_8), false)
                });
            }
        }
        pairs.sort((a, b) -> a[0].equals(b[0]) ? a[1].compareTo(b[1]) : a[0].compareTo(b[0]));
        List<String> parts = new ArrayList<>();
        for (String[] pair : pairs) {
            parts.add(pair[0] + "=" + pair[1]);
        }
        return String.join("&", parts);
    }

    /** {@code headers} plus X-Amz-Date, X-Amz-Content-Sha256 and the Authorization header. */
    public static Map<String, String> headers(String method, String url, Map<String, String> headers, byte[] body,
            String keyId, String secret, String region, Instant now) {
        URI uri = URI.create(url);
        String amzDate = AMZ_DATE.format(now);
        String day = amzDate.substring(0, 8);
        String payload = hex(sha256(body == null ? new byte[0] : body));
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        if (port != -1 && !(uri.getScheme().equals("https") && port == 443) && !(uri.getScheme().equals("http") && port == 80)) {
            host += ":" + port;
        }
        Map<String, String> out = new LinkedHashMap<>();
        headers.forEach((name, value) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            if (!lower.equals("authorization") && !lower.equals("x-amz-date") && !lower.equals("x-amz-content-sha256")) {
                out.put(name, value);
            }
        });
        out.put("X-Amz-Date", amzDate);
        out.put("X-Amz-Content-Sha256", payload);
        TreeMap<String, String> signed = new TreeMap<>();
        signed.put("host", host);
        signed.put("x-amz-date", amzDate);
        signed.put("x-amz-content-sha256", payload);
        out.forEach((name, value) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            if (SIGNED_EXTRA.contains(lower)) {
                signed.put(lower, value.trim().replaceAll("\\s+", " "));
            }
        });
        StringBuilder canonicalHeaders = new StringBuilder();
        signed.forEach((name, value) -> canonicalHeaders.append(name).append(':').append(value).append('\n'));
        String names = String.join(";", signed.keySet());
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        String canonical = String.join("\n", method.toUpperCase(Locale.ROOT), encode(path, true),
                canonicalQuery(uri.getRawQuery()), canonicalHeaders.toString(), names, payload);
        String scope = day + "/" + region + "/" + SERVICE + "/aws4_request";
        String toSign = String.join("\n", "AWS4-HMAC-SHA256", amzDate, scope,
                hex(sha256(canonical.getBytes(StandardCharsets.UTF_8))));
        byte[] key = ("AWS4" + secret).getBytes(StandardCharsets.UTF_8);
        for (String part : new String[] {day, region, SERVICE, "aws4_request"}) {
            key = hmac(key, part);
        }
        out.put("Authorization", "AWS4-HMAC-SHA256 Credential=" + keyId + "/" + scope + ", SignedHeaders=" + names
                + ", Signature=" + hex(hmac(key, toSign)));
        return out;
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmac(byte[] key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] data) {
        return HexFormat.of().formatHex(data);
    }
}
