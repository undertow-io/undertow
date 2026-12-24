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

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Writes a large response in non blocking mode using {@link ServletOutputStream#write(ByteBuffer)}, re-using a single
 * {@code byte[]} backed buffer. The buffer is only ever mutated after {@code isReady()} returned {@code true}, which is
 * exactly what the Jakarta Servlet 6.1 contract for {@code write(ByteBuffer)} allows.
 * <p>
 * The buffer is scrubbed with {@code 0x00} before being re-filled with the payload byte, so that any part of the
 * response the container serves from a stale/unwritten buffer shows up as a run of zeroes on the wire.
 */
public class AsyncByteBufferOutputStreamServlet extends HttpServlet {

    public static final int CHUNK_SIZE = 16 * 1024; // 16KB each chunk
    public static final int CHUNKS = 192; // 16KB * 192 = 3MB
    public static final int RESPONSE_SIZE = CHUNK_SIZE * CHUNKS;
    public static final byte PAYLOAD = 'A';

    @Override
    protected void doGet(final HttpServletRequest req, final HttpServletResponse resp) throws ServletException, IOException {
        final boolean useByteArray = req.getParameter("useByteArray") != null;
        resp.setContentLength(RESPONSE_SIZE);
        resp.setContentType("application/octet-stream");

        final AsyncContext context = req.startAsync();
        context.setTimeout(60000);
        final ServletOutputStream out = resp.getOutputStream();

        final byte[] backing = new byte[CHUNK_SIZE];
        final ByteBuffer buffer = ByteBuffer.wrap(backing);

        out.setWriteListener(new WriteListener() {

            private int chunksSent = 0;

            @Override
            public void onWritePossible() throws IOException {
                while (out.isReady()) {
                    // legal per the servlet spec: isReady() returned true, so the container is done with the buffer
                    Arrays.fill(backing, (byte) 0x00);
                    if (chunksSent >= CHUNKS) {
                        context.complete();
                        return;
                    }
                    Arrays.fill(backing, PAYLOAD);
                    buffer.clear();
                    chunksSent++;
                    if (useByteArray) {
                        out.write(backing, 0, backing.length);
                    } else {
                        out.write(buffer);
                    }
                }
            }

            @Override
            public void onError(final Throwable t) {
                context.complete();
            }
        });
    }
}
