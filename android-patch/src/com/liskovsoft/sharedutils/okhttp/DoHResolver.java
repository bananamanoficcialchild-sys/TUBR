package com.liskovsoft.sharedutils.okhttp;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.SocketFactory;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import okhttp3.Dns;

/**
 * Encrypted DNS-over-HTTPS (RFC 8484) resolver with hedged parallel failover, DPI-protected
 * TLS transport (active ciadpi / TLS record-layer split), DNS-over-TLS (RFC 7858 TCP:853)
 * fallback, and strict IPv4-first filtering to prevent broken IPv6 leaks on Russian networks.
 *
 * <p>Endpoint order prioritizes resolvers that remain reachable in Russia (AdGuard, Quad9,
 * Google, Mullvad) ahead of Cloudflare (often throttled/blocked in 2026).
 */
public final class DoHResolver implements Dns {
    static final int QTYPE_A = 1;
    static final int QTYPE_AAAA = 28;
    private static final int MAX_CACHE_ENTRIES = 256;
    private static final long MIN_TTL_MS = 30_000L;
    private static final long MAX_TTL_MS = 300_000L;
    private static final int CONNECT_TIMEOUT_MS = 1_200;
    private static final int READ_TIMEOUT_MS = 1_500;
    private static final int DOT_TIMEOUT_MS = 1_800;
    private static final int DOT_PORT = 853;
    private static final int TCP_DNS_PORT = 53;
    private static final int TCP_DNS_TIMEOUT_MS = 1_800;
    private static final int MAX_RESPONSE_BYTES = 16_384;
    private static final int RACE_BATCH_SIZE = 3;

    private static final String[] DOH_ENDPOINTS = {
            "https://94.140.14.14/dns-query",
            "https://94.140.15.15/dns-query",
            "https://9.9.9.9/dns-query",
            "https://149.112.112.112/dns-query",
            "https://8.8.8.8/dns-query",
            "https://8.8.4.4/dns-query",
            "https://194.242.2.2/dns-query",
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
    };

    private static final String[] DOT_SERVERS = {
            "94.140.14.14",
            "9.9.9.9",
            "8.8.8.8",
            "1.1.1.1",
    };

    private static final String[] TCP_DNS_SERVERS = {
            "94.140.14.14",
            "9.9.9.9",
            "8.8.8.8",
            "1.1.1.1",
    };

    private static final ExecutorService RACE_POOL = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "doh-race");
        t.setDaemon(true);
        return t;
    });

    private static final SSLSocketFactory DOH_SSL_FACTORY = createSplittingSslFactory();
    private static final AtomicInteger sPreferredEndpoint = new AtomicInteger(0);
    private static volatile boolean sPreferredConfirmed = false;

    private static final class CacheEntry {
        final List<InetAddress> addresses;
        final long expiresAtMs;

        CacheEntry(List<InetAddress> addresses, long expiresAtMs) {
            this.addresses = addresses;
            this.expiresAtMs = expiresAtMs;
        }
    }

    static final class ParsedResponse {
        final List<InetAddress> addresses;
        final long ttlSeconds;

        ParsedResponse(List<InetAddress> addresses, long ttlSeconds) {
            this.addresses = addresses;
            this.ttlSeconds = ttlSeconds;
        }
    }

    private static final class EndpointResult {
        final int index;
        final ParsedResponse parsed;

        EndpointResult(int index, ParsedResponse parsed) {
            this.index = index;
            this.parsed = parsed;
        }
    }

    /**
     * SSLSocketFactory wrapper that layers TLS over AntiBlockSocketFactory (active ciadpi or
     * pure-Java TLS record splitting) so DoH/DoT handshakes themselves resist DPI throttling.
     */
    private static final class SplittingSSLSocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory mBase;
        private final SocketFactory mTcpFactory;

        SplittingSSLSocketFactory(SSLSocketFactory base, SocketFactory tcpFactory) {
            mBase = base;
            mTcpFactory = tcpFactory;
        }

        @Override
        public String[] getDefaultCipherSuites() {
            return mBase.getDefaultCipherSuites();
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return mBase.getSupportedCipherSuites();
        }

        @Override
        public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            return mBase.createSocket(s, host, port, autoClose);
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            Socket tcp = mTcpFactory.createSocket(host, port);
            return wrapTls(tcp, host, port);
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            Socket tcp = mTcpFactory.createSocket(host, port, localHost, localPort);
            return wrapTls(tcp, host, port);
        }

        @Override
        public Socket createSocket(InetAddress host, int port) throws IOException {
            Socket tcp = mTcpFactory.createSocket(host, port);
            return wrapTls(tcp, host.getHostAddress(), port);
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            Socket tcp = mTcpFactory.createSocket(address, port, localAddress, localPort);
            return wrapTls(tcp, address.getHostAddress(), port);
        }

        private Socket wrapTls(Socket tcp, String host, int port) throws IOException {
            try {
                return mBase.createSocket(tcp, host, port, true);
            } catch (IOException e) {
                try {
                    tcp.close();
                } catch (IOException ignored) {
                }
                throw e;
            }
        }
    }

    private static SSLSocketFactory createSplittingSslFactory() {
        try {
            SSLSocketFactory base = (SSLSocketFactory) SSLSocketFactory.getDefault();
            return new SplittingSSLSocketFactory(base, new AntiBlockSocketFactory());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private final Dns mFallbackDns;
    private final ConcurrentHashMap<String, CacheEntry> mCache = new ConcurrentHashMap<>();

    public DoHResolver(Dns fallbackDns) {
        mFallbackDns = fallbackDns != null ? fallbackDns : Dns.SYSTEM;
    }

    static String[] getEndpoints() {
        return Arrays.copyOf(DOH_ENDPOINTS, DOH_ENDPOINTS.length);
    }

    public void clearCache() {
        mCache.clear();
        sPreferredConfirmed = false;
    }

    public static List<InetAddress> filterIpv4Preferred(List<InetAddress> addrs) {
        if (addrs == null || addrs.isEmpty()) {
            return addrs;
        }
        List<InetAddress> v4 = new ArrayList<>(addrs.size());
        for (InetAddress a : addrs) {
            if (a instanceof Inet4Address) {
                v4.add(a);
            }
        }
        return v4.isEmpty() ? addrs : v4;
    }

    @Override
    public List<InetAddress> lookup(String hostname) throws UnknownHostException {
        if (hostname == null || hostname.isEmpty()) {
            throw new UnknownHostException("Empty hostname");
        }
        String normalized = hostname.trim();
        if (isIpLiteral(normalized)) {
            return Collections.singletonList(InetAddress.getByName(normalized));
        }

        String key = normalized.toLowerCase();
        long now = System.currentTimeMillis();
        CacheEntry cached = mCache.get(key);
        if (cached != null && now < cached.expiresAtMs && !cached.addresses.isEmpty()) {
            return cached.addresses;
        }

        // Prefer IPv4 (A records) to avoid un-bypassed/broken IPv6 routes on Russian networks.
        ParsedResponse parsed = queryWithFailover(key, QTYPE_A);
        if (parsed == null || parsed.addresses.isEmpty()) {
            parsed = queryDoTWithFailover(key, QTYPE_A);
        }
        if (parsed == null || parsed.addresses.isEmpty()) {
            parsed = queryTcpDnsWithFailover(key, QTYPE_A);
        }
        if (parsed == null || parsed.addresses.isEmpty()) {
            parsed = queryWithFailover(key, QTYPE_AAAA);
        }

        if (parsed != null && !parsed.addresses.isEmpty()) {
            long ttlMs = Math.max(MIN_TTL_MS, Math.min(MAX_TTL_MS, parsed.ttlSeconds * 1000L));
            List<InetAddress> unmod = Collections.unmodifiableList(filterIpv4Preferred(parsed.addresses));
            if (mCache.size() >= MAX_CACHE_ENTRIES) {
                mCache.clear();
            }
            mCache.put(key, new CacheEntry(unmod, now + ttlMs));
            return unmod;
        }

        // Fall back to configured resolver (Google UDP DNS), then system DNS — IPv4 preferred.
        try {
            List<InetAddress> fb = mFallbackDns.lookup(normalized);
            if (fb != null && !fb.isEmpty()) {
                return filterIpv4Preferred(fb);
            }
        } catch (UnknownHostException ignored) {
        }
        return filterIpv4Preferred(Dns.SYSTEM.lookup(normalized));
    }

    private ParsedResponse queryWithFailover(String host, int qtype) {
        byte[] query;
        try {
            query = encodeDnsQuery(host, qtype);
        } catch (IOException e) {
            return null;
        }

        int n = DOH_ENDPOINTS.length;
        int preferred = Math.abs(sPreferredEndpoint.get()) % n;

        // 1. Fast path only once an endpoint is confirmed on the current network.
        if (sPreferredConfirmed) {
            try {
                byte[] resp = postDnsMessage(DOH_ENDPOINTS[preferred], query);
                ParsedResponse parsed = parseDnsResponse(resp, qtype);
                if (parsed != null && !parsed.addresses.isEmpty()) {
                    return parsed;
                }
            } catch (IOException ignored) {
                sPreferredConfirmed = false;
            }
        }

        // 2. Hedged race in parallel batches of 3 to avoid serial cold-start stalls.
        List<Integer> remaining = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            remaining.add((preferred + i) % n);
        }

        for (int start = 0; start < remaining.size(); start += RACE_BATCH_SIZE) {
            int end = Math.min(remaining.size(), start + RACE_BATCH_SIZE);
            CompletionService<EndpointResult> ecs = new ExecutorCompletionService<>(RACE_POOL);
            List<Future<EndpointResult>> futures = new ArrayList<>(end - start);
            for (int i = start; i < end; i++) {
                final int idx = remaining.get(i);
                futures.add(ecs.submit(() -> {
                    byte[] resp = postDnsMessage(DOH_ENDPOINTS[idx], query);
                    ParsedResponse parsed = parseDnsResponse(resp, qtype);
                    if (parsed != null && !parsed.addresses.isEmpty()) {
                        return new EndpointResult(idx, parsed);
                    }
                    return null;
                }));
            }

            EndpointResult winner = null;
            for (int i = 0; i < futures.size(); i++) {
                try {
                    Future<EndpointResult> f = ecs.take();
                    EndpointResult r = f.get();
                    if (r != null && r.parsed != null && !r.parsed.addresses.isEmpty()) {
                        winner = r;
                        break;
                    }
                } catch (Exception ignored) {
                }
            }
            for (Future<EndpointResult> f : futures) {
                if (!f.isDone()) {
                    f.cancel(true);
                }
            }
            if (winner != null) {
                sPreferredEndpoint.set(winner.index);
                sPreferredConfirmed = true;
                return winner.parsed;
            }
        }
        return null;
    }

    private ParsedResponse queryDoTWithFailover(String host, int qtype) {
        byte[] query;
        try {
            query = encodeDnsQuery(host, qtype);
        } catch (IOException e) {
            return null;
        }
        CompletionService<ParsedResponse> ecs = new ExecutorCompletionService<>(RACE_POOL);
        List<Future<ParsedResponse>> futures = new ArrayList<>(DOT_SERVERS.length);
        for (final String server : DOT_SERVERS) {
            futures.add(ecs.submit(() -> {
                byte[] resp = queryDnsOverTls(server, query);
                ParsedResponse parsed = parseDnsResponse(resp, qtype);
                return (parsed != null && !parsed.addresses.isEmpty()) ? parsed : null;
            }));
        }
        ParsedResponse winner = null;
        for (int i = 0; i < futures.size(); i++) {
            try {
                ParsedResponse r = ecs.take().get();
                if (r != null) {
                    winner = r;
                    break;
                }
            } catch (Exception ignored) {
            }
        }
        for (Future<ParsedResponse> f : futures) {
            if (!f.isDone()) {
                f.cancel(true);
            }
        }
        return winner;
    }

    private static byte[] queryDnsOverTls(String serverIp, byte[] query) throws IOException {
        return queryDnsOverTls(serverIp, query, DOT_TIMEOUT_MS);
    }

    private ParsedResponse queryTcpDnsWithFailover(String host, int qtype) {
        byte[] query;
        try {
            query = encodeDnsQuery(host, qtype);
        } catch (IOException e) {
            return null;
        }
        CompletionService<ParsedResponse> ecs = new ExecutorCompletionService<>(RACE_POOL);
        List<Future<ParsedResponse>> futures = new ArrayList<>(TCP_DNS_SERVERS.length);
        for (final String server : TCP_DNS_SERVERS) {
            futures.add(ecs.submit(() -> {
                byte[] resp = queryDnsOverTcp(server, TCP_DNS_PORT, query, TCP_DNS_TIMEOUT_MS);
                ParsedResponse parsed = parseDnsResponse(resp, qtype);
                return (parsed != null && !parsed.addresses.isEmpty()) ? parsed : null;
            }));
        }
        ParsedResponse winner = null;
        for (int i = 0; i < futures.size(); i++) {
            try {
                ParsedResponse r = ecs.take().get();
                if (r != null) {
                    winner = r;
                    break;
                }
            } catch (Exception ignored) {
            }
        }
        for (Future<ParsedResponse> f : futures) {
            if (!f.isDone()) {
                f.cancel(true);
            }
        }
        return winner;
    }

    static byte[] queryDnsOverTcp(String serverIp, int port, byte[] query, int timeoutMs) throws IOException {
        try (Socket tcp = new Socket()) {
            tcp.setSoTimeout(timeoutMs);
            tcp.connect(new InetSocketAddress(serverIp, port), timeoutMs);
            tcp.setTcpNoDelay(true);
            DataOutputStream dos = new DataOutputStream(tcp.getOutputStream());
            dos.writeShort(query.length);
            dos.write(query);
            dos.flush();

            DataInputStream dis = new DataInputStream(tcp.getInputStream());
            int respLen = dis.readUnsignedShort();
            if (respLen <= 0 || respLen > MAX_RESPONSE_BYTES) {
                throw new IOException("Invalid TCP DNS response length: " + respLen);
            }
            byte[] resp = new byte[respLen];
            dis.readFully(resp);
            return resp;
        }
    }

    public static List<InetAddress> probeDohEndpoint(String endpointUrl, String host, int qtype, int timeoutMs) throws IOException {
        byte[] query = encodeDnsQuery(host, qtype);
        byte[] resp = postDnsMessage(endpointUrl, query, timeoutMs, timeoutMs);
        ParsedResponse parsed = parseDnsResponse(resp, qtype);
        return parsed != null ? parsed.addresses : Collections.emptyList();
    }

    public static List<InetAddress> probeDotServer(String serverIp, String host, int qtype, int timeoutMs) throws IOException {
        byte[] query = encodeDnsQuery(host, qtype);
        byte[] resp = queryDnsOverTls(serverIp, query, timeoutMs);
        ParsedResponse parsed = parseDnsResponse(resp, qtype);
        return parsed != null ? parsed.addresses : Collections.emptyList();
    }

    public static List<InetAddress> probeTcpDnsServer(String serverIp, String host, int qtype, int timeoutMs) throws IOException {
        byte[] query = encodeDnsQuery(host, qtype);
        byte[] resp = queryDnsOverTcp(serverIp, TCP_DNS_PORT, query, timeoutMs);
        ParsedResponse parsed = parseDnsResponse(resp, qtype);
        return parsed != null ? parsed.addresses : Collections.emptyList();
    }

    private static byte[] queryDnsOverTls(String serverIp, byte[] query, int timeoutMs) throws IOException {
        Socket tcp = new AntiBlockSocketFactory().createSocket();
        tcp.setSoTimeout(timeoutMs);
        try {
            tcp.connect(new InetSocketAddress(serverIp, DOT_PORT), timeoutMs);
            SSLSocketFactory sf = (SSLSocketFactory) SSLSocketFactory.getDefault();
            try (SSLSocket tls = (SSLSocket) sf.createSocket(tcp, serverIp, DOT_PORT, true)) {
                tls.setSoTimeout(timeoutMs);
                tls.startHandshake();
                DataOutputStream dos = new DataOutputStream(tls.getOutputStream());
                dos.writeShort(query.length);
                dos.write(query);
                dos.flush();

                DataInputStream dis = new DataInputStream(tls.getInputStream());
                int respLen = dis.readUnsignedShort();
                if (respLen <= 0 || respLen > MAX_RESPONSE_BYTES) {
                    throw new IOException("Invalid DoT response length: " + respLen);
                }
                byte[] resp = new byte[respLen];
                dis.readFully(resp);
                return resp;
            }
        } finally {
            try {
                tcp.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static byte[] postDnsMessage(String endpoint, byte[] query) throws IOException {
        return postDnsMessage(endpoint, query, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
    }

    private static byte[] postDnsMessage(String endpoint, byte[] query, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        HttpsURLConnection conn = (HttpsURLConnection) new URL(endpoint).openConnection(Proxy.NO_PROXY);
        try {
            if (DOH_SSL_FACTORY != null) {
                conn.setSSLSocketFactory(DOH_SSL_FACTORY);
            }
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setUseCaches(false);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/dns-message");
            conn.setRequestProperty("Accept", "application/dns-message");
            conn.setFixedLengthStreamingMode(query.length);

            try (OutputStream out = conn.getOutputStream()) {
                out.write(query);
                out.flush();
            }

            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IOException("DoH HTTP " + code);
            }

            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
                byte[] tmp = new byte[1024];
                int total = 0;
                int n;
                while ((n = in.read(tmp)) != -1) {
                    total += n;
                    if (total > MAX_RESPONSE_BYTES) {
                        throw new IOException("DoH response too large");
                    }
                    buf.write(tmp, 0, n);
                }
                return buf.toByteArray();
            }
        } finally {
            conn.disconnect();
        }
    }

    static byte[] encodeDnsQuery(String host, int qtype) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
        DataOutputStream dos = new DataOutputStream(baos);
        // Header: ID=0 (RFC 8484 recommends 0 for HTTP caching), RD=1, QDCOUNT=1
        dos.writeShort(0x0000);
        dos.writeShort(0x0100);
        dos.writeShort(1);
        dos.writeShort(0);
        dos.writeShort(0);
        dos.writeShort(0);

        String trimmed = host;
        if (trimmed.endsWith(".")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        String[] labels = trimmed.split("\\.");
        for (String label : labels) {
            byte[] bytes = label.getBytes(StandardCharsets.US_ASCII);
            if (bytes.length == 0 || bytes.length > 63) {
                throw new IOException("Invalid DNS label: " + label);
            }
            dos.writeByte(bytes.length);
            dos.write(bytes);
        }
        dos.writeByte(0);
        dos.writeShort(qtype);
        dos.writeShort(1); // QCLASS IN
        dos.flush();
        return baos.toByteArray();
    }

    static ParsedResponse parseDnsResponse(byte[] resp, int expectedQtype) {
        if (resp == null || resp.length < 12) {
            return null;
        }
        int flags = readU16(resp, 2);
        int rcode = flags & 0x0F;
        if (rcode != 0) {
            return null;
        }
        int qdCount = readU16(resp, 4);
        int anCount = readU16(resp, 6);
        int pos = 12;

        // Skip questions.
        for (int i = 0; i < qdCount; i++) {
            pos = skipDnsName(resp, pos);
            if (pos < 0 || pos + 4 > resp.length) {
                return null;
            }
            pos += 4;
        }

        List<InetAddress> addrs = new ArrayList<>();
        long minTtl = MAX_TTL_MS / 1000L;
        for (int i = 0; i < anCount; i++) {
            pos = skipDnsName(resp, pos);
            if (pos < 0 || pos + 10 > resp.length) {
                break;
            }
            int type = readU16(resp, pos);
            int clazz = readU16(resp, pos + 2);
            long ttl = readU32(resp, pos + 4);
            int rdLen = readU16(resp, pos + 8);
            pos += 10;
            if (pos + rdLen > resp.length) {
                break;
            }
            if (clazz == 1 && type == expectedQtype) {
                int expectedLen = (expectedQtype == QTYPE_A) ? 4 : 16;
                if (rdLen == expectedLen) {
                    byte[] raw = new byte[rdLen];
                    System.arraycopy(resp, pos, raw, 0, rdLen);
                    try {
                        addrs.add(InetAddress.getByAddress(raw));
                        if (ttl < minTtl) {
                            minTtl = ttl;
                        }
                    } catch (UnknownHostException ignored) {
                    }
                }
            }
            pos += rdLen;
        }

        if (addrs.isEmpty()) {
            return null;
        }
        long clampedTtl = Math.max(MIN_TTL_MS / 1000L, Math.min(MAX_TTL_MS / 1000L, minTtl));
        return new ParsedResponse(addrs, clampedTtl);
    }

    private static int skipDnsName(byte[] buf, int start) {
        int pos = start;
        int jumps = 0;
        while (pos < buf.length && jumps < 32) {
            int len = buf[pos] & 0xFF;
            if (len == 0) {
                return pos + 1;
            }
            if ((len & 0xC0) == 0xC0) {
                if (pos + 2 > buf.length) {
                    return -1;
                }
                return pos + 2;
            }
            if (len > 63) {
                return -1;
            }
            pos += 1 + len;
            jumps++;
        }
        return -1;
    }

    private static int readU16(byte[] buf, int off) {
        return ((buf[off] & 0xFF) << 8) | (buf[off + 1] & 0xFF);
    }

    private static long readU32(byte[] buf, int off) {
        return ((long) (buf[off] & 0xFF) << 24)
                | ((long) (buf[off + 1] & 0xFF) << 16)
                | ((long) (buf[off + 2] & 0xFF) << 8)
                | ((long) (buf[off + 3] & 0xFF));
    }

    static boolean isIpLiteral(String s) {
        if (s.indexOf(':') >= 0) {
            return true;
        }
        boolean hasDigit = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                hasDigit = true;
            } else if (c != '.') {
                return false;
            }
        }
        return hasDigit;
    }
}
