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

package io.undertow.server.session;

import io.undertow.UndertowMessages;

final class SessionConfigUtil {

    private static final String QUOTE_CHAR = "\"";

    private SessionConfigUtil() {
        // forbidden instantiation
    }

    static String trimQuotes(final String sessionId) {
        final boolean firstIsQuote = sessionId != null && sessionId.startsWith(QUOTE_CHAR);
        final boolean lastIsQuote = sessionId != null && sessionId.endsWith(QUOTE_CHAR);
        if ((firstIsQuote != lastIsQuote) || (firstIsQuote && sessionId.length() < 2)) {
            throw UndertowMessages.MESSAGES.invalidCookieValue(QUOTE_CHAR);
        }
        return firstIsQuote ? sessionId.substring(1, sessionId.length() - 1) : sessionId;
    }
}
