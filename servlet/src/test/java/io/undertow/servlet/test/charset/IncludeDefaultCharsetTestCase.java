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

package io.undertow.servlet.test.charset;

import static io.undertow.servlet.Servlets.servlet;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

import org.apache.http.HttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import io.undertow.servlet.test.util.DeploymentUtils;
import io.undertow.testutils.DefaultServer;
import io.undertow.testutils.HttpClientUtils;
import io.undertow.testutils.TestHttpClient;
import io.undertow.util.Headers;
import io.undertow.util.StatusCodes;

/**
 * Tests for the default charset when getWriter() is first called inside an include.
 */
@RunWith(DefaultServer.class)
public class IncludeDefaultCharsetTestCase {

    private static final char NON_ASCII = 0xE9;

    @BeforeClass
    public static void setup() {
        DeploymentUtils.setupServlet((deploymentInfo, servletContext) -> deploymentInfo.setDefaultEncoding("UTF-8"),
                servlet("text", TextServlet.class).addMapping("/text"),
                servlet("lateContentType", LateContentTypeServlet.class).addMapping("/lateContentType"),
                servlet("wrappedForward", WrappedForwardServlet.class).addMapping("/wrappedForward"),
                servlet("stream", StreamServlet.class).addMapping("/stream"),
                servlet("binary", BinaryServlet.class).addMapping("/binary"),
                servlet("writer", WriterServlet.class).addMapping("/writer"),
                servlet("charsetChanger", CharsetChangingServlet.class).addMapping("/charsetChanger"),
                servlet("nested", NestedIncludeServlet.class).addMapping("/nested"),
                servlet("writerOrStream", WriterOrStreamServlet.class).addMapping("/writerOrStream"));
    }

    @Test
    public void testDefaultCharsetIsSentWhenIncludeCallsGetWriterFirst() throws IOException {
        assertText("/writer", "text/html", "text/html;charset=UTF-8", StandardCharsets.UTF_8);
        assertText("/nested", "text/html", "text/html;charset=UTF-8", StandardCharsets.UTF_8);
    }

    @Test
    public void testExplicitCharsetIsKept() throws IOException {
        assertText("/writer", "text/html;charset=ISO-8859-1", "text/html;charset=ISO-8859-1", StandardCharsets.ISO_8859_1);
    }

    @Test
    public void testIncludeCannotChangeCharsetOrContentType() throws IOException {
        assertText("/charsetChanger", "text/html", "text/html;charset=UTF-8", StandardCharsets.UTF_8);
        assertText("/charsetChanger", "text/html;charset=ISO-8859-1", "text/html;charset=ISO-8859-1", StandardCharsets.ISO_8859_1);
    }

    @Test
    public void testFailedGetWriterDoesNotChangeContentType() throws IOException {
        assertResponse("/binary?include=true", "image/png", new byte[]{1, 2});
        assertResponse("/binary?include=false", "image/png", new byte[]{1, 2});
    }

    @Test
    public void testCharsetCannotBeChangedOnceIncludeCalledGetWriter() throws IOException {
        byte[] expectedBody = String.valueOf(NON_ASCII).getBytes(StandardCharsets.UTF_8);
        assertResponse("/lateContentType", "text/html; charset=UTF-8", expectedBody);
    }

    @Test
    public void testWrappedForwardToStreamDoesNotAddCharset() throws IOException {
        assertResponse("/wrappedForward?contentType=image/png", "image/png", new byte[]{1});
        assertResponse("/wrappedForward?contentType=text/html", "text/html", new byte[]{1});
    }

    private static void assertText(String include, String contentType, String expectedContentType, Charset expectedCharset) throws IOException {
        // one character is written by the included servlet, and one by the including servlet
        byte[] expectedBody = new String(new char[]{NON_ASCII, NON_ASCII}).getBytes(expectedCharset);
        assertResponse("/text?include=" + include + "&contentType=" + URLEncoder.encode(contentType, StandardCharsets.UTF_8), expectedContentType, expectedBody);
    }

    private static void assertResponse(String path, String expectedContentType, byte[] expectedBody) throws IOException {
        TestHttpClient client = new TestHttpClient();
        try {
            HttpResponse result = client.execute(new HttpGet(DefaultServer.getDefaultServerURL() + "/servletContext" + path));
            Assert.assertEquals(StatusCodes.OK, result.getStatusLine().getStatusCode());
            byte[] body = HttpClientUtils.readRawResponse(result);
            Assert.assertEquals(expectedContentType, result.getFirstHeader(Headers.CONTENT_TYPE_STRING).getValue());
            Assert.assertArrayEquals(expectedBody, body);
        } finally {
            client.getConnectionManager().shutdown();
        }
    }

    /**
     * Does not call getWriter() until the include is done, like a JSP that has not flushed its buffer yet.
     */
    public static class TextServlet extends HttpServlet {
        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
            resp.setContentType(req.getParameter("contentType"));
            req.getRequestDispatcher(req.getParameter("include")).include(req, resp);
            resp.getWriter().write(NON_ASCII);
        }
    }

    public static class LateContentTypeServlet extends HttpServlet {
        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
            resp.setContentType("text/html");
            req.getRequestDispatcher("/writer").include(req, resp);
            resp.setContentType("text/html;charset=ISO-8859-1");
        }
    }

    /**
     * When the response is wrapped, the container itself tries getWriter() after the forward in order to close it.
     */
    public static class WrappedForwardServlet extends HttpServlet {
        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
            req.getRequestDispatcher("/stream").forward(req, new HttpServletResponseWrapper(resp));
        }
    }

    public static class StreamServlet extends HttpServlet {
        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            resp.setContentType(req.getParameter("contentType"));
            resp.getOutputStream().write(1);
        }
    }

    public static class WriterServlet extends HttpServlet {
        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            resp.getWriter().write(NON_ASCII);
        }
    }

    public static class NestedIncludeServlet extends HttpServlet {
        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
            req.getRequestDispatcher("/writer").include(req, resp);
        }
    }

    public static class CharsetChangingServlet extends HttpServlet {
        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            resp.setCharacterEncoding("UTF-16");
            resp.setContentType("text/plain;charset=UTF-16");
            resp.getWriter().write(NON_ASCII);
        }
    }

    public static class BinaryServlet extends HttpServlet {
        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
            resp.setContentType("image/png");
            resp.getOutputStream().write(1);
            if (Boolean.parseBoolean(req.getParameter("include"))) {
                req.getRequestDispatcher("/writerOrStream").include(req, resp);
            } else {
                writeWithWriterOrStream(resp);
            }
        }
    }

    public static class WriterOrStreamServlet extends HttpServlet {
        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            writeWithWriterOrStream(resp);
        }
    }

    private static void writeWithWriterOrStream(HttpServletResponse resp) throws IOException {
        try {
            resp.getWriter().write(NON_ASCII);
        } catch (IllegalStateException expected) {
            resp.getOutputStream().write(2);
        }
    }
}
