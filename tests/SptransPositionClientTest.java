package org.circularcollider;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;

/** Verify the real adapter against deterministic HTTPS responses without sending credentials. */
public final class SptransPositionClientTest {
    private static int assertions;
    private static final ArrayDeque<Reply> replies = new ArrayDeque<>();
    private static final List<Connection> connections = new ArrayList<>();
    private static final String LINES = "[{\"cl\":10,\"lt\":\"8082\",\"tl\":10,\"sl\":1,\"tp\":\"Campus\",\"ts\":\"Metro\"},"
            + "{\"cl\":32778,\"lt\":\"8082\",\"tl\":10,\"sl\":2,\"tp\":\"Campus\",\"ts\":\"Metro\"},"
            + "{\"cl\":99,\"lt\":\"8082\",\"tl\":21,\"sl\":1}]";
    private static final String VEHICLE = "{\"p\":12345,\"py\":-23.56,\"px\":-46.72,\"ta\":\"2026-11-27T18:00:00Z\"}";
    private static class Reply {
        int status;
        String body;
        boolean cookie;
        Reply(int status, String body, boolean cookie) { this.status = status; this.body = body; this.cookie = cookie; }
    }
    private static class Connection extends HttpsURLConnection {
        final Reply reply;
        final Map<String, String> sent_headers = new HashMap<>();
        Connection(URL url, Reply reply) { super(url); this.reply = reply; }
        public void connect() { }
        public void disconnect() { }
        public boolean usingProxy() { return false; }
        public String getCipherSuite() { return "fake"; }
        public Certificate[] getLocalCertificates() { return new Certificate[0]; }
        public Certificate[] getServerCertificates() { return new Certificate[0]; }
        public void setRequestProperty(String name, String value) { sent_headers.put(name, value); }
        public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
        public int getResponseCode() { return reply.status; }
        public InputStream getInputStream() { return new ByteArrayInputStream(reply.body.getBytes(StandardCharsets.UTF_8)); }
        public Map<String, List<String>> getHeaderFields() {
            return reply.cookie ? Collections.singletonMap("Set-Cookie", Collections.singletonList("apiCredentials=fake-session; Path=/; Secure; HttpOnly")) : Collections.emptyMap();
        }
    }
    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) { throw new AssertionError(message); }
    }
    private static void reply(int status, String body) { replies.add(new Reply(status, body, false)); }
    private static void authentication() { replies.add(new Reply(200, "true", true)); }
    private static void expect_failure(SptransPositionClient client, boolean retryable) throws Exception {
        try { client.fetch("8082-10"); throw new AssertionError("Failure expected."); }
        catch (LivePositionController.Failure error) {
            check(error.retryable == retryable, "Retry policy must match the failure.");
            check(!error.getMessage().contains("fake-secret"), "Errors must not expose credentials or response text.");
        }
    }
    public static void main(String[] args) throws Exception {
        URL.setURLStreamHandlerFactory(protocol -> protocol.equals("https") ? new URLStreamHandler() {
            protected URLConnection openConnection(URL url) {
                if (replies.isEmpty()) { throw new AssertionError("Unexpected network request."); }
                Connection connection = new Connection(url, replies.remove());
                connections.add(connection);
                return connection;
            }
        } : null);
        authentication(); reply(200, LINES);
        reply(200, "{\"vs\":[" + VEHICLE + "]}"); reply(200, "{\"vs\":[]}");
        SptransPositionClient client = new SptransPositionClient("fake-secret+value");
        List<LiveVehicle> vehicles = client.fetch("8082-10");
        check(vehicles.size() == 1 && vehicles.get(0).id.equals("12345"), "Numeric vehicle identifiers must parse.");
        check(vehicles.get(0).destination.equals("Campus"), "API direction must select the correct destination.");
        check(connections.size() == 4, "Only exact route variants must be requested, in both directions.");
        check(connections.get(0).getRequestMethod().equals("POST"), "Authentication requires POST.");
        check(connections.get(0).getURL().getQuery().endsWith("fake-secret%2Bvalue"), "Tokens must be URL-encoded.");
        check(connections.get(1).sent_headers.get("Cookie").contains("apiCredentials=fake-session"), "Authentication cookies must accompany subsequent requests.");
        check(!connections.get(0).getInstanceFollowRedirects(), "Credential-bearing redirects must be disabled.");
        check(connections.get(0).getReadTimeout() > 0 && connections.get(0).getConnectTimeout() > 0, "Network operations must time out.");
        reply(401, "fake-secret"); authentication(); reply(200, "{\"vs\":[]}"); reply(200, "{\"vs\":[]}");
        check(client.fetch("8082-10").isEmpty(), "Expired sessions must reauthenticate and accept empty observations.");
        check(connections.size() == 8, "Line codes must be reused within the session.");
        reply(200, "false"); expect_failure(new SptransPositionClient("fake-secret"), false);
        reply(403, "fake-secret"); expect_failure(new SptransPositionClient("fake-secret"), false);
        reply(429, "fake-secret"); expect_failure(new SptransPositionClient("fake-secret"), true);
        reply(503, "fake-secret"); expect_failure(new SptransPositionClient("fake-secret"), true);
        reply(302, "fake-secret"); expect_failure(new SptransPositionClient("fake-secret"), false);
        reply(200, "fake-secret"); expect_failure(new SptransPositionClient("fake-secret"), true);
        authentication(); reply(200, "[]"); expect_failure(new SptransPositionClient("fake-secret"), false);
        authentication(); reply(200, "{}"); expect_failure(new SptransPositionClient("fake-secret"), true);
        List<LiveVehicle> mixed = SptransPositionClient.parse_positions("{\"vs\":[{}," + VEHICLE + "]}", "Campus");
        check(mixed.size() == 1, "Malformed vehicles must not discard valid observations.");
        try { SptransPositionClient.parse_positions("{\"vs\":[{}]}", "Campus"); throw new AssertionError(); }
        catch (org.json.JSONException expected) { assertions++; }
        SptransPositionClient stopped = new SptransPositionClient("fake-secret");
        stopped.cancel(); expect_failure(stopped, true);
        check(replies.isEmpty(), "All expected responses must be consumed.");
        System.out.println("PASS: " + assertions + " API adapter assertions.");
    }
}
