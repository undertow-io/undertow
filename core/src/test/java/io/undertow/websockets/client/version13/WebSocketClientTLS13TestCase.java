/*
 * JBoss, Home of Professional Open Source.
 * Copyright 2026 Red Hat, Inc., and individual contributors
 * as indicated by the @author tags.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

package io.undertow.websockets.client.version13;

import io.undertow.protocols.ssl.UndertowXnioSsl;
import io.undertow.server.HttpHandler;
import io.undertow.testutils.DefaultServer;
import io.undertow.testutils.HttpOneOnly;
import io.undertow.util.StringWriteChannelListener;
import io.undertow.websockets.client.WebSocketClient;
import io.undertow.websockets.core.AbstractReceiveListener;
import io.undertow.websockets.core.BufferedTextMessage;
import io.undertow.websockets.core.StreamSinkFrameChannel;
import io.undertow.websockets.core.WebSocketChannel;
import io.undertow.websockets.core.WebSocketFrameType;
import io.undertow.websockets.core.protocol.server.AutobahnWebSocketServer;
import org.junit.AfterClass;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.xnio.IoFuture;
import org.xnio.OptionMap;
import org.xnio.Options;
import org.xnio.Sequence;
import org.xnio.Xnio;
import org.xnio.XnioWorker;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.URI;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static io.undertow.testutils.StopServerWithExternalWorkerUtils.stopWorker;
import static org.junit.Assert.assertEquals;

/**
 * UNDERTOW-2236: a TLS 1.3 client handshake must not stall when the whole server flight
 * (ServerHello ... Finished) is already buffered when the client sends its middlebox compatibility
 * ChangeCipherSpec. The Undertow SSL server writes its whole TLS 1.3 flight in one write, so on loopback
 * the client reads it in one go, which is the condition that triggered the stall.
 */
@RunWith(DefaultServer.class)
@HttpOneOnly
public class WebSocketClientTLS13TestCase {

    private static final int CONNECTIONS = 5;

    private static XnioWorker worker;

    private static final AtomicReference<String> serverProtocol = new AtomicReference<>();

    @BeforeClass
    public static void setup() throws IOException {
        final HttpHandler autobahn = AutobahnWebSocketServer.getRootHandler();
        DefaultServer.setRootHandler(exchange -> {
            serverProtocol.set(exchange.getConnection().getSslSessionInfo().getSSLSession().getProtocol());
            autobahn.handleRequest(exchange);
        });
        Xnio xnio = Xnio.getInstance(DefaultServer.class.getClassLoader());
        worker = xnio.createWorker(OptionMap.builder()
                .set(Options.WORKER_IO_THREADS, 2)
                .set(Options.TCP_NODELAY, true)
                .getMap());
        DefaultServer.startSSLServer(DefaultServer.getServerSslContext(),
                OptionMap.create(Options.SSL_ENABLED_PROTOCOLS, Sequence.of("TLSv1.3")));
    }

    @AfterClass
    public static void stopAndShutdown() throws IOException {
        DefaultServer.stopSSLServer();
        stopWorker(worker);
    }

    @Test
    public void testTextMessageWssTLS13() throws Exception {
        SSLContext clientSslContext = null;
        try {
            clientSslContext = DefaultServer.createClientSslContext("TLSv1.3");
        } catch (Throwable e) {
            // Don't try to run test if TLS 1.3 is not supported
            Assume.assumeNoException(e);
        }
        final URI uri = new URI("wss://" + DefaultServer.getHostAddress("default") + ":" + DefaultServer.getHostSSLPort("default"));
        for (int i = 0; i < CONNECTIONS; i++) {
            // a new UndertowXnioSsl/SSLContext each time, so that every connection does a full handshake
            UndertowXnioSsl ssl = new UndertowXnioSsl(Xnio.getInstance(), OptionMap.EMPTY,
                    i == 0 ? clientSslContext : DefaultServer.createClientSslContext("TLSv1.3"));
            serverProtocol.set(null);
            IoFuture<WebSocketChannel> future = WebSocketClient.connectionBuilder(worker, DefaultServer.getBufferPool(), uri)
                    .setSsl(ssl)
                    .connect();
            IoFuture.Status status = future.await(10, TimeUnit.SECONDS);
            if (status != IoFuture.Status.DONE) {
                future.cancel();
            }
            assertEquals("connection " + i + " did not open", IoFuture.Status.DONE, status);
            assertEquals("TLSv1.3", serverProtocol.get());
            assertEcho(future.get());
        }
    }

    private static void assertEcho(WebSocketChannel webSocketChannel) throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<String> result = new AtomicReference<>();
        webSocketChannel.getReceiveSetter().set(new AbstractReceiveListener() {
            @Override
            protected void onFullTextMessage(WebSocketChannel channel, BufferedTextMessage message) throws IOException {
                result.set(message.getData());
                latch.countDown();
            }

            @Override
            protected void onError(WebSocketChannel channel, Throwable error) {
                super.onError(channel, error);
                error.printStackTrace();
                latch.countDown();
            }
        });
        webSocketChannel.resumeReceives();

        StreamSinkFrameChannel sendChannel = webSocketChannel.send(WebSocketFrameType.TEXT);
        new StringWriteChannelListener("Hello World").setup(sendChannel);

        latch.await(10, TimeUnit.SECONDS);
        assertEquals("Hello World", result.get());
        webSocketChannel.sendClose();
    }
}
