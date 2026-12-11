package io.undertow.server;

import io.undertow.UndertowLogger;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.security.AccessController;
import java.security.PrivilegedAction;
import java.util.LinkedList;
import java.util.Queue;

/**
 * {@link DirectByteBufferDeallocator} Utility class used to free direct buffer memory.
 */
public final class DirectByteBufferDeallocator {
    private static final int DEALLOCATION_DELAY_MILLIS = 100;
    private static final Method invokeCleaner;
    private static final ThreadLocal<Queue<QueuedByteBuffer>> bufferQueue;
    private static final Unsafe UNSAFE;

    static {
        bufferQueue = ThreadLocal.withInitial(()-> new LinkedList());
        Method tmpInvokeCleaner = null;
        Unsafe tmpUnsafe = null;
        try {
            tmpUnsafe = getUnsafe();
            tmpInvokeCleaner = getDeclaredMethod(tmpUnsafe, "invokeCleaner", ByteBuffer.class);
        } catch (Throwable t) {
            UndertowLogger.ROOT_LOGGER.directBufferDeallocatorInitializationFailed(t);
        }
        invokeCleaner = tmpInvokeCleaner;
        UNSAFE = tmpUnsafe;
    }

    private DirectByteBufferDeallocator() {
        // Utility Class
    }

    /**
     * Attempts to deallocate the underlying direct memory.
     * This is a no-op for buffers where {@link ByteBuffer#isDirect()} returns false.
     *
     * @param buffer to deallocate
     */
    public static void free(ByteBuffer buffer) {
        if (invokeCleaner != null && buffer != null && buffer.isDirect()) {
            try {
                // queue
                final Queue<QueuedByteBuffer> queuedByteBuffers = bufferQueue.get();
                // only clean buffers that have been returned DEALLOCATION_DELAY_MIILLIS ms ago
                final long targetTimeMillis = System.currentTimeMillis() - DEALLOCATION_DELAY_MILLIS;
                QueuedByteBuffer queuedByteBuffer = queuedByteBuffers.peek();
                while (queuedByteBuffer != null) {
                    if (queuedByteBuffer.timeStamp > targetTimeMillis) {
                        break;
                    }
                    queuedByteBuffers.remove();
                    if (queuedByteBuffer.byteBuffer != null) {
                        invokeCleaner.invoke(UNSAFE, queuedByteBuffer.byteBuffer);
                    }
                    queuedByteBuffer = queuedByteBuffers.peek();
                }
                // put the buffer to be cleaned in the queue
                // the goal here is to create a delay to make sure
                // that the buffer is not immediately deallocated
                // as there is a small window of time in which the
                // buffer is still accessible via local variables;
                // if a direct buffer is cleaned and then written to
                // or read from, the behavior of the sdk is unpredictable
                queuedByteBuffers.add(new QueuedByteBuffer(buffer));
            } catch (Throwable t) {
                UndertowLogger.ROOT_LOGGER.directBufferDeallocationFailed(t);
            }
        }
    }

    private static Unsafe getUnsafe() {
        if (System.getSecurityManager() != null) {
            return AccessController.doPrivileged(new PrivilegedAction<Unsafe>() {
                public Unsafe run() {
                    return getUnsafe0();
                }
            });
        }
        return getUnsafe0();
    }

    private static Unsafe getUnsafe0() {
        try {
            Field theUnsafe = Unsafe.class.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            return (Unsafe) theUnsafe.get(null);
        } catch (Throwable t) {
            throw new RuntimeException("JDK did not allow accessing unsafe", t);
        }
    }

    private static Method getDeclaredMethod(Unsafe tmpUnsafe, String methodName, Class<?>... parameterTypes) {
        if (System.getSecurityManager() != null) {
            return AccessController.doPrivileged(new PrivilegedAction<Method>() {
                @Override
                public Method run() {
                    return getDeclaredMethod0(tmpUnsafe, methodName, parameterTypes);
                }
            });
        }
        return getDeclaredMethod0(tmpUnsafe, methodName, parameterTypes);
    }

    private static Method getDeclaredMethod0(Unsafe tmpUnsafe, String methodName, Class<?>... parameterTypes) {
        try {
            Method method = tmpUnsafe.getClass().getDeclaredMethod(methodName, parameterTypes);
            method.setAccessible(true);
            return method;
        } catch (Throwable t) {
            throw new RuntimeException("JDK did not allow accessing method", t);
        }
    }

    private static class QueuedByteBuffer {
        final long timeStamp;
        final ByteBuffer byteBuffer;

        QueuedByteBuffer(ByteBuffer byteBuffer) {
            this.timeStamp = System.currentTimeMillis();
            this.byteBuffer = byteBuffer;
        }
    }
}
