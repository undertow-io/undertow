/*
 * JBoss, Home of Professional Open Source.
 * Copyright 2014 Red Hat, Inc., and individual contributors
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

package io.undertow.servlet.test.streams;

import static io.undertow.servlet.test.streams.AsyncByteBufferOutputStreamServlet.PAYLOAD;
import static io.undertow.servlet.test.streams.AsyncByteBufferOutputStreamServlet.RESPONSE_SIZE;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.ServletException;

import io.undertow.servlet.api.ServletInfo;
import io.undertow.servlet.test.util.DeploymentUtils;
import io.undertow.testutils.DefaultServer;
import io.undertow.util.NetworkUtils;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Verifies that a non blocking write of a large response via {@link jakarta.servlet.ServletOutputStream#write(java.nio.ByteBuffer)}
 * is not corrupted when the client applies back pressure.
 * <p>
 * The client deliberately stops reading for a while after sending the request, so that the socket send buffer fills up
 * and the response channel starts returning {@code 0} from {@code write()}. That is the code path where the container
 * has to park the not-yet-written bytes and resume them later.
 */
@RunWith(DefaultServer.class)
public class AsyncByteBufferOutputStreamTestCase {

    public static final String ASYNC_BYTE_BUFFER_SERVLET = "asyncByteBufferOutput";

    @BeforeClass
    public static void setup() throws ServletException {
        DeploymentUtils.setupServlet(
                new ServletInfo(ASYNC_BYTE_BUFFER_SERVLET, AsyncByteBufferOutputStreamServlet.class)
                        .addMapping("/" + ASYNC_BYTE_BUFFER_SERVLET)
                        .setAsyncSupported(true));
    }

    @Test
    public void testWriteByteBufferWithBackPressure() throws Exception {
        runTest(false);
    }

    /**
     * Same scenario, but going through {@code write(byte[], int, int)}. This path was never affected, it is here as a
     * control so that a failure of the {@code ByteBuffer} variant can be attributed to the {@code ByteBuffer} path.
     */
    @Test
    public void testWriteByteArrayWithBackPressure() throws Exception {
        runTest(true);
    }

    private void runTest(boolean useByteArray) throws Exception {
        Assume.assumeFalse(DefaultServer.isAjp());
        Assume.assumeFalse(DefaultServer.isHttps());
        Assume.assumeFalse(DefaultServer.isH2());
        Assume.assumeFalse(DefaultServer.isH2upgrade());
        Assume.assumeFalse(DefaultServer.isProxy());

        final String path = "/servletContext/" + ASYNC_BYTE_BUFFER_SERVLET + (useByteArray ? "?useByteArray=true" : "");
        try (Socket socket = new Socket()) {
            socket.setReceiveBufferSize(4096);
            socket.connect(new InetSocketAddress(NetworkUtils.formatPossibleIpv6Address(DefaultServer.getHostAddress()),
                    DefaultServer.getHostPort()), 10000);
            socket.setSoTimeout(30000);

            final OutputStream request = socket.getOutputStream();
            request.write(("GET " + path + " HTTP/1.1\r\nHost: default\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            request.flush();

            // do not read for a while, so that the server side socket buffer fills up and writes start returning 0
            Thread.sleep(1000);

            final byte[] response = readFully(socket.getInputStream());
            final int headerEnd = indexOfHeaderEnd(response);
            Assert.assertTrue("response did not contain a complete set of headers", headerEnd > 0);
            final String headers = new String(response, 0, headerEnd, StandardCharsets.US_ASCII);
            Assert.assertTrue("unexpected status line: " + headers, headers.startsWith("HTTP/1.1 200 "));
            Assert.assertTrue("expected a content length of " + RESPONSE_SIZE + " but got: " + headers,
                    headers.contains("Content-Length: " + RESPONSE_SIZE));

            final int bodyLength = response.length - headerEnd;
            Assert.assertEquals("wrong number of body bytes received", RESPONSE_SIZE, bodyLength);
            for (int i = 0; i < bodyLength; ++i) {
                if (response[headerEnd + i] != PAYLOAD) {
                    Assert.fail("response body is corrupted: expected 0x" + Integer.toHexString(PAYLOAD) + " at offset "
                            + i + " but found 0x" + Integer.toHexString(response[headerEnd + i] & 0xff)
                            + describeCorruptRun(response, headerEnd, bodyLength, i));
                }
            }
        }
    }

    private static String describeCorruptRun(byte[] response, int headerEnd, int bodyLength, int start) {
        int end = start;
        while (end < bodyLength && response[headerEnd + end] != PAYLOAD) {
            end++;
        }
        return " (corrupt run of " + (end - start) + " bytes starting at offset " + start + ")";
    }

    private static int indexOfHeaderEnd(byte[] data) {
        for (int i = 0; i + 3 < data.length; ++i) {
            if (data[i] == '\r' && data[i + 1] == '\n' && data[i + 2] == '\r' && data[i + 3] == '\n') {
                return i + 4;
            }
        }
        return -1;
    }

    private static byte[] readFully(InputStream in) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream(RESPONSE_SIZE + 1024);
        final byte[] buf = new byte[1024];
        int read;
        while ((read = in.read(buf)) != -1) {
            out.write(buf, 0, read);
        }
        return out.toByteArray();
    }
}
