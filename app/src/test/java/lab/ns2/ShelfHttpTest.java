package lab.ns2;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import org.json.JSONObject;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static java.nio.charset.StandardCharsets.UTF_8;
import static lab.ns2.Records.obj;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ShelfHttpTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private SampleShelf shelf;
    private LabServer web;
    private String sid;
    private final byte[] script = "abcdefghij".getBytes(UTF_8);

    @Before public void start() throws Exception {
        shelf = new SampleShelf(folder.newFolder());
        LabServer.Assets assets = new LabServer.Assets() {
            public InputStream open(String name) throws IOException {
                if (!name.equals("reader.js")) throw new FileNotFoundException(name);
                return new ByteArrayInputStream(script);
            }
            public long size(String name) { return script.length; }
        };
        web = new LabServer(assets, new Records(folder.newFolder()), obj(), 0, true, shelf.library);
        sid = new JSONObject(request("GET /api/ping", "", "", 200)).getString("session");
    }

    @After public void stop() {
        if (web != null) web.close();
    }

    // Use a new loopback socket for each request, matching the console's connection lifecycle.
    private String request(String line, String headers, String body, int status, String... expected)
            throws IOException {
        try (Socket client = new Socket()) {
            client.connect(new InetSocketAddress("127.0.0.1", web.port), 5000);
            client.setSoTimeout(5000);
            String head = line + " HTTP/1.1\r\nHost: 127.0.0.1:" + web.port + "\r\n";
            if (!body.isEmpty()) head += "Content-Length: " + body.getBytes(UTF_8).length + "\r\n";
            client.getOutputStream().write((head + headers + "\r\n" + body).getBytes(UTF_8));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = client.getInputStream().read(buffer)) != -1) bytes.write(buffer, 0, count);
            String[] response = bytes.toString("UTF-8").split("\r\n\r\n", 2);
            assertEquals(line, 2, response.length);
            assertTrue(response[0], response[0].startsWith("HTTP/1.1 " + status + " "));
            assertTrue(response[0].contains("\r\nCache-Control: no-store, no-cache, must-revalidate, max-age=0"));
            assertTrue(response[0].contains("\r\nPragma: no-cache"));
            for (String header : expected) assertTrue(header, response[0].contains("\r\n" + header));
            return response[1];
        }
    }

    private JSONObject api(JSONObject body, int status) throws Exception {
        return new JSONObject(request("POST /api/shelf", "X-Lab: " + sid + "\r\n", body.toString(), status));
    }

    @Test public void joinPlanDisplayRetryAndLeaveRoundTripThroughRealServer() throws Exception {
        JSONObject join = obj("op", "join", "run", 1);
        String id = api(join, 200).getString("id");
        assertEquals(id, api(join, 200).getString("id"));
        JSONObject plan = shelf.plan(1, 7).put("op", "plan").put("id", id);
        assertEquals(7, api(plan, 200).getInt("page"));
        assertEquals(0, shelf.library.revision(shelf.book));
        JSONObject shown = shelf.display(1, 7).put("op", "display").put("id", id);
        JSONObject saved = api(shown, 200);
        assertTrue(saved.getBoolean("saved"));
        assertEquals(1, saved.getLong("rev"));
        assertEquals(1, api(shown, 200).getLong("rev"));
        JSONObject view = api(obj("op", "view", "id", id), 200).getJSONArray("books").getJSONObject(0);
        assertEquals(7, view.getJSONObject("last").getInt("page"));
        assertFalse(view.has("path"));
        assertTrue(api(obj("op", "leave", "id", id), 200).getBoolean("ok"));
        assertTrue(api(shown, 409).getBoolean("expired"));
        assertEquals(1, shelf.reopen().revision(shelf.book));
    }

    @Test public void staticRangesHeadAndErrorsNeverBecomeCacheable() throws Exception {
        String range = "Range: bytes=3-5\r\n";
        assertEquals("def", request("GET /reader.js", range, "", 206,
                "Content-Length: 3", "Content-Range: bytes 3-5/10"));
        assertEquals("", request("HEAD /reader.js", range, "", 206,
                "Content-Length: 3", "Content-Range: bytes 3-5/10"));
        request("GET /reader.js", "Range: bytes=10-\r\n", "", 416, "Content-Range: bytes */10");
        request("GET /unlisted.js", "", "", 404);
    }

    @Test public void rejectedRequestsDoNotCreateSessionsOrChangeProgress() throws Exception {
        String auth = "X-Lab: " + sid + "\r\n";
        String join = obj("op", "join", "run", 1).toString();
        request("POST /api/shelf", "", join, 409);
        request("POST /api/shelf", "X-Lab: old\r\n", join, 409);
        request("POST /api/shelf", auth + "Origin: http://other.invalid\r\n", join, 403);
        request("POST /api/shelf", auth, "", 411);
        request("POST /api/shelf", auth + "Content-Length: 65537\r\n", "", 413);
        request("POST /api/shelf", auth, "{", 400);
        request("POST /api/shelf", auth, "null", 400);
        assertTrue(web.hub.clients.isEmpty());
        assertEquals(0, shelf.library.revision(shelf.book));
    }
}
