package com.liskovsoft.sharedutils.okhttp;

import java.io.EOFException;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.nio.channels.SocketChannel;

import javax.net.SocketFactory;

/**
 * SocketFactory that routes DoH-resolved TCP connections through the embedded local ciadpi DPI
 * bypass engine via an IP-addressed SOCKS5 handshake (preserving OkHttp's DoH resolution!), and
 * falls back to pure-Java TLS Record-Layer Splitting (RFC 8446 §5.1) when ciadpi is unavailable.
 */
public class AntiBlockSocketFactory extends SocketFactory {
    private static final int USE_ACTIVE_PORT = -2;
    private static final int DISABLE_CIADPI = -1;

    public enum PureJavaMode {
        DIRECT_NO_BYPASS,
        TLS_REC_2_SPLIT,
        TLS_REC_5_TINY,
        TLS_SLOW_DRIP_30MS,
        TLS_PADDING_1600_BEFORE_SNI,
        TLS_PADDING_2600_BEFORE_SNI,
        TLS_MINOR_0304_SPLIT,
        TLS_MINOR_0302_SPLIT
    }

    private final SocketFactory mDelegate;
    private final int mExplicitCiadpiPort;
    private final boolean mAllowLoopbackProxy;
    private final PureJavaMode mPureJavaMode;

    public AntiBlockSocketFactory() {
        this(SocketFactory.getDefault(), USE_ACTIVE_PORT, false, PureJavaMode.TLS_REC_2_SPLIT);
    }

    public AntiBlockSocketFactory(SocketFactory delegate) {
        this(delegate, USE_ACTIVE_PORT, false, PureJavaMode.TLS_REC_2_SPLIT);
    }

    public AntiBlockSocketFactory(int ciadpiPort) {
        this(SocketFactory.getDefault(), ciadpiPort > 0 ? ciadpiPort : DISABLE_CIADPI, false, PureJavaMode.TLS_REC_2_SPLIT);
    }

    private AntiBlockSocketFactory(SocketFactory delegate, int explicitCiadpiPort, boolean allowLoopbackProxy, PureJavaMode mode) {
        mDelegate = delegate;
        mExplicitCiadpiPort = explicitCiadpiPort;
        mAllowLoopbackProxy = allowLoopbackProxy;
        mPureJavaMode = mode != null ? mode : PureJavaMode.TLS_REC_2_SPLIT;
    }

    static AntiBlockSocketFactory forLoopbackTest(int ciadpiPort) {
        return new AntiBlockSocketFactory(SocketFactory.getDefault(), ciadpiPort, true, PureJavaMode.TLS_REC_2_SPLIT);
    }

    public static AntiBlockSocketFactory forPureJavaMode(PureJavaMode mode) {
        return new AntiBlockSocketFactory(SocketFactory.getDefault(), DISABLE_CIADPI, false, mode);
    }

    protected boolean shouldWrap() {
        return true;
    }

    private int resolveCiadpiPort() {
        if (mExplicitCiadpiPort == USE_ACTIVE_PORT) {
            int port = NativeCiadpi.getActivePort();
            if (port <= 0 && AntiBlockHook.isEnabled() && NativeCiadpi.isNativeConfigured()) {
                port = NativeCiadpi.ensureStartedForConfiguredStrategy();
            }
            return port;
        }
        return mExplicitCiadpiPort;
    }

    private Socket wrap(Socket socket) {
        return shouldWrap() ? new SplittingSocket(mDelegate, socket, resolveCiadpiPort(), mAllowLoopbackProxy, mPureJavaMode) : socket;
    }

    @Override
    public Socket createSocket() throws IOException {
        return wrap(mDelegate.createSocket());
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException {
        if (!shouldWrap()) {
            return mDelegate.createSocket(host, port);
        }
        Socket s = createSocket();
        try {
            s.connect(new InetSocketAddress(host, port));
            return s;
        } catch (IOException e) {
            try { s.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
        if (!shouldWrap()) {
            return mDelegate.createSocket(host, port, localHost, localPort);
        }
        Socket s = createSocket();
        try {
            s.bind(new InetSocketAddress(localHost, localPort));
            s.connect(new InetSocketAddress(host, port));
            return s;
        } catch (IOException e) {
            try { s.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
        if (!shouldWrap()) {
            return mDelegate.createSocket(host, port);
        }
        Socket s = createSocket();
        try {
            s.connect(new InetSocketAddress(host, port));
            return s;
        } catch (IOException e) {
            try { s.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    @Override
    public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
        if (!shouldWrap()) {
            return mDelegate.createSocket(address, port, localAddress, localPort);
        }
        Socket s = createSocket();
        try {
            s.bind(new InetSocketAddress(localAddress, localPort));
            s.connect(new InetSocketAddress(address, port));
            return s;
        } catch (IOException e) {
            try { s.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    /** Dynamic variant: zero socket wrapping when Anti-block is OFF, active engine when ON. */
    public static final class DynamicAntiBlockSocketFactory extends AntiBlockSocketFactory {
        public DynamicAntiBlockSocketFactory() {
            super();
        }

        @Override
        protected boolean shouldWrap() {
            return AntiBlockHook.isEnabled();
        }
    }

    static boolean isTlsClientHello(byte[] data, int off, int len) {
        return len > 6
                && data[off] == 0x16
                && data[off + 1] == 0x03
                && data[off + 5] == 0x01;
    }

    /**
     * Splits a single TLS Handshake ClientHello record into two RFC-compliant TLS Handshake
     * records across the SNI hostname midpoint. Returns {@code null} if splitting isn't safe.
     */
    static byte[][] splitTlsClientHelloRecords(byte[] data, int off, int len) {
        if (!isTlsClientHello(data, off, len) || len < 12) {
            return null;
        }
        int recLen = readU16(data, off + 3);
        if (recLen != len - 5) {
            return null;
        }
        int sniMid = findSniHostnameMidpoint(data, off, len);
        if (sniMid <= 5 || sniMid >= len) {
            return null;
        }
        int part1Len = sniMid - 5;
        int part2Len = len - sniMid;
        if (part1Len <= 0 || part2Len <= 0) {
            return null;
        }
        byte minor = data[off + 2];

        byte[] r1 = new byte[5 + part1Len];
        r1[0] = 0x16;
        r1[1] = 0x03;
        r1[2] = minor;
        r1[3] = (byte) ((part1Len >> 8) & 0xFF);
        r1[4] = (byte) (part1Len & 0xFF);
        System.arraycopy(data, off + 5, r1, 5, part1Len);

        byte[] r2 = new byte[5 + part2Len];
        r2[0] = 0x16;
        r2[1] = 0x03;
        r2[2] = minor;
        r2[3] = (byte) ((part2Len >> 8) & 0xFF);
        r2[4] = (byte) (part2Len & 0xFF);
        System.arraycopy(data, off + sniMid, r2, 5, part2Len);

        return new byte[][] { r1, r2 };
    }

    static int[] computeSplitOffsets(byte[] data, int off, int len) {
        int first = Math.min(2, len - 1);
        int sniMid = findSniHostnameMidpoint(data, off, len);
        int second = sniMid > first && sniMid < len ? sniMid : Math.min(16, len - 1);
        if (second <= first) {
            return new int[] { first };
        }
        return new int[] { first, second };
    }

    static int[] findSniExtensionBounds(byte[] data, int off, int len) {
        int pos = 43;
        if (pos >= len) {
            return null;
        }
        int sessionIdLen = data[off + pos] & 0xFF;
        pos += 1 + sessionIdLen;
        if (pos + 2 > len) {
            return null;
        }
        int cipherSuitesLen = readU16(data, off + pos);
        pos += 2 + cipherSuitesLen;
        if (pos + 1 > len) {
            return null;
        }
        int compressionLen = data[off + pos] & 0xFF;
        pos += 1 + compressionLen;
        if (pos + 2 > len) {
            return null;
        }
        int extensionsLenOff = pos;
        int extensionsLen = readU16(data, off + pos);
        pos += 2;
        int extensionsEnd = Math.min(len, pos + extensionsLen);
        while (pos + 4 <= extensionsEnd) {
            int extHeaderStart = pos;
            int extType = readU16(data, off + pos);
            int extLen = readU16(data, off + pos + 2);
            pos += 4;
            if (pos + extLen > extensionsEnd) {
                break;
            }
            if (extType == 0x0000 && extLen >= 5) {
                int listLen = readU16(data, off + pos);
                int nameType = data[off + pos + 2] & 0xFF;
                int nameLen = readU16(data, off + pos + 3);
                int nameStart = pos + 5;
                if (listLen >= nameLen + 3 && nameType == 0x00 && nameLen >= 2 && nameStart + nameLen <= pos + extLen) {
                    return new int[] {
                            extensionsLenOff,
                            extHeaderStart,
                            nameStart,
                            nameStart + (nameLen / 2),
                            nameStart + nameLen
                    };
                }
            }
            pos += extLen;
        }
        return null;
    }

    static int findSniHostnameMidpoint(byte[] data, int off, int len) {
        int[] bounds = findSniExtensionBounds(data, off, len);
        return bounds != null ? bounds[3] : -1;
    }

    /**
     * Inserts an RFC 7685 TLS Padding extension (type 0x0015) immediately BEFORE the SNI extension
     * (0x0000), pushing the SNI hostname into TCP segment #2 or #3 while remaining a valid TLS
     * ClientHello. Updates TLS record length, 24-bit Handshake length, and 16-bit Extensions length.
     */
    static byte[] insertTlsPaddingBeforeSni(byte[] data, int off, int len, int padBytes) {
        if (!isTlsClientHello(data, off, len) || padBytes < 0 || len < 48) {
            return null;
        }
        int recLen = readU16(data, off + 3);
        if (recLen != len - 5) {
            return null;
        }
        int[] bounds = findSniExtensionBounds(data, off, len);
        if (bounds == null) {
            return null;
        }
        int extLenOff = bounds[0];
        int sniExtStart = bounds[1];
        int added = 4 + padBytes;
        int newRecLen = recLen + added;
        if (newRecLen > 16384) {
            return null;
        }
        int oldHsLen = ((data[off + 6] & 0xFF) << 16)
                | ((data[off + 7] & 0xFF) << 8)
                | (data[off + 8] & 0xFF);
        int oldExtLen = readU16(data, off + extLenOff);
        int newHsLen = oldHsLen + added;
        int newExtLen = oldExtLen + added;

        byte[] out = new byte[len + added];
        System.arraycopy(data, off, out, 0, sniExtStart);
        // Extension header: type 0x0015, length padBytes, followed by zero bytes.
        out[sniExtStart] = 0x00;
        out[sniExtStart + 1] = 0x15;
        out[sniExtStart + 2] = (byte) ((padBytes >> 8) & 0xFF);
        out[sniExtStart + 3] = (byte) (padBytes & 0xFF);
        // Remainder starting from original SNI extension.
        System.arraycopy(data, off + sniExtStart, out, sniExtStart + added, len - sniExtStart);

        // Patch lengths.
        out[3] = (byte) ((newRecLen >> 8) & 0xFF);
        out[4] = (byte) (newRecLen & 0xFF);
        out[6] = (byte) ((newHsLen >> 16) & 0xFF);
        out[7] = (byte) ((newHsLen >> 8) & 0xFF);
        out[8] = (byte) (newHsLen & 0xFF);
        out[extLenOff] = (byte) ((newExtLen >> 8) & 0xFF);
        out[extLenOff + 1] = (byte) (newExtLen & 0xFF);
        return out;
    }

    /**
     * Splits a TLS Handshake ClientHello record into up to {@code maxParts} valid TLS Handshake
     * records spanning before SNI, inside SNI, and after SNI.
     */
    static byte[][] splitTlsClientHelloMultiRecords(byte[] data, int off, int len, int maxParts) {
        if (!isTlsClientHello(data, off, len) || len < 20 || maxParts < 2) {
            return null;
        }
        int recLen = readU16(data, off + 3);
        if (recLen != len - 5) {
            return null;
        }
        int[] bounds = findSniExtensionBounds(data, off, len);
        if (bounds == null) {
            return splitTlsClientHelloRecords(data, off, len);
        }
        int sniStart = bounds[2];
        int sniMid = bounds[3];
        int sniEnd = bounds[4];
        byte minor = data[off + 2];

        int[] rawCuts;
        if (maxParts >= 5) {
            rawCuts = new int[] {
                    Math.min(15, sniStart),
                    sniStart + Math.min(2, Math.max(0, sniMid - sniStart)),
                    sniMid,
                    Math.max(sniMid + 1, sniEnd - 2)
            };
        } else {
            rawCuts = new int[] { sniMid };
        }

        // Deduplicate strictly increasing cut points in (5, len).
        int[] cuts = new int[rawCuts.length];
        int count = 0;
        int prev = 5;
        for (int c : rawCuts) {
            if (c > prev && c < len) {
                cuts[count++] = c;
                prev = c;
            }
        }
        if (count == 0) {
            return null;
        }

        byte[][] records = new byte[count + 1][];
        int start = 5;
        for (int i = 0; i <= count; i++) {
            int end = (i < count) ? cuts[i] : len;
            int payloadLen = end - start;
            byte[] r = new byte[5 + payloadLen];
            r[0] = 0x16;
            r[1] = 0x03;
            r[2] = minor;
            r[3] = (byte) ((payloadLen >> 8) & 0xFF);
            r[4] = (byte) (payloadLen & 0xFF);
            System.arraycopy(data, off + start, r, 5, payloadLen);
            records[i] = r;
            start = end;
        }
        return records;
    }

    /** Rewrites the TLS record-layer minor version byte (0x03 0xXX) on a ClientHello copy. */
    static byte[] rewriteTlsRecordMinor(byte[] data, int off, int len, byte minor) {
        if (!isTlsClientHello(data, off, len)) {
            return null;
        }
        byte[] copy = new byte[len];
        System.arraycopy(data, off, copy, 0, len);
        copy[2] = minor;
        return copy;
    }

    private static int readU16(byte[] data, int index) {
        return ((data[index] & 0xFF) << 8) | (data[index + 1] & 0xFF);
    }

    private static void readFully(InputStream in, byte[] buf, int off, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int n = in.read(buf, off + total, len - total);
            if (n < 0) {
                throw new EOFException("Unexpected EOF during SOCKS5 handshake");
            }
            total += n;
        }
    }

    private static void performSocks5Connect(Socket sock, InetAddress targetAddr, int targetPort) throws IOException {
        byte[] ip = targetAddr.getAddress();
        if (ip.length != 4 && ip.length != 16) {
            throw new IOException("Unsupported address length: " + ip.length);
        }
        OutputStream out = sock.getOutputStream();
        InputStream in = sock.getInputStream();

        int savedTimeout = sock.getSoTimeout();
        sock.setSoTimeout(5_000);
        try {
            // Greeting: VER=5, NMETHODS=1, NO_AUTH=0
            out.write(new byte[] { 0x05, 0x01, 0x00 });
            out.flush();

            byte[] greetReply = new byte[2];
            readFully(in, greetReply, 0, 2);
            if (greetReply[0] != 0x05 || greetReply[1] != 0x00) {
                throw new IOException("SOCKS5 greeting rejected: " + greetReply[0] + "," + greetReply[1]);
            }

            // CONNECT request using DoH-resolved IP bytes.
            byte atyp = (ip.length == 4) ? (byte) 0x01 : (byte) 0x04;
            byte[] req = new byte[4 + ip.length + 2];
            req[0] = 0x05;
            req[1] = 0x01; // CONNECT
            req[2] = 0x00; // RSV
            req[3] = atyp;
            System.arraycopy(ip, 0, req, 4, ip.length);
            req[4 + ip.length] = (byte) ((targetPort >> 8) & 0xFF);
            req[5 + ip.length] = (byte) (targetPort & 0xFF);
            out.write(req);
            out.flush();

            byte[] hdr = new byte[4];
            readFully(in, hdr, 0, 4);
            if (hdr[0] != 0x05 || hdr[1] != 0x00) {
                throw new IOException("SOCKS5 CONNECT failed: rep=" + (hdr[1] & 0xFF));
            }
            int skipLen;
            int rAtyp = hdr[3] & 0xFF;
            if (rAtyp == 0x01) {
                skipLen = 4 + 2;
            } else if (rAtyp == 0x04) {
                skipLen = 16 + 2;
            } else if (rAtyp == 0x03) {
                byte[] lenBuf = new byte[1];
                readFully(in, lenBuf, 0, 1);
                skipLen = (lenBuf[0] & 0xFF) + 2;
            } else {
                throw new IOException("SOCKS5 unknown reply ATYP=" + rAtyp);
            }
            byte[] skip = new byte[skipLen];
            readFully(in, skip, 0, skipLen);
        } finally {
            sock.setSoTimeout(savedTimeout);
        }
    }

    static final class SplittingSocket extends Socket {
        private final SocketFactory mDelegateFactory;
        private Socket mDelegate;
        private final int mCiadpiPort;
        private final boolean mAllowLoopbackProxy;
        private final PureJavaMode mPureJavaMode;
        private boolean mProxiedViaCiadpi;
        private OutputStream mWrappedOut;
        private InetSocketAddress mLogicalRemote;
        private boolean mBoundLocally;
        private SocketAddress mLocalBind;
        private int mSavedSoTimeout;
        private Boolean mSavedTcpNoDelay;
        private Boolean mSavedKeepAlive;
        private Integer mSavedSendBuf;
        private Integer mSavedRecvBuf;

        SplittingSocket(SocketFactory delegateFactory, Socket delegate, int ciadpiPort, boolean allowLoopbackProxy, PureJavaMode mode) {
            mDelegateFactory = delegateFactory;
            mDelegate = delegate;
            mCiadpiPort = ciadpiPort;
            mAllowLoopbackProxy = allowLoopbackProxy;
            mPureJavaMode = mode != null ? mode : PureJavaMode.TLS_REC_2_SPLIT;
        }

        @Override
        public synchronized OutputStream getOutputStream() throws IOException {
            if (mProxiedViaCiadpi || mPureJavaMode == PureJavaMode.DIRECT_NO_BYPASS) {
                return mDelegate.getOutputStream();
            }
            if (mWrappedOut == null) {
                mWrappedOut = new ClientHelloSplittingOutputStream(mDelegate, mDelegate.getOutputStream(), mPureJavaMode);
            }
            return mWrappedOut;
        }

        @Override
        public synchronized InputStream getInputStream() throws IOException {
            return mDelegate.getInputStream();
        }

        @Override
        public void connect(SocketAddress endpoint) throws IOException {
            connect(endpoint, 0);
        }

        @Override
        public synchronized void connect(SocketAddress endpoint, int timeout) throws IOException {
            if (mCiadpiPort > 0 && endpoint instanceof InetSocketAddress) {
                InetSocketAddress isa = (InetSocketAddress) endpoint;
                InetAddress addr = isa.getAddress();
                if (addr != null && (mAllowLoopbackProxy || !addr.isLoopbackAddress())) {
                    try {
                        InetSocketAddress proxyAddr = new InetSocketAddress(
                                InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }), mCiadpiPort);
                        mDelegate.connect(proxyAddr, timeout);
                        performSocks5Connect(mDelegate, addr, isa.getPort());
                        mProxiedViaCiadpi = true;
                        mLogicalRemote = isa;
                        return;
                    } catch (IOException ignored) {
                        // Fall back seamlessly to direct connect + pure-Java TLS Record Splitting.
                        try {
                            mDelegate.close();
                        } catch (IOException closeErr) {
                        }
                        mDelegate = mDelegateFactory.createSocket();
                        reapplySavedOptions(mDelegate);
                        mWrappedOut = null;
                        mProxiedViaCiadpi = false;
                    }
                }
            }
            mDelegate.connect(endpoint, timeout);
            mLogicalRemote = null;
        }

        private void reapplySavedOptions(Socket s) throws IOException {
            if (mBoundLocally && mLocalBind != null) {
                s.bind(mLocalBind);
            }
            if (mSavedSoTimeout > 0) {
                s.setSoTimeout(mSavedSoTimeout);
            }
            if (mSavedTcpNoDelay != null) {
                s.setTcpNoDelay(mSavedTcpNoDelay);
            }
            if (mSavedKeepAlive != null) {
                s.setKeepAlive(mSavedKeepAlive);
            }
            if (mSavedSendBuf != null) {
                s.setSendBufferSize(mSavedSendBuf);
            }
            if (mSavedRecvBuf != null) {
                s.setReceiveBufferSize(mSavedRecvBuf);
            }
        }

        @Override
        public synchronized void bind(SocketAddress bindpoint) throws IOException {
            mDelegate.bind(bindpoint);
            mBoundLocally = true;
            mLocalBind = bindpoint;
        }

        @Override
        public InetAddress getInetAddress() {
            return mLogicalRemote != null ? mLogicalRemote.getAddress() : mDelegate.getInetAddress();
        }

        @Override
        public InetAddress getLocalAddress() {
            return mDelegate.getLocalAddress();
        }

        @Override
        public int getPort() {
            return mLogicalRemote != null ? mLogicalRemote.getPort() : mDelegate.getPort();
        }

        @Override
        public int getLocalPort() {
            return mDelegate.getLocalPort();
        }

        @Override
        public SocketAddress getRemoteSocketAddress() {
            return mLogicalRemote != null ? mLogicalRemote : mDelegate.getRemoteSocketAddress();
        }

        @Override
        public SocketAddress getLocalSocketAddress() {
            return mDelegate.getLocalSocketAddress();
        }

        @Override
        public SocketChannel getChannel() {
            return mDelegate.getChannel();
        }

        @Override
        public void setTcpNoDelay(boolean on) throws SocketException {
            mSavedTcpNoDelay = on;
            mDelegate.setTcpNoDelay(on);
        }

        @Override
        public boolean getTcpNoDelay() throws SocketException {
            return mDelegate.getTcpNoDelay();
        }

        @Override
        public void setSoLinger(boolean on, int linger) throws SocketException {
            mDelegate.setSoLinger(on, linger);
        }

        @Override
        public int getSoLinger() throws SocketException {
            return mDelegate.getSoLinger();
        }

        @Override
        public void sendUrgentData(int data) throws IOException {
            mDelegate.sendUrgentData(data);
        }

        @Override
        public void setOOBInline(boolean on) throws SocketException {
            mDelegate.setOOBInline(on);
        }

        @Override
        public boolean getOOBInline() throws SocketException {
            return mDelegate.getOOBInline();
        }

        @Override
        public synchronized void setSoTimeout(int timeout) throws SocketException {
            mSavedSoTimeout = timeout;
            mDelegate.setSoTimeout(timeout);
        }

        @Override
        public synchronized int getSoTimeout() throws SocketException {
            return mDelegate.getSoTimeout();
        }

        @Override
        public synchronized void setSendBufferSize(int size) throws SocketException {
            mSavedSendBuf = size;
            mDelegate.setSendBufferSize(size);
        }

        @Override
        public synchronized int getSendBufferSize() throws SocketException {
            return mDelegate.getSendBufferSize();
        }

        @Override
        public synchronized void setReceiveBufferSize(int size) throws SocketException {
            mSavedRecvBuf = size;
            mDelegate.setReceiveBufferSize(size);
        }

        @Override
        public synchronized int getReceiveBufferSize() throws SocketException {
            return mDelegate.getReceiveBufferSize();
        }

        @Override
        public void setKeepAlive(boolean on) throws SocketException {
            mSavedKeepAlive = on;
            mDelegate.setKeepAlive(on);
        }

        @Override
        public boolean getKeepAlive() throws SocketException {
            return mDelegate.getKeepAlive();
        }

        @Override
        public void setTrafficClass(int tc) throws SocketException {
            mDelegate.setTrafficClass(tc);
        }

        @Override
        public int getTrafficClass() throws SocketException {
            return mDelegate.getTrafficClass();
        }

        @Override
        public void setReuseAddress(boolean on) throws SocketException {
            mDelegate.setReuseAddress(on);
        }

        @Override
        public boolean getReuseAddress() throws SocketException {
            return mDelegate.getReuseAddress();
        }

        @Override
        public synchronized void close() throws IOException {
            mDelegate.close();
        }

        @Override
        public void shutdownInput() throws IOException {
            mDelegate.shutdownInput();
        }

        @Override
        public void shutdownOutput() throws IOException {
            mDelegate.shutdownOutput();
        }

        @Override
        public boolean isConnected() {
            return mDelegate.isConnected();
        }

        @Override
        public boolean isBound() {
            return mDelegate.isBound();
        }

        @Override
        public boolean isClosed() {
            return mDelegate.isClosed();
        }

        @Override
        public boolean isInputShutdown() {
            return mDelegate.isInputShutdown();
        }

        @Override
        public boolean isOutputShutdown() {
            return mDelegate.isOutputShutdown();
        }

        @Override
        public String toString() {
            return "SplittingSocket[ciadpi=" + mProxiedViaCiadpi + ", " + mDelegate + "]";
        }
    }

    static final class ClientHelloSplittingOutputStream extends FilterOutputStream {
        private final Socket mSocket;
        private final PureJavaMode mMode;
        private boolean mFirstWriteHandled;

        ClientHelloSplittingOutputStream(Socket socket, OutputStream out) {
            this(socket, out, PureJavaMode.TLS_REC_2_SPLIT);
        }

        ClientHelloSplittingOutputStream(Socket socket, OutputStream out, PureJavaMode mode) {
            super(out);
            mSocket = socket;
            mMode = mode != null ? mode : PureJavaMode.TLS_REC_2_SPLIT;
        }

        private void sleepQuietly(long ms) {
            if (ms <= 0) {
                return;
            }
            InetAddress remote = mSocket != null ? mSocket.getInetAddress() : null;
            if (remote != null && remote.isLoopbackAddress()) {
                return;
            }
            try {
                Thread.sleep(ms);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void write(int b) throws IOException {
            mFirstWriteHandled = true;
            out.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            if (mFirstWriteHandled) {
                out.write(b, off, len);
                return;
            }
            mFirstWriteHandled = true;
            if (mMode == PureJavaMode.DIRECT_NO_BYPASS || !isTlsClientHello(b, off, len)) {
                out.write(b, off, len);
                return;
            }
            try {
                mSocket.setTcpNoDelay(true);
            } catch (SocketException ignored) {
            }

            if (mMode == PureJavaMode.TLS_PADDING_1600_BEFORE_SNI || mMode == PureJavaMode.TLS_PADDING_2600_BEFORE_SNI) {
                int padBytes = (mMode == PureJavaMode.TLS_PADDING_2600_BEFORE_SNI) ? 2600 : 1600;
                byte[] padded = insertTlsPaddingBeforeSni(b, off, len, padBytes);
                if (padded != null) {
                    out.write(padded, 0, Math.min(1200, padded.length));
                    out.flush();
                    sleepQuietly(5L);
                    if (padded.length > 1200) {
                        out.write(padded, 1200, padded.length - 1200);
                        out.flush();
                    }
                    return;
                }
            }

            if (mMode == PureJavaMode.TLS_SLOW_DRIP_30MS) {
                int[] bounds = findSniExtensionBounds(b, off, len);
                int start = bounds != null ? Math.max(5, bounds[2] - 2) : Math.min(5, len);
                int end = bounds != null ? Math.min(len, bounds[4] + 2) : Math.min(len, start + 20);
                if (start > 0) {
                    out.write(b, off, start);
                    out.flush();
                }
                int pos = start;
                while (pos < end) {
                    int chunk = Math.min(2, end - pos);
                    out.write(b, off + pos, chunk);
                    out.flush();
                    sleepQuietly(30L);
                    pos += chunk;
                }
                if (pos < len) {
                    out.write(b, off + pos, len - pos);
                    out.flush();
                }
                return;
            }

            byte[] working = b;
            int workOff = off;
            int workLen = len;
            if (mMode == PureJavaMode.TLS_MINOR_0304_SPLIT || mMode == PureJavaMode.TLS_MINOR_0302_SPLIT) {
                byte minor = (mMode == PureJavaMode.TLS_MINOR_0304_SPLIT) ? (byte) 0x04 : (byte) 0x02;
                byte[] rewritten = rewriteTlsRecordMinor(b, off, len, minor);
                if (rewritten != null) {
                    working = rewritten;
                    workOff = 0;
                    workLen = rewritten.length;
                }
            }

            if (mMode == PureJavaMode.TLS_REC_5_TINY) {
                byte[][] records = splitTlsClientHelloMultiRecords(working, workOff, workLen, 5);
                if (records != null && records.length > 0) {
                    for (int i = 0; i < records.length; i++) {
                        out.write(records[i]);
                        out.flush();
                        if (i + 1 < records.length) {
                            sleepQuietly(5L);
                        }
                    }
                    return;
                }
            }

            // Default: RFC 8446 2-record TLS Record-Layer Splitting across SNI midpoint.
            byte[][] tlsRecords = splitTlsClientHelloRecords(working, workOff, workLen);
            if (tlsRecords != null) {
                out.write(tlsRecords[0]);
                out.flush();
                sleepQuietly(2L);
                out.write(tlsRecords[1]);
                out.flush();
                return;
            }

            // Fallback to multi-offset TCP segment splitting.
            int[] offsets = computeSplitOffsets(working, workOff, workLen);
            int prev = 0;
            for (int split : offsets) {
                if (split > prev && split < workLen) {
                    out.write(working, workOff + prev, split - prev);
                    out.flush();
                    prev = split;
                }
            }
            if (prev < workLen) {
                out.write(working, workOff + prev, workLen - prev);
                out.flush();
            }
        }
    }
}
