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

package io.undertow.protocols.ajp;

import io.undertow.connector.PooledByteBuffer;

import io.undertow.server.protocol.framed.AbstractFramedStreamSourceChannel;

/**
 * @author Stuart Douglas
 * @deprecated AJP is an inherently insecure protocol. Using HTTP or HTTPS instead is strongly recommended.
 */
@Deprecated(since = "2.4.5", forRemoval = true)
public class AbstractAjpClientStreamSourceChannel extends AbstractFramedStreamSourceChannel<AjpClientChannel,AbstractAjpClientStreamSourceChannel,AbstractAjpClientStreamSinkChannel> {
    public AbstractAjpClientStreamSourceChannel(AjpClientChannel framedChannel, PooledByteBuffer data, long frameDataRemaining) {
        super(framedChannel, data, frameDataRemaining);
    }
}
