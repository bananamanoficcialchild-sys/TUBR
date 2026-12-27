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
                    // Drain any trailing split bytes (e.g. +5 TLS record header) so Linux sends FIN, not RST.
                    cli.setSoTimeout(200);
                    try {
                        while (in.read(tmp) != -1) {
                            // discard trailing bytes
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
        assertEquals("expected 51 total strategies", 51, all.size());
        int nativeCount = 0;
        for (AntiBlockStrategies.Strategy s : all) {
            for (String arg : s.getArgs()) {
                assertTrue("strategy " + s.id + " must not use -S/--md5sig",
                        !"-S".equals(arg) && !arg.startsWith("-S") && !"--md5sig".equals(arg));
                assertTrue("strategy " + s.id + " must not use -Y/--drop-sack",
                        !"-Y".equals(arg) && !arg.startsWith("-Y") && !"--drop-sack".equals(arg));
            }
            if (!s.useNativeCiadpi) {
                continue;
            }
            nativeCount++;
            int port = NativeCiadpi.restartWithArgs(s.getArgs());
            assertTrue("strategy " + s.id + " must bind cleanly (port=" + port + ")", port > 0);
            proxyClientHelloAndVerify(port, "www.youtube.com", s.id);
            proxyClientHelloAndVerify(port, "rr1---sn-4g5e6ns7.googlevideo.com", s.id);
        }
        NativeCiadpi.stop();
        assertEquals("expected 50 native strategies", 50, nativeCount);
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
        List<AntiBlockStrategies.Strategy> list = AntiBlockStrategies.all().subList(0, 8);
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
                            if (s.id.equals(list.get(6).id)) {
                                return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                        true, false, 700, 180, null, s.shortName, s.id, s.shortName, 1);
                            }
                            return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                    false, false, 0, 0, "Timeout", s.shortName, s.id, s.shortName, 1);
                        },
                        null,
                        false);
        assertTrue("r2 ok", r2.ok);
        assertEquals("r2 scanned all 8", 8, r2.testedCount);
        assertEquals("r2 picked faster #7", list.get(6).id, r2.strategyId);

        // Case 3: scanAll=true tests ALL 8 even when #1 is a fast winner, and picks the fastest overall.
        com.newtube.mobile.ui.settings.AntiBlockTester.Result r3 =
                com.newtube.mobile.ui.settings.AntiBlockTester.Policy.runMultiStrategyProbe(
                        list,
                        s -> {
                            if (s.id.equals(list.get(0).id)) {
                                return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                        true, false, 400, 300, null, s.shortName, s.id, s.shortName, 1);
                            }
                            if (s.id.equals(list.get(7).id)) {
                                return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                        true, false, 350, 900, null, s.shortName, s.id, s.shortName, 1);
                            }
                            return new com.newtube.mobile.ui.settings.AntiBlockTester.Result(
                                    false, false, 0, 0, "RST", s.shortName, s.id, s.shortName, 1);
                        },
                        null,
                        true);
        assertTrue("r3 ok", r3.ok);
        assertEquals("r3 scanned all 8", 8, r3.testedCount);
        assertEquals("r3 picked fastest #8", list.get(7).id, r3.strategyId);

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
        assertEquals("r4 tested all 8", 8, r4.testedCount);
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
        pass("testShortsHelper");
    }

    private static com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.StrategyMeasurement makeBenchMeasurement(
            String id, String name, String cat, String[] args, boolean baselineOnly,
            int passesRun, int passesOk, long webMs, long ggcMs, long maxGgcMs, long vid64Kbps,
            boolean v192Ok, long v192Kbps, String failStage, String failError) {
        com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.StrategyMeasurement m =
                new com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.StrategyMeasurement();
        m.id = id;
        m.name = name;
        m.category = cat;
        m.useNativeCiadpi = !baselineOnly;
        m.baselineOnly = baselineOnly;
        m.args = args;
        for (int i = 1; i <= passesRun; i++) {
            com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.PassSample p =
                    new com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.PassSample();
            p.passIndex = i;
            if (i <= passesOk) {
                p.ok = true;
                p.webOk = true; p.webCode = 204; p.webMs = webMs;
                p.apiOk = true; p.apiCode = 204; p.apiMs = webMs + 20;
                p.thumbOk = true; p.thumbMs = 150; p.thumbBytes = 15000; p.thumbKbps = 98;
                p.ggcPingOk = true; p.ggcPingCode = 204; p.ggcPingMs = (i == passesOk ? maxGgcMs : ggcMs);
                p.video64kOk = true; p.video64kMs = 100; p.video64kKbps = vid64Kbps;
                if (i == 1) {
                    p.video192kOk = v192Ok;
                    p.video192kMs = v192Ok ? 300 : 8000;
                    p.video192kKbps = v192Kbps;
                    p.video192kStalled = !v192Ok;
                }
            } else {
                p.ok = false;
                p.failStage = failStage;
                p.failError = failError;
            }
            m.passes.add(p);
        }
        com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.aggregate(m);
        return m;
    }

    private static void testBenchmarkScoringAndJsonExport() throws Exception {
        com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.StrategyMeasurement failed =
                makeBenchMeasurement("fail_1", "Failed Strategy", "core", new String[] { "-d1" }, false,
                        1, 0, 0, 0, 0, 0, false, 0, "video_64k", "SocketTimeoutException");
        assertEquals("failed score must be 0", 0L, failed.score);
        assertTrue("failed must not be passing", !failed.isPassing());

        com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.StrategyMeasurement flaky =
                makeBenchMeasurement("flaky_1", "Flaky Strategy", "core", new String[] { "-o1" }, false,
                        3, 1, 200, 250, 250, 400, true, 350, "ggc_ping", "IOException");
        com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.StrategyMeasurement slow =
                makeBenchMeasurement("slow_1", "Slow Reliable", "core", new String[] { "-d1", "-d3+s" }, false,
                        3, 3, 2500, 3200, 4000, 120, false, 0, null, null);
        com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.StrategyMeasurement best =
                makeBenchMeasurement("best_1", "Fast Reliable", "tlsrec_precision", new String[] { "-o1", "-r-5+se" }, false,
                        3, 3, 180, 220, 260, 650, true, 520, null, null);
        com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.StrategyMeasurement s4 =
                makeBenchMeasurement("s4", "Strat 4", "step_repeat", new String[] { "-s3:5:2+sm" }, false,
                        3, 3, 400, 450, 500, 300, true, 250, null, null);
        com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.StrategyMeasurement s5 =
                makeBenchMeasurement("s5", "Strat 5", "high_ttl_fake", new String[] { "-t8" }, false,
                        3, 3, 500, 550, 600, 280, true, 220, null, null);
        com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.StrategyMeasurement s6 =
                makeBenchMeasurement("s6", "Strat 6", "overlap_fake", new String[] { "-f-1" }, false,
                        3, 3, 700, 750, 800, 200, true, 180, null, null);
        com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.StrategyMeasurement base =
                makeBenchMeasurement("direct_doh_only", "Direct DoH-only baseline", "baseline", new String[0], true,
                        3, 3, 150, 190, 200, 900, true, 800, null, null);

        assertTrue("best beats flaky", best.score > flaky.score);
        assertTrue("best beats slow", best.score > slow.score);

        List<com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.StrategyMeasurement> input = Arrays.asList(
                failed, flaky, slow, s6, s5, s4, best, base);
        List<com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.StrategyMeasurement> sorted =
                com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.rankAndSort(input);
        assertEquals("baseline highest score first", "direct_doh_only", sorted.get(0).id);
        assertEquals("best non-baseline winner skips baseline", "best_1",
                com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.bestNonBaselineWinner(sorted).id);
        assertEquals("failed sorted last", "fail_1", sorted.get(sorted.size() - 1).id);

        com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.ReportMeta meta =
                new com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.ReportMeta();
        meta.appVersion = "1.0.12";
        meta.versionCode = 10012;
        meta.vpnActive = false;
        meta.networkTransport = "WIFI";
        meta.carrierName = "TestCarrier";
        meta.discoveredGgcHost = "rr1---sn-test.googlevideo.com";
        meta.totalCandidates = input.size();
        meta.totalDurationSec = 42;

        String json = com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.toJson(
                new com.newtube.mobile.ui.settings.AntiBlockBenchmark.Policy.BenchmarkReport(meta, sorted));
        JSONObject root = new JSONObject(json);
        JSONObject metaJson = root.getJSONObject("meta");
        assertEquals("meta vpnActive", false, metaJson.getBoolean("vpnActive"));
        assertEquals("meta networkTransport", "WIFI", metaJson.getString("networkTransport"));
        assertEquals("meta passedCount", 7, metaJson.getInt("passedCount"));
        JSONArray top5 = root.getJSONArray("top5");
        assertEquals("top5 capped at 5", 5, top5.length());
        assertEquals("top5[0] is direct_doh_only", "direct_doh_only", top5.getJSONObject(0).getString("id"));
        assertEquals("top5[1] is best_1", "best_1", top5.getJSONObject(1).getString("id"));
        JSONArray results = root.getJSONArray("results");
        assertEquals("all 8 results exported", 8, results.length());
        JSONObject bestJson = results.getJSONObject(1);
        assertEquals("best args length", 2, bestJson.getJSONArray("args").length());
        assertEquals("best passes length", 3, bestJson.getJSONArray("passes").length());
        JSONObject failJson = results.getJSONObject(7);
        assertEquals("fail stage preserved", "video_64k", failJson.getString("failStage"));
        pass("testBenchmarkScoringAndJsonExport");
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
        testAutoSuggestDecisionAndParsing();
        testSettingsTranslator();
        testShortsHelper();
        testBenchmarkScoringAndJsonExport();
        System.out.println("ALL " + passed + " TESTS PASSED.");
    }
}
