/*
 * JBoss, Home of Professional Open Source.
 * Copyright 2026 Red Hat, Inc., and individual contributors
 * as indicated by the @author tags.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *     http://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.undertow.server.ssl;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;

import io.undertow.Undertow;
import io.undertow.UndertowOptions;
import io.undertow.server.DefaultByteBufferPool;
import io.undertow.server.protocol.http.AlpnOpenListener;
import io.undertow.server.protocol.http2.Http2OpenListener;
import io.undertow.protocols.ssl.UndertowXnioSsl;
import org.xnio.ChannelListeners;
import org.xnio.OptionMap;
import org.xnio.Xnio;
import org.xnio.XnioWorker;
import org.xnio.channels.AcceptingChannel;
import org.xnio.ssl.SslConnection;
import java.util.concurrent.TimeUnit;
import io.undertow.testutils.DefaultServer;
import org.junit.Assert;
import org.junit.Test;
import org.xnio.Options;
import org.xnio.Sequence;

public class TLS13Http2AlpnTestCase {

    private static final String TLS12 = "TLSv1.2";
    private static final String TLS13 = "TLSv1.3";
    private static final String AES12 = "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256";
    private static final String AES13 = "TLS_AES_128_GCM_SHA256";
    private static final String CBC12 = "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256";

    @Test
    public void tls13OnlyClient() throws Exception {
        check(new String[]{TLS13}, null, new String[]{TLS13}, null, TLS13, HttpClient.Version.HTTP_2);
    }

    @Test
    public void tls13OnlyCipher() throws Exception {
        check(new String[]{TLS13}, new String[]{AES13}, new String[]{TLS13}, new String[]{AES13},
                TLS13, HttpClient.Version.HTTP_2);
    }

    @Test
    public void tls13ClientMixedListener() throws Exception {
        check(new String[]{TLS13, TLS12}, null, new String[]{TLS13}, new String[]{AES13},
                TLS13, HttpClient.Version.HTTP_2);
    }

    @Test
    public void tls12ClientMixedListener() throws Exception {
        check(new String[]{TLS13, TLS12}, null, new String[]{TLS12}, new String[]{AES12},
                TLS12, HttpClient.Version.HTTP_2);
    }

    @Test
    public void mixedClientMixedListener() throws Exception {
        check(new String[]{TLS13, TLS12}, null, new String[]{TLS13, TLS12}, null,
                TLS13, HttpClient.Version.HTTP_2);
    }

    @Test
    public void mixedClientTls13OnlyListener() throws Exception {
        check(new String[]{TLS13}, new String[]{AES13}, new String[]{TLS13, TLS12},
                new String[]{AES13, CBC12}, TLS13, HttpClient.Version.HTTP_2);
    }

    @Test
    public void tls12OnlyControl() throws Exception {
        check(new String[]{TLS12}, new String[]{AES12}, new String[]{TLS12}, new String[]{AES12},
                TLS12, HttpClient.Version.HTTP_2);
    }

    @Test
    public void tls12IncompatibleCipherMixedListener() throws Exception {
        check(new String[]{TLS13, TLS12}, new String[]{AES13, CBC12}, new String[]{TLS12},
                new String[]{CBC12}, TLS12, HttpClient.Version.HTTP_1_1);
    }

    @Test
    public void mixedClientTls12IncompatibleListener() throws Exception {
        check(new String[]{TLS12}, new String[]{CBC12}, new String[]{TLS13, TLS12},
                new String[]{AES13, CBC12}, TLS12, HttpClient.Version.HTTP_1_1);
    }

    @Test
    public void h2OnlyMixedListenerWithoutMandatoryCipher() throws Exception {
        XnioWorker worker = Xnio.getInstance().createWorker(OptionMap.builder()
                .set(Options.WORKER_IO_THREADS, 1).set(Options.WORKER_TASK_CORE_THREADS, 2)
                .set(Options.WORKER_TASK_MAX_THREADS, 2).getMap());
        try (DefaultByteBufferPool pool = new DefaultByteBufferPool(false, 16384)) {
            Http2OpenListener h2 = new Http2OpenListener(pool, OptionMap.EMPTY);
            h2.setRootHandler(exchange -> exchange.getResponseSender().send(exchange.getProtocol().toString()));
            AlpnOpenListener alpn = new AlpnOpenListener(pool).addProtocol(Http2OpenListener.HTTP2, h2, 10);
            UndertowXnioSsl ssl = new UndertowXnioSsl(worker.getXnio(), OptionMap.EMPTY,
                    DefaultServer.getServerSslContext());
            OptionMap options = OptionMap.builder()
                    .set(Options.SSL_ENABLED_PROTOCOLS, Sequence.of(TLS13, TLS12))
                    .set(Options.SSL_ENABLED_CIPHER_SUITES, Sequence.of(AES13, "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384"))
                    .getMap();
            try (AcceptingChannel<SslConnection> server = ssl.createSslConnectionServer(worker,
                    new InetSocketAddress("localhost", 0), ChannelListeners.openListenerAdapter(alpn), options)) {
                server.resumeAccepts();
                int port = server.getLocalAddress(InetSocketAddress.class).getPort();
                request(port, new String[]{TLS13, TLS12}, new String[]{AES13, AES12},
                        TLS13, HttpClient.Version.HTTP_2);
            } finally {
                h2.closeConnections();
            }
        } finally {
            worker.shutdownNow();
            worker.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    @Test
    public void mixedBothWithoutMandatoryCipher() throws Exception {
        check(new String[]{TLS13, TLS12}, new String[]{AES13, CBC12}, new String[]{TLS13, TLS12},
                new String[]{AES13, CBC12}, TLS13, HttpClient.Version.HTTP_1_1);
    }

    @Test
    public void mixedClientWithoutTls13Cipher() throws Exception {
        check(new String[]{TLS13, TLS12}, new String[]{AES13, CBC12}, new String[]{TLS13, TLS12},
                new String[]{CBC12}, TLS12, HttpClient.Version.HTTP_1_1);
    }

    @Test
    public void defaultProtocolsTls12ClientControl() throws Exception {
        check(null, null, new String[]{TLS12}, new String[]{AES12}, TLS12, HttpClient.Version.HTTP_2);
    }

    @Test
    public void missingFallbackListener() throws Exception {
        checkH2Only("http/1.1", new String[]{TLS13, TLS12}, new String[]{AES13, AES12}, false);
    }

    @Test
    public void h2OnlyIncompatibleClient() throws Exception {
        checkH2Only(null, new String[]{TLS12}, new String[]{CBC12}, true);
    }

    @Test
    public void missingFallbackIncompatibleClient() throws Exception {
        checkH2Only("http/1.1", new String[]{TLS12}, new String[]{CBC12}, true);
    }

    private void checkH2Only(String fallback, String[] clientProtocols, String[] clientCiphers,
                             boolean expectClose) throws Exception {
        XnioWorker worker = Xnio.getInstance().createWorker(OptionMap.builder()
                .set(Options.WORKER_IO_THREADS, 1).set(Options.WORKER_TASK_CORE_THREADS, 2)
                .set(Options.WORKER_TASK_MAX_THREADS, 2).getMap());
        try (DefaultByteBufferPool pool = new DefaultByteBufferPool(false, 16384)) {
            Http2OpenListener h2 = new Http2OpenListener(pool, OptionMap.EMPTY);
            h2.setRootHandler(exchange -> exchange.getResponseSender().send(exchange.getProtocol().toString()));
            AlpnOpenListener alpn = new AlpnOpenListener(pool, OptionMap.EMPTY, fallback, null)
                    .addProtocol(Http2OpenListener.HTTP2, h2, 10);
            UndertowXnioSsl ssl = new UndertowXnioSsl(worker.getXnio(), OptionMap.EMPTY,
                    DefaultServer.getServerSslContext());
            OptionMap options = OptionMap.builder()
                    .set(Options.SSL_ENABLED_PROTOCOLS, Sequence.of(TLS13, TLS12))
                    .set(Options.SSL_ENABLED_CIPHER_SUITES,
                            Sequence.of(AES13, CBC12, "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384"))
                    .getMap();
            try (AcceptingChannel<SslConnection> server = ssl.createSslConnectionServer(worker,
                    new InetSocketAddress("localhost", 0), ChannelListeners.openListenerAdapter(alpn), options)) {
                server.resumeAccepts();
                int port = server.getLocalAddress(InetSocketAddress.class).getPort();
                if (expectClose) {
                    java.util.concurrent.CountDownLatch closed = new java.util.concurrent.CountDownLatch(1);
                    java.util.concurrent.atomic.AtomicBoolean unexpected = new java.util.concurrent.atomic.AtomicBoolean();
                    java.util.logging.Logger logger = java.util.logging.Logger.getLogger("io.undertow.request.io");
                    java.util.logging.Handler handler = new java.util.logging.Handler() {
                        @Override
                        public void publish(java.util.logging.LogRecord record) {
                            if (record.getMessage().contains("UT005036")) {
                                closed.countDown();
                            }
                            if (record.getMessage().contains("UT005090")) {
                                unexpected.set(true);
                            }
                        }

                        @Override
                        public void flush() {
                        }

                        @Override
                        public void close() {
                        }
                    };
                    logger.addHandler(handler);
                    try (javax.net.ssl.SSLSocket socket = (javax.net.ssl.SSLSocket)
                            DefaultServer.createClientSslContext("TLS").getSocketFactory().createSocket("localhost", port)) {
                        socket.setSoTimeout(5000);
                        socket.setEnabledProtocols(clientProtocols);
                        socket.setEnabledCipherSuites(clientCiphers);
                        SSLParameters params = socket.getSSLParameters();
                        params.setApplicationProtocols(new String[]{"h2"});
                        socket.setSSLParameters(params);
                        try {
                            socket.startHandshake();
                            Assert.assertEquals("", socket.getApplicationProtocol());
                            socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: localhost\r\n\r\n"
                                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                            socket.getOutputStream().flush();
                            Assert.assertEquals(-1, socket.getInputStream().read());
                        } catch (java.net.SocketTimeoutException e) {
                            throw e;
                        } catch (javax.net.ssl.SSLException | java.net.SocketException expected) {
                            // The server may close before the client finishes the handshake.
                        }
                        Assert.assertTrue("Expected no-fallback close", closed.await(5, TimeUnit.SECONDS));
                        Assert.assertFalse("Unexpected server failure", unexpected.get());
                    } finally {
                        logger.removeHandler(handler);
                    }
                } else {
                    request(port, clientProtocols, clientCiphers, TLS13, HttpClient.Version.HTTP_2);
                }
            } finally {
                h2.closeConnections();
            }
        } finally {
            worker.shutdownNow();
            worker.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    private void check(String[] serverProtocols, String[] serverCiphers, String[] clientProtocols,
                       String[] clientCiphers, String tlsVersion, HttpClient.Version httpVersion) throws Exception {
        SSLContext context = DefaultServer.getServerSslContext();
        Undertow.Builder builder = Undertow.builder()
                .addHttpsListener(0, "localhost", context)
                .setServerOption(UndertowOptions.ENABLE_HTTP2, true)
                .setIoThreads(1)
                .setWorkerThreads(2)
                .setHandler(exchange -> exchange.getResponseSender().send(exchange.getProtocol().toString()));
        if (serverProtocols != null) {
            builder.setSocketOption(Options.SSL_ENABLED_PROTOCOLS, Sequence.of(serverProtocols));
        }
        if (serverCiphers != null) {
            builder.setSocketOption(Options.SSL_ENABLED_CIPHER_SUITES, Sequence.of(serverCiphers));
        }
        Undertow server = builder.build();
        server.start();
        try {
            int port = ((InetSocketAddress) server.getListenerInfo().get(0).getAddress()).getPort();
            request(port, clientProtocols, clientCiphers, tlsVersion, httpVersion);
        } finally {
            server.stop();
        }
    }

    private void request(int port, String[] clientProtocols, String[] clientCiphers,
                         String tlsVersion, HttpClient.Version httpVersion) throws Exception {
        SSLParameters parameters = new SSLParameters();
        parameters.setProtocols(clientProtocols);
        if (clientCiphers != null) {
            parameters.setCipherSuites(clientCiphers);
        }
        HttpClient client = HttpClient.newBuilder()
                .sslContext(DefaultServer.createClientSslContext("TLS"))
                .sslParameters(parameters)
                .version(HttpClient.Version.HTTP_2)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        HttpResponse<String> response = client.send(HttpRequest.newBuilder(
                URI.create("https://localhost:" + port + "/"))
                .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
        Assert.assertEquals(200, response.statusCode());
        Assert.assertEquals(tlsVersion, response.sslSession().orElseThrow().getProtocol());
        Assert.assertEquals(httpVersion, response.version());
        Assert.assertEquals(httpVersion == HttpClient.Version.HTTP_2 ? "HTTP/2.0" : "HTTP/1.1", response.body());
    }
}
