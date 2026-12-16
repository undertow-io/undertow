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

import org.junit.Assert;
import org.junit.Test;

public class ALPNLimitingSSLEngineTestCase {

    @Test
    public void tls13Only() {
        Assert.assertTrue(ALPNLimitingSSLEngine.isTls13Only(new String[]{"TLSv1.3"}));
    }

    @Test
    public void tls13WithSslv2Hello() {
        Assert.assertTrue(ALPNLimitingSSLEngine.isTls13Only(new String[]{"SSLv2Hello", "TLSv1.3"}));
    }

    @Test
    public void mixedVersionsWithSslv2Hello() {
        Assert.assertFalse(ALPNLimitingSSLEngine.isTls13Only(new String[]{"SSLv2Hello", "TLSv1.3", "TLSv1.2"}));
    }

    @Test
    public void noTls13() {
        Assert.assertFalse(ALPNLimitingSSLEngine.isTls13Only(new String[]{"SSLv2Hello"}));
        Assert.assertFalse(ALPNLimitingSSLEngine.isTls13Only(new String[]{"TLSv1.2"}));
        Assert.assertFalse(ALPNLimitingSSLEngine.isTls13Only(new String[0]));
    }
}
