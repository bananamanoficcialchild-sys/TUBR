package com.liskovsoft.sharedutils.okhttp;

import com.newtube.mobile.ui.common.AntiBlockUpdateGate;
import com.newtube.mobile.ui.settings.AntiBlockAutoSuggest;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Dns;

/**
 * Unit and integration tests for AntiBlockSocketFactory (TLS Record-Layer Splitting + SOCKS5
 * over DoH-resolved IP), DoHResolver (RFC 1035 wire codec), NativeCiadpi (real host libciadpi.so
 * loopback proxy test), AntiBlockHook, and AntiBlockUpdateGate.
 */
public final class AntiBlockSelfTest {
    private static int passed = 0;

    private static void assertTrue(String msg, boolean cond) {
        if (!cond) {
            throw new AssertionError("FAIL: " + msg);
        }
    }

    private static void assertEquals(String msg, Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("FAIL: " + msg + " expected=" + expected + " actual=" + actual);
        }
    }

    private static void assertArrayEquals(String msg, byte[] expected, byte[] actual) {
        if (!Arrays.equals(expected, actual)) {
            throw new AssertionError("FAIL: " + msg + " expectedLen=" + expected.length + " actualLen=" + (actual == null ? -1 : actual.length));
        }
    }

    private static void pass(String name) {
        passed++;
        System.out.println("  [PASS] " + name);
    }

    private static byte[] buildSyntheticClientHello(String sniHost) {
        ByteArrayOutputStream ext = new ByteArrayOutputStream();
        byte[] hostBytes = sniHost.getBytes(StandardCharsets.US_ASCII);
        int listLen = 3 + hostBytes.length;
        int sniExtLen = 2 + listLen;
        ext.write(0x00); ext.write(0x00);
        ext.write((sniExtLen >> 8) & 0xFF); ext.write(sniExtLen & 0xFF);
        ext.write((listLen >> 8) & 0xFF); ext.write(listLen & 0xFF);
        ext.write(0x00);
        ext.write((hostBytes.length >> 8) & 0xFF); ext.write(hostBytes.length & 0xFF);
        ext.write(hostBytes, 0, hostBytes.length);
        byte[] extBytes = ext.toByteArray();

        ByteArrayOutputStream hs = new ByteArrayOutputStream();
        hs.write(0x03); hs.write(0x03);
        for (int i = 0; i < 32; i++) hs.write(i);
        hs.write(0x00); // session_id len
        hs.write(0x00); hs.write(0x02); hs.write(0x13); hs.write(0x01); // cipher_suites
        hs.write(0x01); hs.write(0x00); // compression
        hs.write((extBytes.length >> 8) & 0xFF); hs.write(extBytes.length & 0xFF);
        hs.write(extBytes, 0, extBytes.length);
        byte[] hsBody = hs.toByteArray();

        ByteArrayOutputStream rec = new ByteArrayOutputStream();
        int hsTotal = 4 + hsBody.length;
        rec.write(0x16); rec.write(0x03); rec.write(0x01);
        rec.write((hsTotal >> 8) & 0xFF); rec.write(hsTotal & 0xFF);
        rec.write(0x01);
        rec.write((hsBody.length >> 16) & 0xFF);
        rec.write((hsBody.length >> 8) & 0xFF);
        rec.write(hsBody.length & 0xFF);
        rec.write(hsBody, 0, hsBody.length);
        return rec.toByteArray();
    }

    private static final class RecordingOutputStream extends OutputStream {
        final List<byte[]> chunks = new ArrayList<>();
        final ByteArrayOutputStream all = new ByteArrayOutputStream();
        int flushes = 0;

        @Override public void write(int b) {
            chunks.add(new byte[] { (byte) b });
            all.write(b);
        }

        @Override public void write(byte[] b, int off, int len) {
            chunks.add(Arrays.copyOfRange(b, off, off + len));
            all.write(b, off, len);
        }

        @Override public void flush() {
            flushes++;
        }
    }

    private static void testTlsRecordLayerSplitting() throws Exception {
        byte[] hello = buildSyntheticClientHello("www.youtube.com");
        assertTrue("should detect TLS ClientHello", AntiBlockSocketFactory.isTlsClientHello(hello, 0, hello.length));

        byte[][] records = AntiBlockSocketFactory.splitTlsClientHelloRecords(hello, 0, hello.length);
        assertTrue("records must not be null", records != null && records.length == 2);

        for (int i = 0; i < 2; i++) {
            byte[] r = records[i];
            assertEquals("TLS handshake type", (byte) 0x16, r[0]);
            assertEquals("TLS major version", (byte) 0x03, r[1]);
            assertEquals("TLS minor version", (byte) 0x01, r[2]);
            int recLen = ((r[3] & 0xFF) << 8) | (r[4] & 0xFF);
            assertEquals("TLS record len matches body", r.length - 5, recLen);
            String recAscii = new String(r, StandardCharsets.US_ASCII);
            assertTrue("record " + i + " must not contain full youtube.com", !recAscii.contains("youtube.com"));
        }

        // Reassembled handshake payloads must match original byte-for-byte.
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        joined.write(records[0], 5, records[0].length - 5);
        joined.write(records[1], 5, records[1].length - 5);
        assertArrayEquals("reassembled handshake payload",
                Arrays.copyOfRange(hello, 5, hello.length), joined.toByteArray());

        // Stream writes both TLS records with flushes, then passes subsequent write unchanged.
        RecordingOutputStream rec = new RecordingOutputStream();
        AntiBlockSocketFactory.ClientHelloSplittingOutputStream out =
                new AntiBlockSocketFactory.ClientHelloSplittingOutputStream(new Socket(), rec);
        out.write(hello, 0, hello.length);
        assertEquals("two TLS records written", 2, rec.chunks.size());
        assertEquals("two flushes", 2, rec.flushes);

        byte[] second = new byte[] { 0x17, 0x03, 0x03, 0x00, 0x05, 1, 2, 3, 4, 5 };
        out.write(second, 0, second.length);
        assertEquals("third chunk passthrough", 3, rec.chunks.size());
        assertArrayEquals("second chunk unchanged", second, rec.chunks.get(2));
        pass("testTlsRecordLayerSplitting");
    }

    private static void testSniMidpoint() {
        String host = "www.youtube.com";
        byte[] hello = buildSyntheticClientHello(host);
        int mid = AntiBlockSocketFactory.findSniHostnameMidpoint(hello, 0, hello.length);
        String ascii = new String(hello, StandardCharsets.US_ASCII);
        int start = ascii.indexOf(host);
        assertTrue("SNI host found", start > 43);
        assertTrue("midpoint inside host: mid=" + mid + " start=" + start, mid > start && mid < start + host.length());
        pass("testSniMidpoint");
    }

    private static void testNonTlsPassthrough() throws Exception {
        byte[] http = "GET /generate_204 HTTP/1.1\r\nHost: www.youtube.com\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        assertTrue("HTTP is not ClientHello", !AntiBlockSocketFactory.isTlsClientHello(http, 0, http.length));
        RecordingOutputStream rec = new RecordingOutputStream();
        AntiBlockSocketFactory.ClientHelloSplittingOutputStream out =
                new AntiBlockSocketFactory.ClientHelloSplittingOutputStream(new Socket(), rec);
        out.write(http, 0, http.length);
        assertEquals("single chunk", 1, rec.chunks.size());
        assertEquals("no flushes", 0, rec.flushes);
        assertArrayEquals("bytes unchanged", http, rec.all.toByteArray());
        pass("testNonTlsPassthrough");
    }

    private static void testRealLoopbackTlsRecordSplit() throws Exception {
        byte[] hello = buildSyntheticClientHello("www.youtube.com");
        AtomicReference<byte[]> received = new AtomicReference<>();
        AtomicReference<Throwable> serverErr = new AtomicReference<>();

        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            int port = server.getLocalPort();
            Thread t = new Thread(() -> {
                try (Socket client = server.accept(); InputStream in = client.getInputStream()) {
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    byte[] tmp = new byte[512];
                    int n;
                    while ((n = in.read(tmp)) != -1) {
                        buf.write(tmp, 0, n);
                        if (buf.size() >= hello.length + 5) {
                            break;
                        }
                    }
                    received.set(buf.toByteArray());
                } catch (Throwable e) {
                    serverErr.set(e);
                }
            });
            t.start();

            // Disable ciadpi explicitly so we verify the pure-Java TLS Record Split fallback on loopback.
            AntiBlockSocketFactory factory = new AntiBlockSocketFactory(-1);
            try (Socket sock = factory.createSocket("127.0.0.1", port)) {
                OutputStream os = sock.getOutputStream();
                os.write(hello);
                os.flush();
            }
            t.join(5000);
        }

        if (serverErr.get() != null) {
            throw new AssertionError("Server error", serverErr.get());
        }
        byte[] raw = received.get();
        assertTrue("received 2 TLS records (+5 header bytes)", raw != null && raw.length == hello.length + 5);
        int r1Len = ((raw[3] & 0xFF) << 8) | (raw[4] & 0xFF);
        int r2Off = 5 + r1Len;
        int r2Len = ((raw[r2Off + 3] & 0xFF) << 8) | (raw[r2Off + 4] & 0xFF);
        ByteArrayOutputStream reassembled = new ByteArrayOutputStream();
        reassembled.write(raw, 5, r1Len);
        reassembled.write(raw, r2Off + 5, r2Len);
        assertArrayEquals("loopback reassembled TLS ClientHello payload",
                Arrays.copyOfRange(hello, 5, hello.length), reassembled.toByteArray());
        pass("testRealLoopbackTlsRecordSplit");
    }

    private static void testDoHWireCodec() throws Exception {
        byte[] q = DoHResolver.encodeDnsQuery("www.youtube.com", DoHResolver.QTYPE_A);
        assertTrue("query header >= 12", q.length > 12);
        assertEquals("QDCOUNT=1", 1, ((q[4] & 0xFF) << 8) | (q[5] & 0xFF));
        assertEquals("label 1 len 'www'", 3, q[12] & 0xFF);
        assertEquals("label 2 len 'youtube'", 7, q[16] & 0xFF);
        assertEquals("label 3 len 'com'", 3, q[24] & 0xFF);
        assertEquals("null terminator", 0, q[28] & 0xFF);
        assertEquals("QTYPE A", 1, ((q[29] & 0xFF) << 8) | (q[30] & 0xFF));

        // Build synthetic DNS response with compression pointer 0xC00C and two A records.
        ByteArrayOutputStream resp = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(resp);
        dos.writeShort(0x0000);
        dos.writeShort(0x8180); // QR=1, RD=1, RA=1, NOERROR
        dos.writeShort(1); // QDCOUNT
        dos.writeShort(2); // ANCOUNT
        dos.writeShort(0);
        dos.writeShort(0);
        dos.write(q, 12, q.length - 12);

        // Answer 1: compressed name 0xC00C, A, IN, TTL=5 (clamped to 30), 142.250.74.14
        dos.writeShort(0xC00C);
        dos.writeShort(1);
        dos.writeShort(1);
        dos.writeInt(5);
        dos.writeShort(4);
        dos.write(new byte[] { (byte) 142, (byte) 250, 74, 14 });

        // Answer 2: compressed name 0xC00C, A, IN, TTL=600, 142.250.74.78
        dos.writeShort(0xC00C);
        dos.writeShort(1);
        dos.writeShort(1);
        dos.writeInt(600);
        dos.writeShort(4);
        dos.write(new byte[] { (byte) 142, (byte) 250, 74, 78 });
        dos.flush();

        DoHResolver.ParsedResponse parsed = DoHResolver.parseDnsResponse(resp.toByteArray(), DoHResolver.QTYPE_A);
        assertTrue("parsed response not null", parsed != null);
        assertEquals("2 A records", 2, parsed.addresses.size());
        assertEquals("first IP", "142.250.74.14", parsed.addresses.get(0).getHostAddress());
        assertEquals("second IP", "142.250.74.78", parsed.addresses.get(1).getHostAddress());
        assertEquals("TTL clamped min 30s", 30L, parsed.ttlSeconds);
        assertTrue("IPv4 literal check", DoHResolver.isIpLiteral("1.1.1.1"));
        assertTrue("hostname is not IP literal", !DoHResolver.isIpLiteral("www.youtube.com"));
        pass("testDoHWireCodec");
    }

    private static void testNativeCiadpiLoopbackAndRestart() throws Exception {
        assertTrue("NativeCiadpi libciadpi.so must load in host tests", NativeCiadpi.isAvailable());
        int port = NativeCiadpi.ensureStarted();
        assertTrue("ciadpi bound to valid ephemeral port: " + port, port > 0 && port < 65536);

        byte[] hello = buildSyntheticClientHello("www.youtube.com");
        // Minimal valid TLS ServerHello (record hdr 5B + hs hdr 4B + version 2B + random 32B + sid_len 1B + cipher 2B + comp 1B = 47B)
        byte[] serverHello = new byte[47];
        serverHello[0] = 0x16; serverHello[1] = 0x03; serverHello[2] = 0x03;
        serverHello[3] = 0x00; serverHello[4] = 42;
        serverHello[5] = 0x02; // ServerHello
        serverHello[6] = 0x00; serverHello[7] = 0x00; serverHello[8] = 38;
        serverHello[9] = 0x03; serverHello[10] = 0x03; // legacy version
        serverHello[43] = 0x00; // session_id_len = 0 (matches ClientHello)
        serverHello[44] = 0x13; serverHello[45] = 0x01; // TLS_AES_128_GCM_SHA256
        serverHello[46] = 0x00; // compression = null

        AtomicReference<byte[]> received = new AtomicReference<>();
        AtomicReference<Throwable> serverErr = new AtomicReference<>();

        try (ServerSocket echo = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            int echoPort = echo.getLocalPort();
            Thread t = new Thread(() -> {
                try (Socket client = echo.accept();
                     InputStream in = client.getInputStream();
                     OutputStream out = client.getOutputStream()) {
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    byte[] tmp = new byte[512];
                    while (true) {
                        int n = in.read(tmp);
                        if (n < 0) break;
                        buf.write(tmp, 0, n);
                        if (isCompleteTlsHandshakeStream(buf.toByteArray(), hello.length - 5)) {
                            break;
                        }
                    }
                    byte[] captured = buf.toByteArray();
                    received.set(captured);
                    out.write(serverHello);
                    out.flush();
                } catch (Throwable e) {
                    serverErr.set(e);
                }
            });
            t.start();

            AntiBlockSocketFactory factory = AntiBlockSocketFactory.forLoopbackTest(port);
            byte[] reply = new byte[serverHello.length];
            try (Socket sock = factory.createSocket("127.0.0.1", echoPort)) {
                sock.setSoTimeout(5000);
                OutputStream os = sock.getOutputStream();
                os.write(hello);
                os.flush();
                int gotLen = 0;
                InputStream is = sock.getInputStream();
                while (gotLen < reply.length) {
                    int r = is.read(reply, gotLen, reply.length - gotLen);
                    if (r < 0) break;
                    gotLen += r;
                }
                assertEquals("ServerHello reply length", serverHello.length, gotLen);
            }
            t.join(5000);
            assertArrayEquals("ServerHello echoed intact", serverHello, reply);
        } finally {
            NativeCiadpi.stop();
        }

        if (serverErr.get() != null) {
            throw new AssertionError("Echo server error", serverErr.get());
        }
        byte[] got = received.get();
        assertTrue("ciadpi forwarded TLS data", got != null && got.length >= hello.length);
        byte[] reassembled = reassembleTlsPayload(got);
        assertArrayEquals("ciadpi-transformed TLS ClientHello payload matches original",
                Arrays.copyOfRange(hello, 5, hello.length), reassembled);
        assertTrue("ciadpi stopped cleanly", !NativeCiadpi.isRunning());

        // Verify clean restartability (optind + global params reset).
        int port2 = NativeCiadpi.ensureStarted();
        assertTrue("ciadpi restarted on valid port: " + port2, port2 > 0 && port2 < 65536);
        NativeCiadpi.stop();
        assertTrue("ciadpi stopped again cleanly", !NativeCiadpi.isRunning());
        pass("testNativeCiadpiLoopbackAndRestart");
    }

    private static boolean isCompleteTlsHandshakeStream(byte[] raw, int expectedPayloadLen) {
        int pos = 0;
        int payloadSum = 0;
        while (pos + 5 <= raw.length) {
            if (raw[pos] != 0x16) {
                return false;
            }
            int len = ((raw[pos + 3] & 0xFF) << 8) | (raw[pos + 4] & 0xFF);
            if (pos + 5 + len > raw.length) {
                return false;
            }
            payloadSum += len;
            pos += 5 + len;
        }
        return payloadSum >= expectedPayloadLen;
    }

    private static byte[] reassembleTlsPayload(byte[] raw) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int pos = 0;
        while (pos + 5 <= raw.length && raw[pos] == 0x16) {
            int len = ((raw[pos + 3] & 0xFF) << 8) | (raw[pos + 4] & 0xFF);
            if (pos + 5 + len > raw.length) {
                break;
            }
            out.write(raw, pos + 5, len);
            pos += 5 + len;
        }
        return out.toByteArray();
    }

    private static void testDynamicSocketFactoryAndDns() throws Exception {
        AntiBlockSocketFactory.DynamicAntiBlockSocketFactory df =
                new AntiBlockSocketFactory.DynamicAntiBlockSocketFactory();

        AntiBlockHook.setEnabled(false);
        try (Socket sOff = df.createSocket()) {
            assertTrue("OFF must not wrap socket", !(sOff instanceof AntiBlockSocketFactory.SplittingSocket));
        }

        AntiBlockHook.setEnabled(true);
        try (Socket sOn = df.createSocket()) {
            assertTrue("ON must wrap socket", sOn instanceof AntiBlockSocketFactory.SplittingSocket);
        }

        InetAddress stockIp = InetAddress.getByAddress(new byte[] { 10, 0, 0, 1 });
        Dns stockDns = host -> Collections.singletonList(stockIp);
        AntiBlockHook.DynamicAntiBlockDns dynDns = new AntiBlockHook.DynamicAntiBlockDns(stockDns);

        AntiBlockHook.setEnabled(false);
        assertEquals("DNS OFF delegates to stock", Collections.singletonList(stockIp), dynDns.lookup("example.com"));
        // Give async stop thread a moment before test suite exits.
        Thread.sleep(200);
        NativeCiadpi.stop();
        assertTrue("isEnabled false", !AntiBlockHook.isEnabled());
        pass("testDynamicSocketFactoryAndDns");
    }

    private static JSONObject makeBaseManifest(String pubVer, int pubCode) throws Exception {
        JSONObject root = new JSONObject();
        JSONObject pkg = new JSONObject();
        JSONArray urls = new JSONArray();
        urls.put("https://example.com/" + pubVer + ".apk");
        pkg.put("downloadUrlList", urls);
        pkg.put("downloadSize", 1000L);
        root.put("package", pkg);

        JSONObject rel = new JSONObject();
        rel.put("versionCode", pubCode);
        JSONArray cl = new JSONArray();
        cl.put("Public release " + pubVer);
        rel.put("changelog", cl);
        root.put(pubVer, rel);
        return root;
    }

    private static JSONObject attachAntiBlockRelease(JSONObject manifest, String abVer, int abCode, String hash) throws Exception {
        JSONObject pkg = manifest.getJSONObject("package");
        JSONObject ab = new JSONObject();
        ab.put("versionName", abVer);
        ab.put("versionCode", abCode);
        ab.put("antiBlockHash", hash);
        JSONArray urls = new JSONArray();
        urls.put("https://example.com/" + abVer + "-antiblock.apk");
        ab.put("downloadUrlList", urls);
        ab.put("downloadSize", 2000L);
        JSONArray cl = new JSONArray();
        cl.put("Anti-block strategy update " + abVer);
        ab.put("changelog", cl);
        pkg.put("antiblock", ab);
        return manifest;
    }

    private static void testUpdateGate() throws Exception {
        // Case 1: Normal public update visible to both OFF and ON.
        JSONObject normal = makeBaseManifest("1.17.37", 11737);
        assertEquals("normal OFF sees 11737", 11737,
                AntiBlockUpdateGate.transformManifest(normal, 11736, false).getJSONObject("1.17.37").optInt("versionCode", -1));
        assertEquals("normal ON sees 11737", 11737,
                AntiBlockUpdateGate.transformManifest(normal, 11736, true).getJSONObject("1.17.37").optInt("versionCode", -1));

        // Case 2: Nested package.antiblock with antiBlockHash (public=11737, antiblock=11738).
        JSONObject gated = attachAntiBlockRelease(makeBaseManifest("1.17.37", 11737), "1.17.38", 11738, "ab-deadbeef12345678");
        JSONObject offRes = AntiBlockUpdateGate.transformManifest(gated, 11737, false);
        assertTrue("OFF must NOT see 1.17.38", !offRes.has("1.17.38"));
        assertEquals("OFF keeps public URL", "https://example.com/1.17.37.apk",
                offRes.getJSONObject("package").optJSONArray("downloadUrlList").getString(0));

        JSONObject onRes = AntiBlockUpdateGate.transformManifest(gated, 11737, true);
        assertTrue("ON MUST see 1.17.38", onRes.has("1.17.38"));
        assertEquals("ON gets 11738 versionCode", 11738, onRes.getJSONObject("1.17.38").optInt("versionCode", -1));
        assertEquals("ON gets 1.17.38 URL", "https://example.com/1.17.38-antiblock.apk",
                onRes.getJSONObject("package").optJSONArray("downloadUrlList").getString(0));
        assertEquals("ON keeps antiBlockHash", "ab-deadbeef12345678",
                onRes.getJSONObject("package").optString("antiBlockHash", ""));

        JSONObject oldOff = AntiBlockUpdateGate.transformManifest(gated, 11735, false);
        assertTrue("older OFF user gets public 1.17.37 not 1.17.38", oldOff.has("1.17.37") && !oldOff.has("1.17.38"));

        // Case 3: Newer public release (11739) supersedes stale antiblock (11738).
        JSONObject newerPublic = attachAntiBlockRelease(makeBaseManifest("1.17.39", 11739), "1.17.38", 11738, "ab-stale");
        JSONObject onNewer = AntiBlockUpdateGate.transformManifest(newerPublic, 11737, true);
        assertTrue("ON gets newer public 1.17.39, not stale 1.17.38", onNewer.has("1.17.39") && !onNewer.has("1.17.38"));

        // Case 4: Top-level package.antiBlockOnly = true.
        JSONObject topOnly = makeBaseManifest("1.17.38", 11738);
        topOnly.getJSONObject("package").put("antiBlockOnly", true);
        topOnly.getJSONObject("package").put("antiBlockHash", "ab-toponly");
        assertEquals("top-level only OFF clamped to current", 11737,
                AntiBlockUpdateGate.transformManifest(topOnly, 11737, false).getJSONObject("1.17.38").optInt("versionCode", -1));
        assertEquals("top-level only ON sees 11738", 11738,
                AntiBlockUpdateGate.transformManifest(topOnly, 11737, true).getJSONObject("1.17.38").optInt("versionCode", -1));

        // Case 5: Empty antiBlockHash must be ignored.
        JSONObject noHash = attachAntiBlockRelease(makeBaseManifest("1.17.37", 11737), "1.17.38", 11738, "");
        assertTrue("empty hash must not promote", !AntiBlockUpdateGate.transformManifest(noHash, 11737, true).has("1.17.38"));

        pass("testUpdateGate");
    }

    private static void testAutoSuggestDecisionAndParsing() {
        assertEquals("country.is RU", "RU", AntiBlockAutoSuggest.Policy.extractCountryCode("{\"country\":\"RU\",\"ip\":\"1.2.3.4\"}"));
        assertEquals("ip-api US", "US", AntiBlockAutoSuggest.Policy.extractCountryCode("{\"countryCode\":\"US\"}"));
        assertEquals("ipwho ru lower", "RU", AntiBlockAutoSuggest.Policy.extractCountryCode("{\"country_code\":\"ru\"}"));
        assertEquals("empty JSON", null, AntiBlockAutoSuggest.Policy.extractCountryCode("{}"));
        assertEquals("null body", null, AntiBlockAutoSuggest.Policy.extractCountryCode(null));

        assertTrue("healthy RU must NOT suggest", !AntiBlockAutoSuggest.Policy.shouldSuggest(false, "RU", "ru"));
        assertTrue("slow RU IP MUST suggest", AntiBlockAutoSuggest.Policy.shouldSuggest(true, "RU", null));
        assertTrue("slow US IP must NOT suggest", !AntiBlockAutoSuggest.Policy.shouldSuggest(true, "US", "us"));
        assertTrue("non-RU IP overrides RU SIM", !AntiBlockAutoSuggest.Policy.shouldSuggest(true, "CY", "ru"));
        assertTrue("RU SIM fallback when GeoIP unreachable", AntiBlockAutoSuggest.Policy.shouldSuggest(true, null, "ru"));
        assertTrue("non-RU SIM fallback must NOT suggest", !AntiBlockAutoSuggest.Policy.shouldSuggest(true, null, "us"));

        assertTrue("unreachable is failing", AntiBlockAutoSuggest.Policy.isSlowOrFailing(false, 0, -1));
        assertTrue("3000ms latency is slow", AntiBlockAutoSuggest.Policy.isSlowOrFailing(true, 3000, 500));
        assertTrue("40 KB/s speed is slow", AntiBlockAutoSuggest.Policy.isSlowOrFailing(true, 200, 40));
        assertTrue("300ms and 500 KB/s is healthy", !AntiBlockAutoSuggest.Policy.isSlowOrFailing(true, 300, 500));

        assertTrue("browse eligible", AntiBlockAutoSuggest.Policy.isEligibleActivityName("MobileBrowseActivity"));
        assertTrue("playback eligible", AntiBlockAutoSuggest.Policy.isEligibleActivityName("MobilePlaybackActivity"));
        assertTrue("splash not eligible", !AntiBlockAutoSuggest.Policy.isEligibleActivityName("SplashActivity"));
        assertTrue("settings not eligible", !AntiBlockAutoSuggest.Policy.isEligibleActivityName("MobileSettingsActivity"));
        pass("testAutoSuggestDecisionAndParsing");
    }

    private static void testSettingsTranslator() {
        java.util.Map<String, String> ru = new java.util.HashMap<>();
        ru.put("Look & feel", "Внешний вид");
        ru.put("Appearance", "Оформление");
        ru.put("System", "Система");
        ru.put("Tubr", "Tubr");
        ru.put("Liquid Glass", "Жидкое стекло");
        ru.put("Ripples on", "Рябь вкл.");
        ru.put("On", "Вкл.");
        ru.put("Off", "Выкл.");
        ru.put("Ultra", "Ультра");
        ru.put("Checked today", "Проверено сегодня");
        ru.put("__FMT_ON_N_SHOWN", "Вкл. · показано: %1$s");
        ru.put("__FMT_PREVIEW_ALL_N", "Прослушать все звуки и вибрации (%1$s)");
        ru.put("__FMT_N_OF_5_PLACES", "Включено %1$s из 5 мест");
        ru.put("__FMT_SOUND_REACTIVE", "реагирует на звук");
        ru.put("__FMT_CHECKED_N_D_AGO", "Проверено %1$s дн. назад");
        ru.put("__FMT_PROFILE_WEEKLY", "Профиль: %1$s · %2$s (еженедельно)");
        ru.put("__FMT_DETECTED_PROCESSOR", "Процессор: %1$s (рекомендуется: %2$s)");
        ru.put("__FMT_TEMP_BATTERY", "Временно снижено до %1$s (экономия заряда).");
        ru.put("__FMT_CORES", "%1$s ядер");
        ru.put("__FMT_GB_RAM", "%1$s ГБ ОЗУ");
        ru.put("__FMT_RIPPLES_VAL", "Рябь: %1$s");
        ru.put("__FMT_ANIM_VAL", "Анимация: %1$s");
        ru.put("__FMT_LYRICS_STATS", "Вкл. · %1$s треков · %2$s%% совпадения · исправлено слов: %3$s");

        assertEquals("exact", "Внешний вид", com.newtube.mobile.ui.settings.SettingsTranslator.Policy.translateWithMap("Look & feel", ru));
        assertEquals("composite appearance", "Система · Tubr · Жидкое стекло",
                com.newtube.mobile.ui.settings.SettingsTranslator.Policy.translateWithMap("System · Tubr · Liquid Glass", ru));
        assertEquals("composite motion", "Жидкое стекло · Рябь вкл.",
                com.newtube.mobile.ui.settings.SettingsTranslator.Policy.translateWithMap("Liquid Glass · Ripples on", ru));
        assertEquals("nerd count", "Вкл. · показано: 3",
                com.newtube.mobile.ui.settings.SettingsTranslator.Policy.translateWithMap("On · 3 shown", ru));
        assertEquals("preview count", "Прослушать все звуки и вибрации (24)",
                com.newtube.mobile.ui.settings.SettingsTranslator.Policy.translateWithMap("Preview all 24 sounds & vibrations", ru));
        assertEquals("ambient 2/5", "Включено 2 из 5 мест · реагирует на звук",
                com.newtube.mobile.ui.settings.SettingsTranslator.Policy.translateWithMap("2 of 5 places on · sound-reactive", ru));
        assertEquals("yt profile", "Профиль: YouTube 2026.12 · Проверено 3 дн. назад (еженедельно)",
                com.newtube.mobile.ui.settings.SettingsTranslator.Policy.translateWithMap("Profile: YouTube 2026.12 · Checked 3d ago (weekly)", ru));
        assertEquals("diagnostics composite", "Ультра · Рябь: Вкл. · Анимация: 100%",
                com.newtube.mobile.ui.settings.SettingsTranslator.Policy.translateWithMap("Ultra · Ripples: On · Anim: 100%", ru));
        assertEquals("cpu multiline", "Процессор: Snapdragon 8 Gen 3 (рекомендуется: Ультра)\nВременно снижено до Ультра (экономия заряда).",
                com.newtube.mobile.ui.settings.SettingsTranslator.Policy.translateWithMap(
                        "Detected processor: Snapdragon 8 Gen 3 (Recommended: Ultra)\nTemporarily scaled to Ultra for Battery Saver.", ru));
        assertEquals("cpu specs", "8 ядер · @ 3.2 GHz · 12 ГБ ОЗУ",
                com.newtube.mobile.ui.settings.SettingsTranslator.Policy.translateWithMap("8 cores · @ 3.2 GHz · 12 GB RAM", ru));
        assertEquals("lyrics stats", "Вкл. · 14 треков · 96% совпадения · исправлено слов: 21",
                com.newtube.mobile.ui.settings.SettingsTranslator.Policy.translateWithMap("On · 14 tracks · 96% match · 21 words fixed", ru));
        pass("testSettingsTranslator");
    }

    private static void proxyClientHelloAndVerify(int port, String sniHost, String strategyId) throws Exception {
        byte[] hello = buildSyntheticClientHello(sniHost);
        byte[] serverHello = new byte[] {
                0x16, 0x03, 0x03, 0x00, 0x2A,
                0x02, 0x00, 0x00, 0x26,
                0x03, 0x03,
                0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
                16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31,
                0x00, 0x13, 0x01, 0x00
        };
        AtomicReference<byte[]> received = new AtomicReference<>();
        AtomicReference<Throwable> srvErr = new AtomicReference<>();
        try (ServerSocket srv = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            int targetPort = srv.getLocalPort();
            Thread t = new Thread(() -> {
                try (Socket cli = srv.accept();
                     InputStream in = cli.getInputStream();
                     OutputStream out = cli.getOutputStream()) {
                    cli.setSoTimeout(3000);
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    byte[] tmp = new byte[512];
                    while (buf.size() < hello.length - 5) {
                        int n = in.read(tmp);
                        if (n < 0) break;
                        buf.write(tmp, 0, n);
                    }
                    received.set(buf.toByteArray());
                    out.write(serverHello);
                    out.flush();
                    cli.shutdownOutput();
                    cli.setSoTimeout(200);
                    try {
                        while (in.read(tmp) != -1) {
                        }
                    } catch (Throwable ignored) {
                    }
                } catch (Throwable e) {
                    srvErr.set(e);
                }
            });
            t.start();
            AntiBlockSocketFactory sf = AntiBlockSocketFactory.forLoopbackTest(port);
            try (Socket sock = sf.createSocket("127.0.0.1", targetPort)) {
                sock.setSoTimeout(3000);
                OutputStream os = sock.getOutputStream();
                os.write(hello);
                os.flush();
                InputStream is = sock.getInputStream();
                byte[] reply = new byte[serverHello.length];
                int read = 0;
                while (read < reply.length) {
                    int n = is.read(reply, read, reply.length - read);
                    if (n < 0) break;
                    read += n;
                }
                assertEquals("strategy " + strategyId + " (" + sniHost + ") reply len", serverHello.length, read);
            }
            t.join(4000);
        }
        if (srvErr.get() != null) {
            throw new AssertionError("strategy " + strategyId + " (" + sniHost + ") server error", srvErr.get());
        }
        byte[] raw = received.get();
        assertTrue("strategy " + strategyId + " (" + sniHost + ") proxied bytes received",
                raw != null && raw.length >= hello.length - 5);
    }

    private static void testAllStrategiesParseAndProxy() throws Exception {
        assertTrue("native ciadpi must be available in host test", NativeCiadpi.isAvailable());
        List<AntiBlockStrategies.Strategy> all = AntiBlockStrategies.all();
        assertEquals("expected 5 total strategies", 5, all.size());
        assertEquals("default strategy must be step_split_dense", "step_split_dense", AntiBlockStrategies.defaultStrategy().id);
        assertEquals("removed strategy falls back to step_split_dense", "step_split_dense", AntiBlockStrategies.byId("deep_disorder").id);
        int nativeCount = 0;
        for (AntiBlockStrategies.Strategy s : all) {
            boolean hasNoIpv6 = false;
            for (String arg : s.getArgs()) {
                assertTrue("strategy " + s.id + " must not use -S/--md5sig",
                        !"-S".equals(arg) && !arg.startsWith("-S") && !"--md5sig".equals(arg));
                assertTrue("strategy " + s.id + " must not use -Y/--drop-sack",
                        !"-Y".equals(arg) && !arg.startsWith("-Y") && !"--drop-sack".equals(arg));
                if ("-X".equals(arg)) {
                    hasNoIpv6 = true;
                }
            }
            if (!s.useNativeCiadpi) {
                continue;
            }
            assertTrue("strategy " + s.id + " must include -X (IPv4-only)", hasNoIpv6);
            nativeCount++;
            int port = NativeCiadpi.restartWithArgs(s.getArgs());
            assertTrue("strategy " + s.id + " must bind cleanly (port=" + port + ")", port > 0);
            proxyClientHelloAndVerify(port, "www.youtube.com", s.id);
            proxyClientHelloAndVerify(port, "rr1---sn-4g5e6ns7.googlevideo.com", s.id);
        }
        NativeCiadpi.stop();
        assertEquals("expected 5 native strategies", 5, nativeCount);
        pass("testAllStrategiesParseAndProxy");
    }

    private static void testExtractGoogleVideoHost() {
        String raw = "{\"url\":\"https://rr1---sn-5opm-up5e.googlevideo.com/initplayback?source=youtube&oeis=1\"}";
        assertEquals("raw URL extraction",
                "rr1---sn-5opm-up5e.googlevideo.com",
                com.newtube.mobile.ui.settings.AntiBlockTester.extractGoogleVideoHost(raw));

        String encoded = "https%3A%2F%2Frr3---sn-abc.googlevideo.com x---sn-y.example.com \"https://rr12---sn-4g5e6nz7.googlevideo.com/videoplayback";
        assertEquals("encoded URL extraction",
                "rr3---sn-abc.googlevideo.com",
                com.newtube.mobile.ui.settings.AntiBlockTester.extractGoogleVideoHost(encoded));

        assertEquals("ignores non-rr host and selects valid",
                "rr12---sn-4g5e6nz7.googlevideo.com",
                com.newtube.mobile.ui.settings.AntiBlockTester.extractGoogleVideoHost(
                        "x---sn-bad.googlevideo.com https://rr12---sn-4g5e6nz7.googlevideo.com/videoplayback"));

        assertEquals("no match returns null",
                null,
                com.newtube.mobile.ui.settings.AntiBlockTester.extractGoogleVideoHost("no servers here ---sn-"));
        assertEquals("empty returns null",
                null,
                com.newtube.mobile.ui.settings.AntiBlockTester.extractGoogleVideoHost(""));
        pass("testExtractGoogleVideoHost");
    }

    private static void testDoHEndpointsAndIpv4Preferred() throws Exception {
        String[] eps = DoHResolver.getEndpoints();
        assertTrue("at least 8 DoH endpoints", eps.length >= 8);
        assertEquals("AdGuard first (RU-friendly)", "https://94.140.14.14/dns-query", eps[0]);
        int cfIdx = -1;
        for (int i = 0; i < eps.length; i++) {
            if (eps[i].contains("1.1.1.1")) {
                cfIdx = i;
                break;
            }
        }
        assertTrue("Cloudflare placed after AdGuard/Quad9/Google", cfIdx >= 6);

        InetAddress v4 = InetAddress.getByName("142.250.74.14");
        InetAddress v6 = InetAddress.getByName("2a00:1450:400e:80f::200e");
        List<InetAddress> mixed = DoHResolver.filterIpv4Preferred(Arrays.asList(v6, v4));
        assertEquals("mixed returns IPv4 only", 1, mixed.size());
        assertEquals("mixed keeps v4", v4, mixed.get(0));

        List<InetAddress> v6Only = DoHResolver.filterIpv4Preferred(Collections.singletonList(v6));
        assertEquals("IPv6-only preserved", 1, v6Only.size());
        assertEquals("keeps v6", v6, v6Only.get(0));
        pass("testDoHEndpointsAndIpv4Preferred");
    }

    private static void testMultiStrategySelectionPolicy() {
        List<AntiBlockStrategies.Strategy> list = AntiBlockStrategies.all();
        // Case 1: scanAll=false short-circuits ONLY on fast winner (>= 250 KB/s, <= 1500 ms).
        com.newtube.mobile.ui.settings.AntiBlockTester.Result r1 =
                com.newtube.mobile.ui.settings.AntiBlockTester.Policy.runMultiStrategyProbe(
                        list,
                        s -> {
                            if (s.id.equals(list.get(0).id)) {
                                return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                        false, false, 100, 0, "RST", s.shortName, s.id, s.shortName, 1);
                            }
                            return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                    true, false, 450, 350, null, s.shortName, s.id, s.shortName, 1);
                        },
                        null,
                        false);
        assertTrue("r1 ok", r1.ok);
        assertEquals("r1 picked #2", list.get(1).id, r1.strategyId);
        assertEquals("r1 short-circuited after 2", 2, r1.testedCount);

        // Case 2: scanAll=false does NOT stop early at 5 when #1 is a slow pass (60 KB/s) -> scans all 8 and picks #7.
        com.newtube.mobile.ui.settings.AntiBlockTester.Result r2 =
                com.newtube.mobile.ui.settings.AntiBlockTester.Policy.runMultiStrategyProbe(
                        list,
                        s -> {
                            if (s.id.equals(list.get(0).id)) {
                                return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                        true, false, 900, 60, null, s.shortName, s.id, s.shortName, 1);
                            }
                            if (s.id.equals(list.get(3).id)) {
                                return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                        true, false, 700, 180, null, s.shortName, s.id, s.shortName, 1);
                            }
                            return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                    false, false, 0, 0, "Timeout", s.shortName, s.id, s.shortName, 1);
                        },
                        null,
                        false);
        assertTrue("r2 ok", r2.ok);
        assertEquals("r2 scanned all 5", 5, r2.testedCount);
        assertEquals("r2 picked faster #4", list.get(3).id, r2.strategyId);

        // Case 3: scanAll=true tests ALL 8 even when #1 is a fast winner, and picks the fastest overall.
        com.newtube.mobile.ui.settings.AntiBlockTester.Result r3 =
                com.newtube.mobile.ui.settings.AntiBlockTester.Policy.runMultiStrategyProbe(
                        list,
                        s -> {
                            if (s.id.equals(list.get(0).id)) {
                                return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                        true, false, 400, 300, null, s.shortName, s.id, s.shortName, 1);
                            }
                            if (s.id.equals(list.get(4).id)) {
                                return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                        true, false, 350, 900, null, s.shortName, s.id, s.shortName, 1);
                            }
                            return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                    false, false, 0, 0, "RST", s.shortName, s.id, s.shortName, 1);
                        },
                        null,
                        true);
        assertTrue("r3 ok", r3.ok);
        assertEquals("r3 scanned all 5", 5, r3.testedCount);
        assertEquals("r3 picked fastest #5", list.get(4).id, r3.strategyId);

        // Case 4: all fail -> ok=false, testedCount=8, video CDN error prioritized over generic web error.
        com.newtube.mobile.ui.settings.AntiBlockTester.Result r4 =
                com.newtube.mobile.ui.settings.AntiBlockTester.Policy.runMultiStrategyProbe(
                        list,
                        s -> s.id.equals(list.get(2).id)
                                ? new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                        false, false, 0, 0, "Video CDN (rr1---sn-x.googlevideo.com) SocketTimeoutException", s.shortName, s.id, s.shortName, 1)
                                : new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                        false, false, 0, 0, "Web SocketTimeoutException", s.shortName, s.id, s.shortName, 1),
                        null,
                        false);
        assertTrue("r4 failed", !r4.ok);
        assertEquals("r4 tested all 5", 5, r4.testedCount);
        assertTrue("r4 preserves Video CDN error", r4.errorDetail != null && r4.errorDetail.contains("Video CDN"));

        // Case 5: fast startup (600ms, 300 KB/s) beats slow startup (8000ms, 500 KB/s) even with lower throughput.
        com.newtube.mobile.ui.settings.AntiBlockTester.Result r5 =
                com.newtube.mobile.ui.settings.AntiBlockTester.Policy.runMultiStrategyProbe(
                        list,
                        s -> {
                            if (s.id.equals(list.get(0).id)) {
                                return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                        true, false, 8000, 500, null, s.shortName, s.id, s.shortName, 1);
                            }
                            if (s.id.equals(list.get(3).id)) {
                                return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                        true, false, 600, 300, null, s.shortName, s.id, s.shortName, 1);
                            }
                            return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                    false, false, 0, 0, "RST", s.shortName, s.id, s.shortName, 1);
                        },
                        null,
                        true);
        assertTrue("r5 ok", r5.ok);
        assertEquals("r5 picked fast-startup #4 over slow #1", list.get(3).id, r5.strategyId);
        pass("testMultiStrategySelectionPolicy");
    }

    private static void testShortsHelper() throws Exception {
        // Thumbnail signatures
        assertTrue("oar2 thumb", com.newtube.mobile.ui.common.ShortsHelper.isShortsThumbnailUrl("https://i.ytimg.com/vi/abc/oar2.jpg?sqp=123"));
        assertTrue("oardefault thumb", com.newtube.mobile.ui.common.ShortsHelper.isShortsThumbnailUrl("https://i.ytimg.com/vi/abc/oardefault.jpg"));
        assertTrue("hq720_2 thumb", com.newtube.mobile.ui.common.ShortsHelper.isShortsThumbnailUrl("https://i.ytimg.com/vi/abc/hq720_2.jpg?sqp=xyz"));
        assertTrue("shorts path", com.newtube.mobile.ui.common.ShortsHelper.isShortsThumbnailUrl("https://www.youtube.com/shorts/abc123"));
        assertTrue("normal hqdefault not short", !com.newtube.mobile.ui.common.ShortsHelper.isShortsThumbnailUrl("https://i.ytimg.com/vi/abc/hqdefault.jpg"));
        assertTrue("normal hq720 not short", !com.newtube.mobile.ui.common.ShortsHelper.isShortsThumbnailUrl("https://i.ytimg.com/vi/abc/hq720.jpg"));
        assertTrue("null thumb not short", !com.newtube.mobile.ui.common.ShortsHelper.isShortsThumbnailUrl(null));

        // Badge/content type signatures
        assertTrue("SHORTS badge", com.newtube.mobile.ui.common.ShortsHelper.isShortsBadge("SHORTS"));
        assertTrue("overlay style", com.newtube.mobile.ui.common.ShortsHelper.isShortsBadge("THUMBNAIL_OVERLAY_TIME_STATUS_STYLE_SHORTS"));
        assertTrue("lockup short", com.newtube.mobile.ui.common.ShortsHelper.isShortsBadge("LOCKUP_CONTENT_TYPE_SHORT"));
        assertTrue("LIVE not short", !com.newtube.mobile.ui.common.ShortsHelper.isShortsBadge("LIVE"));
        assertTrue("duration not short", !com.newtube.mobile.ui.common.ShortsHelper.isShortsBadge("0:42"));

        // Combined Video check
        assertTrue("already short", com.newtube.mobile.ui.common.ShortsHelper.isShortVideo(true, null, null, null));
        assertTrue("alt thumb short", com.newtube.mobile.ui.common.ShortsHelper.isShortVideo(false, null, "https://i.ytimg.com/vi/x/hqdefault.jpg", "https://i.ytimg.com/vi/x/oardefault.jpg"));
        assertTrue("regular video not short", !com.newtube.mobile.ui.common.ShortsHelper.isShortVideo(false, "12:34", "https://i.ytimg.com/vi/x/hq720.jpg", null));

        // Anti-block OFF -> stock behavior (toggle sEnabled via reflection so AntiBlockHook.java stays untouched)
        java.lang.reflect.Field f = com.liskovsoft.sharedutils.okhttp.AntiBlockHook.class.getDeclaredField("sEnabled");
        f.setAccessible(true);
        boolean prev = f.getBoolean(null);
        try {
            f.setBoolean(null, false);
            assertTrue("stock does not skip extra calls", !com.newtube.mobile.ui.common.ShortsHelper.shouldSkipExtraShortsCalls());
            assertTrue("stock preloads immediately", com.newtube.mobile.ui.common.ShortsHelper.shouldPreloadAdjacentNow(2));
            assertEquals("stock buffer ms", 10000, com.newtube.mobile.ui.common.ShortsHelper.shortsBufferMs(10000, 2500));

            // Anti-block ON -> lean Shorts startup behavior
            f.setBoolean(null, true);
            assertTrue("ab skips extra calls", com.newtube.mobile.ui.common.ShortsHelper.shouldSkipExtraShortsCalls());
            assertTrue("ab defers preload while buffering", !com.newtube.mobile.ui.common.ShortsHelper.shouldPreloadAdjacentNow(2));
            assertTrue("ab preloads once READY", com.newtube.mobile.ui.common.ShortsHelper.shouldPreloadAdjacentNow(3));
            assertEquals("ab buffer ms", 2500, com.newtube.mobile.ui.common.ShortsHelper.shortsBufferMs(10000, 2500));
        } finally {
            f.setBoolean(null, prev);
        }
        // Bounded one-shot retry helpers
        com.newtube.mobile.ui.common.ShortsHelper.resetRetryStateForTest();
        assertTrue("null videoId never retried", !com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortPlayback(null));
        assertTrue("empty videoId never retried", !com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortPlayback(""));
        assertTrue("first retry allowed for short A", com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortPlayback("shortA"));
        assertTrue("immediate duplicate blocked for short A", !com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortPlayback("shortA"));
        assertTrue("retry allowed for different short B", com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortPlayback("shortB"));
        assertTrue("immediate duplicate blocked for short B", !com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortPlayback("shortB"));

        assertTrue("first feed retry allowed", com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortsFeed());
        assertTrue("second feed retry allowed", com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortsFeed());
        assertTrue("third feed retry blocked", !com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortsFeed());
        com.newtube.mobile.ui.common.ShortsHelper.clearShortsFeedRetry();
        assertTrue("feed retry allowed after clear", com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortsFeed());
        com.newtube.mobile.ui.common.ShortsHelper.resetRetryStateForTest();
        pass("testShortsHelper");
    }

    private static void testNetworkMonitorPolicy() {
        // 1. Same MegaFon cellular tower handoff -> identical sig -> no rescan
        String megafon1 = com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.buildSignature(
                "CELLULAR", false, "25002", "MegaFon", "", "", "rmnet0", "", Collections.emptyList());
        String megafon2 = com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.buildSignature(
                "CELLULAR", false, "25002", "megafon", "", "", "rmnet1", "10.1.1.1", Collections.singletonList("8.8.8.8"));
        assertEquals("same carrier handoff keeps signature", megafon1, megafon2);
        assertTrue("same carrier must not rescan",
                !com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.shouldTriggerRescan(true, megafon1, megafon2));

        // 2. Cellular -> Wi-Fi -> different sig -> rescan
        String wifiHome1 = com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.buildSignature(
                "WIFI", false, "", "", "\"HomeWiFi\"", "192.168.1.1", "wlan0", "192.168.1.1",
                Arrays.asList("8.8.8.8", "1.1.1.1"));
        String wifiHome2 = com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.buildSignature(
                "WIFI", false, "", "", "homewifi", "192.168.1.1", "wlan0", "192.168.1.1",
                Arrays.asList("1.1.1.1", "8.8.8.8"));
        assertEquals("same Wi-Fi with reordered DNS keeps signature", wifiHome1, wifiHome2);
        assertTrue("cellular to Wi-Fi must rescan",
                com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.shouldTriggerRescan(true, megafon1, wifiHome1));

        // 3. Wi-Fi A -> Wi-Fi B -> different sig -> rescan (also works when SSID is <unknown ssid>)
        String wifiCafe = com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.buildSignature(
                "WIFI", false, "", "", "\"CafeWiFi\"", "10.0.0.1", "wlan0", "10.0.0.1",
                Collections.singletonList("9.9.9.9"));
        assertTrue("Wi-Fi A to Wi-Fi B must rescan",
                com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.shouldTriggerRescan(true, wifiHome1, wifiCafe));

        String unknownA = com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.buildSignature(
                "WIFI", false, "", "", "<unknown ssid>", "192.168.0.1", "wlan0", "192.168.0.1",
                Collections.singletonList("8.8.8.8"));
        String unknownB = com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.buildSignature(
                "WIFI", false, "", "", "unknown ssid", "172.16.0.1", "wlan0", "172.16.0.1",
                Collections.singletonList("1.1.1.1"));
        assertEquals("unknown ssid stripped", "", com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.cleanSsid("<unknown ssid>"));
        assertTrue("unknown SSID Wi-Fi A vs B still distinguished",
                com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.shouldTriggerRescan(true, unknownA, unknownB));

        // 4. Carrier switch MegaFon -> MTS -> rescan
        String mts = com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.buildSignature(
                "CELLULAR", false, "25001", "MTS RUS", "", "", "rmnet0", "", Collections.emptyList());
        assertTrue("carrier switch must rescan",
                com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.shouldTriggerRescan(true, megafon1, mts));

        // 5. VPN toggle -> rescan
        String vpn = com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.buildSignature(
                "WIFI", true, "", "", "\"HomeWiFi\"", "192.168.1.1", "tun0", "10.8.0.1",
                Collections.singletonList("10.8.0.1"));
        assertTrue("VPN ON/OFF must rescan",
                com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.shouldTriggerRescan(true, wifiHome1, vpn));

        // 6. Offline / disabled / empty baseline -> never rescan
        assertTrue("disabled never rescans",
                !com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.shouldTriggerRescan(false, megafon1, wifiHome1));
        assertTrue("empty baseline records without rescan",
                !com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.shouldTriggerRescan(true, "", wifiHome1));
        assertTrue("offline never rescans",
                !com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.shouldTriggerRescan(true, wifiHome1, ""));

        // 7. Per-network strategy memory map keeps separate winners for each network and respects cap
        String map = "{}";
        map = com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.updateNetworkStrategyMap(map, megafon1, "step_split_wide", 3);
        map = com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.updateNetworkStrategyMap(map, wifiHome1, "tlsrec_end_disorder", 3);
        map = com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.updateNetworkStrategyMap(map, wifiCafe, "auto_chain", 3);
        assertEquals("MegaFon remembered", "step_split_wide",
                com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.lookupNetworkStrategy(map, megafon1));
        assertEquals("HomeWiFi remembered", "tlsrec_end_disorder",
                com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.lookupNetworkStrategy(map, wifiHome1));
        assertEquals("CafeWiFi remembered", "auto_chain",
                com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.lookupNetworkStrategy(map, wifiCafe));
        map = com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.updateNetworkStrategyMap(map, mts, "buf4500_oob_tlsrec", 3);
        assertEquals("oldest entry evicted past cap", null,
                com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.lookupNetworkStrategy(map, megafon1));
        assertEquals("newest entry retained", "buf4500_oob_tlsrec",
                com.newtube.mobile.ui.common.AntiBlockNetworkMonitor.Policy.lookupNetworkStrategy(map, mts));
        pass("testNetworkMonitorPolicy");
    }

    private static void assertClose(String msg, float expected, float actual, float eps) {
        if (Math.abs(expected - actual) > eps) {
            throw new AssertionError("FAIL: " + msg + " expected=" + expected + " actual=" + actual);
        }
    }

    private static void testLaunchLogoRays() {
        // Cardinal & diagonal outward-facing rotations (crossbar at top -> faces away from center)
        assertClose("straight UP -> 0 deg (upright T)", 0.0f,
                com.newtube.mobile.ui.common.TubrLaunchLogoHelper.outwardRotationDeg(-Math.PI / 2.0), 0.01f);
        assertClose("straight RIGHT -> 90 deg", 90.0f,
                com.newtube.mobile.ui.common.TubrLaunchLogoHelper.outwardRotationDeg(0.0), 0.01f);
        assertClose("straight DOWN -> 180 deg", 180.0f,
                com.newtube.mobile.ui.common.TubrLaunchLogoHelper.outwardRotationDeg(Math.PI / 2.0), 0.01f);
        assertClose("straight LEFT -> 270 deg", 270.0f,
                com.newtube.mobile.ui.common.TubrLaunchLogoHelper.outwardRotationDeg(Math.PI), 0.01f);
        assertClose("top-right diagonal -> 45 deg", 45.0f,
                com.newtube.mobile.ui.common.TubrLaunchLogoHelper.outwardRotationDeg(-Math.PI / 4.0), 0.01f);
        assertClose("negative angle wraps cleanly", 270.0f,
                com.newtube.mobile.ui.common.TubrLaunchLogoHelper.outwardRotationDeg(-Math.PI), 0.01f);

        // Dyadic ray doubling: power-of-two multiples of 16 so rays stay strictly collinear
        float arc = 27.0f;
        assertEquals("r=70dp -> 16 rays", 16,
                com.newtube.mobile.ui.common.TubrLaunchLogoHelper.computeRayCount(70.0f, arc));
        assertEquals("r=150dp -> 32 rays", 32,
                com.newtube.mobile.ui.common.TubrLaunchLogoHelper.computeRayCount(150.0f, arc));
        assertEquals("r=300dp -> 64 rays", 64,
                com.newtube.mobile.ui.common.TubrLaunchLogoHelper.computeRayCount(300.0f, arc));
        assertEquals("r=600dp -> 128 rays", 128,
                com.newtube.mobile.ui.common.TubrLaunchLogoHelper.computeRayCount(600.0f, arc));
        assertEquals("r=2000dp -> capped at 256 rays", 256,
                com.newtube.mobile.ui.common.TubrLaunchLogoHelper.computeRayCount(2000.0f, arc));
        pass("testLaunchLogoRays");
    }

    private static void testShortsRecoveryHelpers() {
        // isHttpForbidden
        assertTrue("null not forbidden", !com.newtube.mobile.ui.common.ShortsHelper.isHttpForbidden(null));
        assertTrue("timeout not forbidden", !com.newtube.mobile.ui.common.ShortsHelper.isHttpForbidden(new java.net.SocketTimeoutException("Read timed out")));
        assertTrue("403 msg forbidden", com.newtube.mobile.ui.common.ShortsHelper.isHttpForbidden(new RuntimeException("Response code: 403")));
        assertTrue("410 msg forbidden", com.newtube.mobile.ui.common.ShortsHelper.isHttpForbidden(new RuntimeException("HTTP 410 Gone")));
        assertTrue("nested Forbidden cause", com.newtube.mobile.ui.common.ShortsHelper.isHttpForbidden(
                new RuntimeException("outer", new IllegalStateException("Access Forbidden"))));
        // Self-referencing cause chain should terminate cleanly
        RuntimeException cyclic = new RuntimeException("benign") {
            @Override
            public synchronized Throwable getCause() {
                return this;
            }
        };
        assertTrue("cyclic benign not forbidden", !com.newtube.mobile.ui.common.ShortsHelper.isHttpForbidden(cyclic));

        // nextShortRetryAction (1 -> 2 -> 0, reset on video change and clearShortRetry)
        com.newtube.mobile.ui.common.ShortsHelper.resetRetryStateForTest();
        assertEquals("null video -> 0", 0, com.newtube.mobile.ui.common.ShortsHelper.nextShortRetryAction(null, null));
        assertEquals("empty video -> 0", 0, com.newtube.mobile.ui.common.ShortsHelper.nextShortRetryAction("", null));
        assertEquals("vid1 attempt 1 -> 1", 1, com.newtube.mobile.ui.common.ShortsHelper.nextShortRetryAction("vid1", null));
        assertEquals("vid1 attempt 2 -> 2", 2, com.newtube.mobile.ui.common.ShortsHelper.nextShortRetryAction("vid1", null));
        assertEquals("vid1 attempt 3 -> 0", 0, com.newtube.mobile.ui.common.ShortsHelper.nextShortRetryAction("vid1", null));
        assertEquals("vid2 resets -> 1", 1, com.newtube.mobile.ui.common.ShortsHelper.nextShortRetryAction("vid2", null));
        com.newtube.mobile.ui.common.ShortsHelper.clearShortRetry("vid2");
        assertEquals("vid2 after clear -> 1", 1, com.newtube.mobile.ui.common.ShortsHelper.nextShortRetryAction("vid2", null));
        assertEquals("vid2 second -> 2", 2, com.newtube.mobile.ui.common.ShortsHelper.nextShortRetryAction("vid2", null));

        // shouldRetryShortsFeed + clearShortsFeedRetry
        com.newtube.mobile.ui.common.ShortsHelper.resetRetryStateForTest();
        assertTrue("feed retry 1", com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortsFeed());
        assertTrue("feed retry 2", com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortsFeed());
        assertTrue("feed retry 3 blocked", !com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortsFeed());
        com.newtube.mobile.ui.common.ShortsHelper.clearShortsFeedRetry();
        assertTrue("feed retry after clear", com.newtube.mobile.ui.common.ShortsHelper.shouldRetryShortsFeed());
        com.newtube.mobile.ui.common.ShortsHelper.resetRetryStateForTest();

        // hasNonEmptyItems
        assertTrue("null list empty", !com.newtube.mobile.ui.common.ShortsHelper.hasNonEmptyItems(null));
        assertTrue("empty list empty", !com.newtube.mobile.ui.common.ShortsHelper.hasNonEmptyItems(java.util.Collections.emptyList()));
        assertTrue("singleton list non-empty", com.newtube.mobile.ui.common.ShortsHelper.hasNonEmptyItems(java.util.Collections.singletonList("x")));

        // Safe logging helpers must never throw on host JVM
        com.newtube.mobile.ui.common.ShortsHelper.logFeed("append", 5, "ok");
        com.newtube.mobile.ui.common.ShortsHelper.logFormatInfo("abc", true, false, false, true);
        com.newtube.mobile.ui.common.ShortsHelper.logSourceBuilt("abc", "dash");
        com.newtube.mobile.ui.common.ShortsHelper.logPlaybackState("abc", 3);
        com.newtube.mobile.ui.common.ShortsHelper.logError("player_error", "abc", new RuntimeException("boom"));
        com.newtube.mobile.ui.common.ShortsHelper.logError("null_source", "abc", null);
        pass("testShortsRecoveryHelpers");
    }

    private static void testShortsNextPreloadGate() {
        // IDLE (1) and BUFFERING (2) -> always load current Short first
        assertTrue("IDLE !loading 100% -> false", !com.newtube.mobile.ui.common.ShortsHelper.shouldPreloadNextShort(1, false, 100));
        assertTrue("BUFFERING !loading 100% -> false", !com.newtube.mobile.ui.common.ShortsHelper.shouldPreloadNextShort(2, false, 100));
        assertTrue("BUFFERING loading 50% -> false", !com.newtube.mobile.ui.common.ShortsHelper.shouldPreloadNextShort(2, true, 50));

        // STATE_READY (3) -> wait until current Short finishes loading (!isLoading) or buffered >= 95%
        assertTrue("READY loading 40% -> false", !com.newtube.mobile.ui.common.ShortsHelper.shouldPreloadNextShort(3, true, 40));
        assertTrue("READY loading 94% -> false", !com.newtube.mobile.ui.common.ShortsHelper.shouldPreloadNextShort(3, true, 94));
        assertTrue("READY loading 95% -> true", com.newtube.mobile.ui.common.ShortsHelper.shouldPreloadNextShort(3, true, 95));
        assertTrue("READY !loading 60% -> true", com.newtube.mobile.ui.common.ShortsHelper.shouldPreloadNextShort(3, false, 60));

        // STATE_ENDED (4) -> always preload next
        assertTrue("ENDED loading 0% -> true", com.newtube.mobile.ui.common.ShortsHelper.shouldPreloadNextShort(4, true, 0));

        // Safe logging helpers on host JVM
        com.newtube.mobile.ui.common.ShortsHelper.logPreloadNext(0, "loaded");
        com.newtube.mobile.ui.common.ShortsHelper.logFormatInfo("abc", false, false, false, false, true, true, "Sign in to confirm you're not a bot");
        com.newtube.mobile.ui.common.ShortsHelper.logFormatInfo("abc", true, false, false, false, false, false, null);
        pass("testShortsNextPreloadGate");
    }

    private static void testShortsOffScreenPausePolicy() throws Exception {
        // Pure decision matrix for off-screen Shorts pause
        assertTrue("bg=false visible=true screen=on unlocked -> play",
                com.newtube.mobile.ui.common.ShortsHelper.shouldPlayShortNow(false, true, true, false));
        assertTrue("bg=false visible=true screen=off unlocked -> pause",
                !com.newtube.mobile.ui.common.ShortsHelper.shouldPlayShortNow(false, true, false, false));
        assertTrue("bg=false visible=true screen=on locked -> pause",
                !com.newtube.mobile.ui.common.ShortsHelper.shouldPlayShortNow(false, true, true, true));
        assertTrue("bg=false visible=false screen=on unlocked -> pause",
                !com.newtube.mobile.ui.common.ShortsHelper.shouldPlayShortNow(false, false, true, false));
        assertTrue("bg=true visible=false screen=off locked -> play (user opted in)",
                com.newtube.mobile.ui.common.ShortsHelper.shouldPlayShortNow(true, false, false, true));

        // Preference override helpers (default OFF -> pauses when off-screen)
        com.newtube.mobile.ui.common.ShortsHelper.resetRetryStateForTest();
        assertTrue("default background Shorts is OFF",
                !com.newtube.mobile.ui.common.ShortsHelper.isBackgroundShortsEnabled(null));
        assertTrue("default pauses Short off-screen",
                com.newtube.mobile.ui.common.ShortsHelper.shouldPauseShortWhenOffScreen(null));
        com.newtube.mobile.ui.common.ShortsHelper.setBackgroundShortsForTest(false);
        assertTrue("explicit OFF pauses Short off-screen",
                com.newtube.mobile.ui.common.ShortsHelper.shouldPauseShortWhenOffScreen(null));
        com.newtube.mobile.ui.common.ShortsHelper.setBackgroundShortsForTest(true);
        assertTrue("explicit ON allows Short off-screen",
                !com.newtube.mobile.ui.common.ShortsHelper.shouldPauseShortWhenOffScreen(null));
        com.newtube.mobile.ui.common.ShortsHelper.resetRetryStateForTest();

        // Host visibility flag
        com.newtube.mobile.ui.common.ShortsHelper.setShortsHostVisible(false);
        assertTrue("host hidden -> false", !com.newtube.mobile.ui.common.ShortsHelper.isShortsHostVisible());
        com.newtube.mobile.ui.common.ShortsHelper.setShortsHostVisible(true);
        assertTrue("host visible -> true", com.newtube.mobile.ui.common.ShortsHelper.isShortsHostVisible());

        // Verify all 15 AntiBlockStrings packs have non-empty, NewTube-free shortsBgTitle & shortsBgSummary
        int packCount = 0;
        for (java.lang.reflect.Field f : com.newtube.mobile.ui.settings.AntiBlockStrings.class.getDeclaredFields()) {
            if (f.getType() == com.newtube.mobile.ui.settings.AntiBlockStrings.Pack.class) {
                f.setAccessible(true);
                com.newtube.mobile.ui.settings.AntiBlockStrings.Pack p =
                        (com.newtube.mobile.ui.settings.AntiBlockStrings.Pack) f.get(null);
                assertTrue("pack " + f.getName() + " non-null", p != null);
                assertTrue("pack " + f.getName() + " shortsBgTitle non-empty",
                        p.shortsBgTitle != null && !p.shortsBgTitle.trim().isEmpty());
                assertTrue("pack " + f.getName() + " shortsBgSummary non-empty",
                        p.shortsBgSummary != null && !p.shortsBgSummary.trim().isEmpty());
                assertTrue("pack " + f.getName() + " title no NewTube",
                        !p.shortsBgTitle.toLowerCase(java.util.Locale.ROOT).contains("newtube"));
                assertTrue("pack " + f.getName() + " summary no NewTube",
                        !p.shortsBgSummary.toLowerCase(java.util.Locale.ROOT).contains("newtube"));
                packCount++;
            }
        }
        assertEquals("all 15 AntiBlockStrings packs checked", 15, packCount);
        pass("testShortsOffScreenPausePolicy");
    }

    private static void testDeveloperUpdateGateChannel() throws Exception {
        JSONObject manifest = new JSONObject();
        JSONObject pkg = new JSONObject();
        pkg.put("downloadUrlList", new JSONArray().put("https://example.com/tubr-1.0.21.apk"));
        JSONObject ab = new JSONObject();
        ab.put("versionName", "1.0.21-ab");
        ab.put("versionCode", 10021);
        ab.put("antiBlockHash", "ab-111");
        ab.put("downloadUrlList", new JSONArray().put("https://example.com/tubr-ab.apk"));
        pkg.put("antiblock", ab);
        JSONObject dev = new JSONObject();
        dev.put("versionName", "1.0.22");
        dev.put("versionCode", 10022);
        dev.put("devHash", "dev-222");
        dev.put("downloadUrlList", new JSONArray().put("https://example.com/tubr-1.0.22.apk"));
        pkg.put("developer", dev);
        manifest.put("package", pkg);
        JSONObject pub = new JSONObject();
        pub.put("versionCode", 10021);
        pub.put("changelog", new JSONArray().put("Public"));
        manifest.put("1.0.21", pub);

        // Normal user (ab=false, dev=false): stays on 1.0.21, never sees 1.0.22
        JSONObject normalRes = AntiBlockUpdateGate.transformManifest(manifest, 10021, false, false);
        assertTrue("normal user must not see 1.0.22", !normalRes.has("1.0.22"));
        assertEquals("normal user stays on 1.0.21", 10021, normalRes.getJSONObject("1.0.21").getInt("versionCode"));

        // Anti-block user (ab=true, dev=false): never sees 1.0.22
        JSONObject abRes = AntiBlockUpdateGate.transformManifest(manifest, 10021, true, false);
        assertTrue("antiblock user must not see dev 1.0.22", !abRes.has("1.0.22"));

        // Developer user (ab=false, dev=true): sees 1.0.22!
        JSONObject devRes = AntiBlockUpdateGate.transformManifest(manifest, 10021, false, true);
        assertTrue("dev user sees 1.0.22", devRes.has("1.0.22"));
        assertEquals("dev versionCode", 10022, devRes.getJSONObject("1.0.22").getInt("versionCode"));
        assertEquals("dev hash", "dev-222", devRes.getJSONObject("package").getString("devHash"));
        assertTrue("dev downloadUrl promoted",
                devRes.getJSONObject("package").getJSONArray("downloadUrlList").getString(0).contains("1.0.22"));

        // Priority: developer > antiblock when both ON
        JSONObject bothRes = AntiBlockUpdateGate.transformManifest(manifest, 10020, true, true);
        assertTrue("developer takes priority over antiblock", bothRes.has("1.0.22"));

        // Public newer than developer -> public wins
        JSONObject manifestNewerPub = new JSONObject(manifest.toString());
        JSONObject pubNew = new JSONObject();
        pubNew.put("versionCode", 10025);
        manifestNewerPub.put("1.0.25", pubNew);
        JSONObject newerRes = AntiBlockUpdateGate.transformManifest(manifestNewerPub, 10021, true, true);
        assertTrue("older dev not promoted over newer public", !newerRes.has("1.0.22"));

        // Pattern B: developerOnly entry filtered out when dev=false
        JSONObject patB = new JSONObject();
        patB.put("package", new JSONObject());
        JSONObject dEntry = new JSONObject();
        dEntry.put("versionCode", 10022);
        dEntry.put("developerOnly", true);
        patB.put("1.0.22", dEntry);
        JSONObject pEntry = new JSONObject();
        pEntry.put("versionCode", 10021);
        patB.put("1.0.21", pEntry);
        JSONObject patBFiltered = AntiBlockUpdateGate.transformManifest(patB, 10021, false, false);
        assertTrue("pattern B dev entry removed for normal user", !patBFiltered.has("1.0.22"));
        assertTrue("pattern B public entry kept", patBFiltered.has("1.0.21"));
        pass("testDeveloperUpdateGateChannel");
    }

    private static void testNativePostConnectKernelFlags() throws Exception {
        ServerSocket echoSrv = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        int echoPort = echoSrv.getLocalPort();
        Thread echoThread = new Thread(() -> {
            try (Socket s = echoSrv.accept()) {
                InputStream in = s.getInputStream();
                OutputStream out = s.getOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    out.flush();
                }
            } catch (Exception ignored) {
            } finally {
                try { echoSrv.close(); } catch (Exception ignored) {}
            }
        }, "kernel-flag-echo");
        echoThread.setDaemon(true);
        echoThread.start();

        String[] args = new String[] {
                "ciadpi", "-i", "127.0.0.1", "-N", "-U",
                "--tubr-mss", "216", "--tubr-wclamp", "1024",
                "-r1+s", "-s0+sm"
        };
        int proxyPort = NativeCiadpi.restartWithArgs(args);
        assertTrue("nativeStart with --tubr-mss & --tubr-wclamp must succeed", proxyPort > 0);
        try (Socket sock = AntiBlockSocketFactory.forLoopbackTest(proxyPort)
                .createSocket(InetAddress.getByName("127.0.0.1"), echoPort)) {
            sock.setSoTimeout(3000);
            byte[] payload = "tubr-kernel-flag-roundtrip".getBytes(StandardCharsets.UTF_8);
            sock.getOutputStream().write(payload);
            sock.getOutputStream().flush();
            byte[] reply = new byte[payload.length];
            int got = 0;
            while (got < payload.length) {
                int r = sock.getInputStream().read(reply, got, payload.length - got);
                assertTrue("echo stream must not hit premature EOF", r > 0);
                got += r;
            }
            assertArrayEquals("echo payload matches", payload, reply);
        } finally {
            NativeCiadpi.stop();
        }
        pass("testNativePostConnectKernelFlags");
    }

    private static void testNativeProbeInboundTtl() {
        int ttl = NativeCiadpi.probeInboundTtl("127.0.0.1");
        assertTrue("probeInboundTtl returns -1 or valid TTL 1..255 (got " + ttl + ")",
                ttl == -1 || (ttl >= 1 && ttl <= 255));
        assertEquals("null IP safely returns -1", -1, NativeCiadpi.probeInboundTtl(null));
        pass("testNativeProbeInboundTtl");
    }

    private static void testPureJavaPaddingAndMultiRecord() throws Exception {
        byte[] hello = buildSyntheticClientHello("www.youtube.com");

        // RFC 7685 padding before SNI (1600B & 2600B)
        for (int pad : new int[] { 1600, 2600 }) {
            byte[] padded = AntiBlockSocketFactory.insertTlsPaddingBeforeSni(hello, 0, hello.length, pad);
            assertTrue("padded != null for " + pad, padded != null);
            assertEquals("padded length", hello.length + 4 + pad, padded.length);
            int recLen = ((padded[3] & 0xFF) << 8) | (padded[4] & 0xFF);
            assertEquals("TLS record length updated", padded.length - 5, recLen);
            int hsLen = ((padded[6] & 0xFF) << 16) | ((padded[7] & 0xFF) << 8) | (padded[8] & 0xFF);
            assertEquals("TLS handshake length updated", padded.length - 9, hsLen);
            int sniMid = AntiBlockSocketFactory.findSniHostnameMidpoint(padded, 0, padded.length);
            assertTrue("SNI pushed past " + pad + " bytes (got " + sniMid + ")", sniMid > pad);
        }

        // 5-record ClientHello split reassembles byte-for-byte
        byte[][] multi = AntiBlockSocketFactory.splitTlsClientHelloMultiRecords(hello, 0, hello.length, 5);
        assertTrue("multi records >= 3", multi != null && multi.length >= 3);
        ByteArrayOutputStream reassembled = new ByteArrayOutputStream();
        for (byte[] r : multi) {
            assertEquals("record type 0x16", (byte) 0x16, r[0]);
            int rLen = ((r[3] & 0xFF) << 8) | (r[4] & 0xFF);
            assertEquals("record header len matches", r.length - 5, rLen);
            reassembled.write(r, 5, rLen);
        }
        assertArrayEquals("5-record payload matches original ClientHello body",
                Arrays.copyOfRange(hello, 5, hello.length), reassembled.toByteArray());

        // TLS record minor version rewrite
        byte[] m04 = AntiBlockSocketFactory.rewriteTlsRecordMinor(hello, 0, hello.length, (byte) 0x04);
        byte[] m02 = AntiBlockSocketFactory.rewriteTlsRecordMinor(hello, 0, hello.length, (byte) 0x02);
        assertEquals("minor 0x04", (byte) 0x04, m04[2]);
        assertEquals("minor 0x02", (byte) 0x02, m02[2]);
        assertEquals("original untouched", (byte) 0x01, hello[2]);
        pass("testPureJavaPaddingAndMultiRecord");
    }

    private static void testDnsOverTcpFallback() throws Exception {
        ServerSocket dnsSrv = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        int port = dnsSrv.getLocalPort();
        Thread t = new Thread(() -> {
            try (Socket s = dnsSrv.accept()) {
                java.io.DataInputStream dis = new java.io.DataInputStream(s.getInputStream());
                int qlen = dis.readUnsignedShort();
                byte[] q = new byte[qlen];
                dis.readFully(q);
                // Build minimal DNS A response pointing to 142.250.74.14
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                baos.write(q[0]); baos.write(q[1]);
                baos.write(0x81); baos.write(0x80); // flags QR=1, RD=1, RA=1, NOERROR
                baos.write(0x00); baos.write(0x01); // QDCOUNT=1
                baos.write(0x00); baos.write(0x01); // ANCOUNT=1
                baos.write(0x00); baos.write(0x00);
                baos.write(0x00); baos.write(0x00);
                baos.write(q, 12, qlen - 12); // echo question
                baos.write(0xC0); baos.write(0x0C); // name pointer to offset 12
                baos.write(0x00); baos.write(0x01); // TYPE A
                baos.write(0x00); baos.write(0x01); // CLASS IN
                baos.write(0x00); baos.write(0x00); baos.write(0x00); baos.write(0x3C); // TTL 60
                baos.write(0x00); baos.write(0x04); // RDLENGTH 4
                baos.write(142); baos.write(250); baos.write(74); baos.write(14);
                byte[] resp = baos.toByteArray();
                DataOutputStream dos = new DataOutputStream(s.getOutputStream());
                dos.writeShort(resp.length);
                dos.write(resp);
                dos.flush();
            } catch (Exception ignored) {
            } finally {
                try { dnsSrv.close(); } catch (Exception ignored) {}
            }
        }, "mock-tcp-dns");
        t.setDaemon(true);
        t.start();

        byte[] query = DoHResolver.encodeDnsQuery("www.youtube.com", DoHResolver.QTYPE_A);
        byte[] resp = DoHResolver.queryDnsOverTcp("127.0.0.1", port, query, 2000);
        DoHResolver.ParsedResponse parsed = DoHResolver.parseDnsResponse(resp, DoHResolver.QTYPE_A);
        assertTrue("TCP DNS response parsed", parsed != null && parsed.addresses.size() == 1);
        assertEquals("TCP DNS IPv4 answer", "142.250.74.14", parsed.addresses.get(0).getHostAddress());
        pass("testDnsOverTcpFallback");
    }

    private static void testBenchmarkCatalogParsesInNativeCiadpi() throws Exception {
        // Verify AutoTTL calculation
        assertEquals("inTtl=56 -> hops=8 -> autoTtl=7", 7,
                com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.computeAutoTtl(56));
        assertEquals("inTtl=118 -> hops=10 -> autoTtl=9", 9,
                com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.computeAutoTtl(118));
        assertEquals("invalid inTtl=0 -> -1", -1,
                com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.computeAutoTtl(0));

        List<com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.Candidate> candidates =
                com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.buildCandidates(4);
        assertTrue("expected >= 80 candidates, got " + candidates.size(), candidates.size() >= 80);

        // Verify unique IDs and that every native ciadpi candidate parses & binds cleanly on host libciadpi.so
        java.util.Set<String> seenIds = new java.util.HashSet<>();
        int nativeChecked = 0;
        for (com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.Candidate c : candidates) {
            assertTrue("duplicate candidate id: " + c.id, seenIds.add(c.id));
            if (c.useNative) {
                if ("kernel_drop_sack_probe".equals(c.id)) {
                    // -Y may require CAP_NET_RAW/SELinux on some hosts; still attempt cleanly without crashing.
                    NativeCiadpi.restartWithArgs(c.getFullCiadpiArgs());
                    NativeCiadpi.stop();
                    continue;
                }
                int port = NativeCiadpi.restartWithArgs(c.getFullCiadpiArgs());
                try {
                    assertTrue("ciadpi failed to parse candidate '" + c.id + "' args="
                            + Arrays.toString(c.getExtraArgs()), port > 0);
                } finally {
                    NativeCiadpi.stop();
                }
                nativeChecked++;
            }
        }
        assertTrue("verified >= 70 native candidates, got " + nativeChecked, nativeChecked >= 70);

        // Verify JSON report generation
        String json = com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.buildReportJson(
                new JSONObject().put("totalCandidates", candidates.size()),
                new JSONObject().put("tspuDiagnosis", "TEST"),
                Collections.emptyList());
        assertTrue("report contains schemaVersion 2",
                json.contains("\"schemaVersion\": 2") || json.contains("\"schemaVersion\":2"));
        pass("testBenchmarkCatalogParsesInNativeCiadpi (" + nativeChecked + " native parsed OK)");
    }

    private static void testDeveloperAndBenchmarkStringsAll15Packs() throws Exception {
        int packCount = 0;
        for (java.lang.reflect.Field f : com.newtube.mobile.ui.settings.AntiBlockStrings.class.getDeclaredFields()) {
            if (f.getType() == com.newtube.mobile.ui.settings.AntiBlockStrings.Pack.class) {
                f.setAccessible(true);
                com.newtube.mobile.ui.settings.AntiBlockStrings.Pack p =
                        (com.newtube.mobile.ui.settings.AntiBlockStrings.Pack) f.get(null);
                String n = f.getName();
                assertTrue(n + " devUpdatesTitle", p.devUpdatesTitle != null && !p.devUpdatesTitle.trim().isEmpty());
                assertTrue(n + " devUpdatesSummary", p.devUpdatesSummary != null && !p.devUpdatesSummary.trim().isEmpty());
                assertTrue(n + " benchRowTitle", p.benchRowTitle != null && !p.benchRowTitle.trim().isEmpty());
                assertTrue(n + " benchRowSummary", p.benchRowSummary != null && !p.benchRowSummary.trim().isEmpty());
                assertTrue(n + " benchDialogTitle", p.benchDialogTitle != null && !p.benchDialogTitle.trim().isEmpty());
                assertTrue(n + " benchConfirmMsg", p.benchConfirmMsg != null && !p.benchConfirmMsg.trim().isEmpty());
                assertTrue(n + " benchStart", p.benchStart != null && !p.benchStart.trim().isEmpty());
                assertTrue(n + " benchRunningFmt", p.benchRunningFmt != null && !p.benchRunningFmt.trim().isEmpty());
                assertTrue(n + " benchDoneTitle", p.benchDoneTitle != null && !p.benchDoneTitle.trim().isEmpty());
                assertTrue(n + " benchShare", p.benchShare != null && !p.benchShare.trim().isEmpty());
                assertTrue(n + " benchApplyBest", p.benchApplyBest != null && !p.benchApplyBest.trim().isEmpty());
                // Format specifier check
                String formatted = String.format(java.util.Locale.ROOT, p.benchRunningFmt, 1, 80, 3, "test");
                assertTrue(n + " benchRunningFmt renders", formatted.contains("1") && formatted.contains("80") && formatted.contains("test"));
                assertTrue(n + " devUpdatesTitle no NewTube", !p.devUpdatesTitle.toLowerCase(java.util.Locale.ROOT).contains("newtube"));
                packCount++;
            }
        }
        assertEquals("all 15 packs checked for dev+benchmark strings", 15, packCount);
        pass("testDeveloperAndBenchmarkStringsAll15Packs");
    }

    public static void main(String[] args) throws Exception {
        System.out.println("Running AntiBlockSelfTest...");
        testTlsRecordLayerSplitting();
        testSniMidpoint();
        testNonTlsPassthrough();
        testRealLoopbackTlsRecordSplit();
        testDoHWireCodec();
        testNativeCiadpiLoopbackAndRestart();
        testAllStrategiesParseAndProxy();
        testExtractGoogleVideoHost();
        testDoHEndpointsAndIpv4Preferred();
        testMultiStrategySelectionPolicy();
        testDynamicSocketFactoryAndDns();
        testUpdateGate();
        testDeveloperUpdateGateChannel();
        testNativePostConnectKernelFlags();
        testNativeProbeInboundTtl();
        testPureJavaPaddingAndMultiRecord();
        testDnsOverTcpFallback();
        testBenchmarkCatalogParsesInNativeCiadpi();
        testDeveloperAndBenchmarkStringsAll15Packs();
        testAutoSuggestDecisionAndParsing();
        testSettingsTranslator();
        testShortsHelper();
        testShortsRecoveryHelpers();
        testShortsNextPreloadGate();
        testShortsOffScreenPausePolicy();
        testNetworkMonitorPolicy();
        testLaunchLogoRays();
        System.out.println("ALL " + passed + " TESTS PASSED.");
    }
}
