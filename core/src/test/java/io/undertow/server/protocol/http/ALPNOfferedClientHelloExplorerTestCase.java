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
package io.undertow.server.protocol.http;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.List;
import javax.net.ssl.SSLException;

import org.junit.Assert;
import org.junit.Test;

public class ALPNOfferedClientHelloExplorerTestCase {
    private static final byte[] ALPN = {0, 16, 0, 5, 0, 3, 2, 'h', '2'};
    private static final byte[] TLS13 = {0, 43, 0, 3, 2, 3, 4};
    private static final byte[] MIXED = {0, 43, 0, 5, 4, 3, 4, 3, 3};
    private static final byte[] GREASE = {0, 43, 0, 5, 4, 0x2a, 0x2a, 3, 4};

    @Test
    public void tls13BeforeAlpn() throws Exception {
        assertOffer(true, true, TLS13, ALPN);
    }

    @Test
    public void tls13AfterAlpn() throws Exception {
        assertOffer(true, true, ALPN, TLS13);
    }

    @Test
    public void mixedVersions() throws Exception {
        assertOffer(true, false, ALPN, MIXED);
    }

    @Test
    public void greaseVersion() throws Exception {
        assertOffer(true, true, GREASE, ALPN);
    }

    @Test
    public void legacyClientHello() throws Exception {
        assertOffer(false, false, ALPN);
    }

    @Test
    public void noAlpn() throws Exception {
        Assert.assertNull(ALPNOfferedClientHelloExplorer.parseClientHello(hello(TLS13)));
    }

    @Test(expected = SSLException.class)
    public void invalidVersionLength() throws Exception {
        ALPNOfferedClientHelloExplorer.parseClientHello(hello(ALPN, new byte[]{0, 43, 0, 3, 4, 3, 4}));
    }

    @Test(expected = SSLException.class)
    public void oddVersionLength() throws Exception {
        ALPNOfferedClientHelloExplorer.parseClientHello(hello(ALPN, new byte[]{0, 43, 0, 4, 3, 3, 4, 3}));
    }

    @Test(expected = SSLException.class)
    public void duplicateSupportedVersions() throws Exception {
        ALPNOfferedClientHelloExplorer.parseClientHello(hello(TLS13, ALPN, TLS13));
    }

    @Test(expected = SSLException.class)
    public void truncatedExtension() throws Exception {
        ALPNOfferedClientHelloExplorer.parseClientHello(hello(ALPN, new byte[]{0, 43, 0, 8, 2, 3, 4}));
    }

    @Test(expected = BufferUnderflowException.class)
    public void incompleteTlsRecord() throws Exception {
        ByteBuffer buffer = hello(ALPN, TLS13);
        buffer.limit(buffer.limit() - 1);
        ALPNOfferedClientHelloExplorer.parseClientHello(buffer);
    }

    private void assertOffer(boolean tls13, boolean tls13Only, byte[]... extensions) throws Exception {
        ByteBuffer buffer = hello(extensions);
        ALPNOfferedClientHelloExplorer.ClientHello offer = ALPNOfferedClientHelloExplorer.parseClientHello(buffer);
        Assert.assertNotNull(offer);
        Assert.assertEquals(tls13, offer.tls13);
        Assert.assertEquals(tls13Only, offer.tls13Only);
        Assert.assertEquals(List.of(0x1301, 0xc02f), offer.ciphers);
        Assert.assertEquals(0, buffer.position());
    }

    private static ByteBuffer hello(byte[]... extensions) {
        int extensionLength = 0;
        for (byte[] extension : extensions) {
            extensionLength += extension.length;
        }
        int bodyLength = 2 + 32 + 1 + 2 + 4 + 2 + 2 + extensionLength;
        ByteBuffer buffer = ByteBuffer.allocate(5 + 4 + bodyLength);
        buffer.put((byte) 22).putShort((short) 0x0303).putShort((short) (4 + bodyLength));
        buffer.put((byte) 1).put((byte) (bodyLength >>> 16)).putShort((short) bodyLength);
        buffer.putShort((short) 0x0303).put(new byte[32]).put((byte) 0);
        buffer.putShort((short) 4).putShort((short) 0x1301).putShort((short) 0xc02f);
        buffer.put((byte) 1).put((byte) 0).putShort((short) extensionLength);
        for (byte[] extension : extensions) {
            buffer.put(extension);
        }
        return buffer.flip();
    }
}
