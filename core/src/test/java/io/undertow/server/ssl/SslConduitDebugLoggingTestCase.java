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

package io.undertow.server.ssl;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import io.undertow.server.handlers.BlockingHandler;
import io.undertow.testutils.DefaultServer;
import io.undertow.testutils.HttpClientUtils;
import io.undertow.testutils.TestHttpClient;
import io.undertow.util.StatusCodes;
import org.apache.http.HttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.xnio.OptionMap;
import org.xnio.Options;
import org.xnio.Sequence;
import org.xnio.SslClientAuthMode;

/**
 * Verifies that the {@code io.undertow.ssl} category reports the invocations that
 * {@link io.undertow.protocols.ssl.SslConduit} performs against the {@code SSLEngine}, so that a TLS handshake can be
 * followed in a log file.
 *
 * @see <a href="https://issues.redhat.com/browse/UNDERTOW-2368">UNDERTOW-2368</a>
 */
@RunWith(DefaultServer.class)
public class SslConduitDebugLoggingTestCase {

    private static final String SSL_LOGGER_NAME = "io.undertow.ssl";

    /**
     * The handshake that is driven implicitly by the first wrap/unwrap, which is how every ordinary connection is
     * established.
     */
    @Test
    public void sslEngineInvocationsAreLogged() throws IOException, GeneralSecurityException {
        DefaultServer.setRootHandler(new HttpHandler() {
            @Override
            public void handleRequest(final HttpServerExchange exchange) throws Exception {
                exchange.getResponseSender().send("hello");
            }
        });

        final SslLogCapture capture = new SslLogCapture();
        final List<String> messages = capture.messages();
        try {
            DefaultServer.startSSLServer();
            TestHttpClient client = new TestHttpClient();
            client.setSSLContext(DefaultServer.getClientSSLContext());
            try {
                HttpGet get = new HttpGet(DefaultServer.getDefaultServerSSLAddress());
                HttpResponse result = client.execute(get);
                Assert.assertEquals(StatusCodes.OK, result.getStatusLine().getStatusCode());
                Assert.assertEquals("hello", HttpClientUtils.readResponse(result));
            } finally {
                client.getConnectionManager().shutdown();
                DefaultServer.stopSSLServer();
            }
        } finally {
            capture.close();
        }

        Assert.assertFalse("Nothing at all was logged to " + SSL_LOGGER_NAME, messages.isEmpty());
        // the result of every engine invocation, which is the core of what UNDERTOW-2368 asks for
        assertLogged(messages, "handshakeStatus=NEED_TASK");
        // the decisions driven by those results
        assertLogged(messages, "needs an unwrap");
        assertLogged(messages, "needs a wrap");
        assertLogged(messages, "delegated task(s) for");
        // the wrap and unwrap invocations, with handshake records distinguished from application data
        assertLogged(messages, "Invoked wrap on SSL engine");
        assertLogged(messages, "Invoked unwrap on SSL engine");
        assertLogged(messages, "with handshake data");
        assertLogged(messages, "with user data");
        // the negotiated parameters, which is what makes the trace worth reading
        assertLogged(messages, "Handshake finished");
        assertLogged(messages, "protocol=TLSv1.2");
        assertLogged(messages, "cipherSuite=TLS_");
        // every message must identify its connection, otherwise interleaved connections cannot be told apart
        assertLogged(messages, "peer /");
    }

    /**
     * A handshake started explicitly through {@code SslConduit.startHandshake()}, which is the call site
     * UNDERTOW-2368 points at. Nothing reaches it on an ordinary connection: it is only used for renegotiation and
     * by the ALPN client, so a renegotiation is forced here.
     * <p>
     * The server is pinned to TLSv1.2 because TLSv1.3 removed renegotiation, and to
     * {@link SslClientAuthMode#NOT_REQUESTED} because that is the only mode in which
     * {@code ConnectionSSLSessionInfo.renegotiateNoRequest} actually performs a handshake.
     */
    @Test
    public void explicitlyStartedHandshakeIsLogged() throws IOException, GeneralSecurityException {
        DefaultServer.setRootHandler(new BlockingHandler(new HttpHandler() {
            @Override
            public void handleRequest(final HttpServerExchange exchange) throws Exception {
                exchange.getConnection().getSslSessionInfo().renegotiate(exchange, SslClientAuthMode.REQUESTED);
                exchange.getResponseSender().send("renegotiated");
            }
        }));

        final SslLogCapture capture = new SslLogCapture();
        final List<String> messages = capture.messages();
        try {
            DefaultServer.startSSLServer(OptionMap.create(
                    Options.SSL_CLIENT_AUTH_MODE, SslClientAuthMode.NOT_REQUESTED,
                    Options.SSL_ENABLED_PROTOCOLS, Sequence.of("TLSv1.2")));
            TestHttpClient client = new TestHttpClient();
            client.setSSLContext(DefaultServer.getClientSSLContext());
            try {
                HttpGet get = new HttpGet(DefaultServer.getDefaultServerSSLAddress());
                HttpResponse result = client.execute(get);
                Assert.assertEquals(StatusCodes.OK, result.getStatusLine().getStatusCode());
                Assert.assertEquals("renegotiated", HttpClientUtils.readResponse(result));
            } finally {
                client.getConnectionManager().shutdown();
                DefaultServer.stopSSLServer();
            }
        } finally {
            capture.close();
        }

        assertLogged(messages, "Invoking beginHandshake on SSL engine");
        // the detail that only this log site reports
        assertLogged(messages, "clientMode=false");
        assertLogged(messages, "enabledProtocols=[TLSv1.2]");
        // and the renegotiated handshake runs to completion
        assertLogged(messages, "Handshake finished");
    }

    /**
     * Captures everything logged to {@link #SSL_LOGGER_NAME} while it is open, and puts the category back the way it
     * was on close.
     */
    private static final class SslLogCapture implements AutoCloseable {

        private final List<String> messages = new CopyOnWriteArrayList<>();
        private final Logger logger = Logger.getLogger(SSL_LOGGER_NAME);
        private final Level originalLevel = logger.getLevel();
        private final boolean originalUseParentHandlers = logger.getUseParentHandlers();
        private final Handler handler;

        SslLogCapture() {
            handler = new Handler() {
                @Override
                public void publish(LogRecord record) {
                    messages.add(format(record));
                }

                @Override
                public void flush() {
                }

                @Override
                public void close() {
                }
            };
            handler.setLevel(Level.ALL);
            logger.addHandler(handler);
            logger.setLevel(Level.FINE);
            // this category is deliberately very verbose, keep it out of the test console output
            logger.setUseParentHandlers(false);
        }

        List<String> messages() {
            return messages;
        }

        @Override
        public void close() {
            logger.removeHandler(handler);
            logger.setLevel(originalLevel);
            logger.setUseParentHandlers(originalUseParentHandlers);
        }
    }

    /**
     * Renders a record the way the configured formatter would. jboss-logging passes the format string and the
     * arguments through to the handler separately, so they have to be combined here.
     */
    private static String format(LogRecord record) {
        final String message = record.getMessage();
        final Object[] parameters = record.getParameters();
        if (message == null || parameters == null || parameters.length == 0) {
            return message;
        }
        try {
            return String.format(message, parameters);
        } catch (RuntimeException alreadyFormattedOrNotPrintf) {
            return message;
        }
    }

    private static void assertLogged(List<String> messages, String expected) {
        for (String message : messages) {
            if (message != null && message.contains(expected)) {
                return;
            }
        }
        // the full trace runs to hundreds of lines, so only a sample is reported here
        final StringBuilder sample = new StringBuilder();
        for (int i = 0; i < Math.min(messages.size(), 10); i++) {
            sample.append("\n    ").append(messages.get(i));
        }
        Assert.fail("Expected a message containing '" + expected + "', but none of the " + messages.size()
                + " messages logged to " + SSL_LOGGER_NAME + " matched. First few were:" + sample);
    }
}
