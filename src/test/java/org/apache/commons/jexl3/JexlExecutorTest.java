/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.apache.commons.jexl3;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.apache.commons.jexl3.internal.Script;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests executing scripts with a timeout.
 */
class JexlExecutorTest extends JexlTestCase {

    /** Methods that make cancelling a script harder. */
    public static class Hostile implements AutoCloseable {
        volatile boolean cleaned;
        volatile boolean closed;

        public void cancelled(final JexlScript script) {
            final Script.Callable callable = (Script.Callable) script.callable(null);
            callable.cancel();
            assertThrows(JexlException.Cancel.class, callable::call);
        }

        public void clean() {
            cleaned = true;
        }

        @Override
        public void close() throws InterruptedException {
            Thread.sleep(10);
            closed = true;
        }

        public Object fail(final boolean error) {
            if (error) {
                throw new AssertionError("fail");
            }
            throw new IllegalStateException("fail");
        }

        public Object run(final JexlExecutor timed, final JexlScript script) {
            return timed.execute(script, null);
        }

        public void sleep(final long ms) throws InterruptedException {
            Thread.sleep(ms);
        }

        public void sleepQuietly(final long ms) {
            try {
                Thread.sleep(ms);
            } catch (final InterruptedException xint) {
                // swallow the interruption
            }
        }

        public Object swallow(final JexlScript script) {
            try {
                return script.execute(null);
            } catch (final JexlException xjexl) {
                return null;
            }
        }

        public void timeout(final JexlExecutor timed, final JexlScript script) {
            assertThrows(JexlException.Timeout.class, () -> timed.execute(script, null));
        }
    }

    /** A namespace whose close() returns once interrupted, leaving the interrupt pending. */
    public static class Lingering {
        public void close() {
            while (!Thread.currentThread().isInterrupted()) {
                Thread.yield();
            }
        }

        public int value() {
            return 42;
        }
    }

    /** Long enough for any script that terminates by itself. */
    private static final Duration LONG = Duration.ofSeconds(30);

    /** For scripts that never terminate. */
    private static final Duration SHORT = Duration.ofMillis(50);

    /** Scripts that never terminate by themselves. */
    private static final String[] FOREVER = {
        "while (true);",
        "while (true) { try { while (true); } catch (let e) { } }",
        "while (true) { try { while (true); } finally { continue; } }",
        "(() -> { while (true); })()",
        "(() -> { while (true) { (() -> { while (true); })() } })()",
        "while (true) { h.swallow(() -> { while (true); }) }",
        "h.swallow(() -> { while (true) { h.swallow(() -> { while (true); }) } })",
        "while (true) { try { h.sleep(60000) } catch (let e) { } }",
        "while (true) { h.sleepQuietly(60000) }",
        "(() -> { while (true) { h.sleepQuietly(60000) } })()",
        "'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa!' =~ '(.*a){25}b'"
    };

    private ExecutorService service;

    JexlExecutorTest() {
        super("JexlExecutorTest");
    }

    @BeforeEach
    @Override
    public void setUp() {
        service = Executors.newSingleThreadExecutor();
    }

    @AfterEach
    @Override
    public void tearDown() throws Exception {
        service.shutdownNow();
        // fails if any script survived
        assertTrue(service.awaitTermination(10, TimeUnit.SECONDS));
        super.tearDown();
    }

    @Test
    void testArguments() {
        assertThrows(NullPointerException.class, () -> new JexlExecutor(null, LONG));
        assertThrows(NullPointerException.class, () -> new JexlExecutor(service, null));
        assertThrows(IllegalArgumentException.class, () -> new JexlExecutor(service, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new JexlExecutor(service, Duration.ofMillis(-1)));
        assertThrows(NullPointerException.class, () -> new JexlExecutor(service, LONG, null));
        assertThrows(IllegalArgumentException.class, () -> new JexlExecutor(service, LONG, Duration.ofMillis(-1)));
    }

    @Test
    void testCallerInterrupted() throws Exception {
        final JexlScript script = JEXL.createScript("while (true);");
        final JexlExecutor timed = new JexlExecutor(service, LONG);
        Thread.currentThread().interrupt();
        try {
            final JexlException.Cancel xcancel = assertThrows(JexlException.Cancel.class, () -> timed.execute(script, null));
            assertFalse(xcancel instanceof JexlException.Timeout);
        } finally {
            // the interruption is preserved, clear it
            assertTrue(Thread.interrupted());
        }
        // the only thread is available again
        assertEquals(42, timed.execute(JEXL.createScript("42"), null));
    }

    @Test
    void testCallerRuns() {
        final ExecutorService saturated = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new SynchronousQueue<>(),
                new ThreadPoolExecutor.CallerRunsPolicy());
        try {
            final CountDownLatch latch = new CountDownLatch(1);
            saturated.submit(() -> latch.await(30, TimeUnit.SECONDS));
            final JexlExecutor timed = new JexlExecutor(saturated, SHORT);
            assertThrows(RejectedExecutionException.class, () -> timed.execute(JEXL.createScript("while (true);"), null));
        } finally {
            saturated.shutdownNow();
        }
    }

    @Test
    void testError() {
        final JexlExecutor timed = new JexlExecutor(service, LONG);
        final JexlEngine jexl = new JexlBuilder().strict(true).silent(false).create();
        final JexlException.Variable xvar = assertThrows(JexlException.Variable.class,
                () -> timed.evaluate(jexl.createExpression("x + y"), new MapContext()));
        assertEquals("x", xvar.getVariable());
        final JexlScript fail = jexl.createScript("h.fail(e)", "h", "e");
        final JexlException xjexl = assertThrows(JexlException.class, () -> timed.execute(fail, null, new Hostile(), false));
        assertSame(IllegalStateException.class, xjexl.getCause().getClass());
        final JexlEngine silent = new JexlBuilder().strict(true).silent(true).create();
        assertNull(timed.evaluate(silent.createExpression("x + y"), new MapContext()));
    }

    @Test
    void testForkJoinPool() throws Exception {
        // cancelling a future of this pool does not interrupt its thread
        final ExecutorService pool = new ForkJoinPool(1);
        try {
            final JexlScript script = JEXL.createScript("try { h.sleep(60000) } finally { h.clean() }", "h");
            final Hostile aborted = new Hostile();
            assertThrows(JexlException.Timeout.class, () -> new JexlExecutor(pool, SHORT).execute(script, null, aborted));
            final Hostile interrupted = new Hostile();
            assertThrows(JexlException.Timeout.class, () -> new JexlExecutor(pool, SHORT, LONG).execute(script, null, interrupted));
            assertFalse(aborted.cleaned);
            assertTrue(interrupted.cleaned);
        } finally {
            pool.shutdown();
        }
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
    }

    @Test
    void testGrace() {
        final String[] sources = {
            "try (let r = h) { while (true); } finally { h.sleep(10); h.clean() }",
            "try (let r = h) { h.sleep(60000) } finally { h.sleep(10); h.clean() }",
            "try (let r = h) { (() -> { while (true); })() } finally { h.sleep(10); h.clean() }",
            "(() -> { try (let r = h) { h.sleep(60000) } finally { h.sleep(10); h.clean() } })()"
        };
        final JexlExecutor abort = new JexlExecutor(service, SHORT);
        final JexlExecutor grace = new JexlExecutor(service, SHORT, LONG);
        final JexlExecutor idle = new JexlExecutor(service, LONG);
        for (final String src : sources) {
            final JexlScript script = JEXL.createScript(src, "h");
            // the caller waits for the interrupted script
            final Hostile interrupted = new Hostile();
            assertThrows(JexlException.Timeout.class, () -> grace.execute(script, null, interrupted), src);
            assertTrue(interrupted.closed, src);
            assertTrue(interrupted.cleaned, src);
            // resources are closed even when aborting
            final Hostile aborted = new Hostile();
            assertThrows(JexlException.Timeout.class, () -> abort.execute(script, null, aborted), src);
            assertEquals(42, idle.execute(JEXL.createScript("42"), null), src);
            assertTrue(aborted.closed, src);
            assertFalse(aborted.cleaned, src);
        }
    }

    @Test
    void testGraceExpired() {
        final String[] sources = {
            "try { while (true); } finally { while (true); }",
            "try { while (true); } finally { h.sleep(60000) }",
            "(() -> { try { h.sleep(60000) } finally { h.sleepQuietly(60000); while (true); } })()",
            "(() -> { while (true) { h.sleepQuietly(60000) } })()"
        };
        final JexlExecutor grace = new JexlExecutor(service, SHORT, SHORT);
        final JexlExecutor idle = new JexlExecutor(service, LONG);
        for (final String src : sources) {
            final JexlScript script = JEXL.createScript(src, "h");
            assertThrows(JexlException.Timeout.class, () -> grace.execute(script, null, new Hostile()), src);
            // the only thread is available again
            assertEquals(42, idle.execute(JEXL.createScript("42"), null), src);
        }
    }

    @Test
    void testGraceModule() {
        // the interrupted module terminates normally, the script must not be executed
        final JexlEngine jexl = new JexlBuilder().features(JexlFeatures.createAll()).cancellable(false).create();
        final JexlScript script = jexl.createScript("#pragma jexl.module.m \"() -> { while (true); }\"\nh.clean()", "h");
        final Hostile target = new Hostile();
        assertThrows(JexlException.Timeout.class, () -> new JexlExecutor(service, SHORT, LONG).execute(script, null, target));
        assertFalse(target.cleaned);
    }

    @Test
    void testGraceNotStarted() throws Exception {
        // the only thread is busy, the script never runs and there is nothing to wait for
        final CountDownLatch latch = new CountDownLatch(1);
        service.submit(() -> latch.await(60, TimeUnit.SECONDS));
        final Hostile target = new Hostile();
        final JexlExecutor grace = new JexlExecutor(service, SHORT, Duration.ofMinutes(5));
        final long start = System.nanoTime();
        assertThrows(JexlException.Timeout.class, () -> grace.execute(JEXL.createScript("h.clean()", "h"), null, target));
        assertTrue(System.nanoTime() - start < LONG.toNanos());
        latch.countDown();
        assertEquals(42, new JexlExecutor(service, LONG).execute(JEXL.createScript("42"), null));
        assertFalse(target.cleaned);
    }

    @Test
    void testInterruptCleared() throws Exception {
        // namespaces are closed after the script, an interrupt then comes too late; the thread does not keep it
        final JexlContext.NamespaceFunctor functor = context -> new Lingering();
        final JexlEngine jexl = new JexlBuilder().namespaces(Collections.singletonMap("ns", functor)).create();
        final CompletableFuture<Boolean> interrupted = new CompletableFuture<>();
        final ExecutorService pool = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) {
            @Override
            protected void afterExecute(final Runnable task, final Throwable failure) {
                interrupted.complete(Thread.currentThread().isInterrupted());
            }
        };
        try {
            final JexlScript script = jexl.createScript("ns:value()");
            assertThrows(JexlException.Timeout.class, () -> new JexlExecutor(pool, SHORT).execute(script, null));
            assertFalse(interrupted.get(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void testModule() {
        // the module is evaluated before the script
        final JexlEngine jexl = new JexlBuilder().features(JexlFeatures.createAll()).create();
        final JexlScript script = jexl.createScript("#pragma jexl.module.m \"() -> { while (true); }\"\n42");
        assertThrows(JexlException.Timeout.class, () -> new JexlExecutor(service, SHORT).execute(script, null));
        // the only thread is available again
        assertEquals(42, new JexlExecutor(service, LONG).execute(JEXL.createScript("42"), null));
    }

    @Test
    void testNested() {
        // the timeout cancels the inner script, not the one calling it
        final JexlScript script = JEXL.createScript("h.timeout(timed, () -> { while (true); }); 42", "h", "timed");
        assertEquals(42, script.execute(null, new Hostile(), new JexlExecutor(service, SHORT)));
    }

    @Test
    void testNestedCancelled() {
        // the inner script is cancelled before being called, the one calling it is not
        final JexlScript script = JEXL.createScript("h.cancelled(() -> { while (true); }); 42", "h");
        assertEquals(42, new JexlExecutor(service, Duration.ofSeconds(5)).execute(script, null, new Hostile()));
    }

    @Test
    void testNestedSwallowed() {
        // the timeout goes through a lambda, it does not cancel the script calling it
        final JexlScript script = JEXL.createScript("h.swallow(() -> { h.run(timed, s) }); 42", "h", "timed", "s");
        final JexlScript forever = JEXL.createScript("while (true);");
        assertEquals(42, script.execute(null, new Hostile(), new JexlExecutor(service, SHORT), forever));
    }

    @Test
    void testRejected() {
        service.shutdown();
        final JexlExecutor timed = new JexlExecutor(service, LONG);
        assertThrows(RejectedExecutionException.class, () -> timed.execute(JEXL.createScript("42"), null));
    }

    @Test
    void testResult() {
        final JexlExecutor timed = new JexlExecutor(service, LONG);
        final JexlContext context = new MapContext();
        context.set("x", 40);
        assertEquals(42, timed.evaluate(JEXL.createExpression("x + 2"), context));
        assertEquals(42, timed.execute(JEXL.createScript("x + 2"), context));
        final JexlScript add = JEXL.createScript("(a, b) -> { a + b }");
        assertEquals(42, timed.execute(add, null, 40, 2));
        assertEquals(42, timed.execute(add.curry(40), null, 2));
        assertNull(timed.execute(JEXL.createScript("null"), null));
    }

    @Test
    void testTimeout() {
        final JexlExecutor timed = new JexlExecutor(service, SHORT);
        final JexlExecutor idle = new JexlExecutor(service, LONG);
        for (final boolean cancellable : new boolean[] {true, false}) {
            for (final boolean silent : new boolean[] {true, false}) {
                final JexlEngine jexl = new JexlBuilder().cancellable(cancellable).silent(silent).create();
                for (final String src : FOREVER) {
                    final JexlScript script = jexl.createScript(src, "h");
                    final JexlException.Timeout xtimeout = assertThrows(JexlException.Timeout.class,
                            () -> timed.execute(script, null, new Hostile()), src);
                    assertTrue(xtimeout.getMessage().contains("PT0.05S"), xtimeout::getMessage);
                    // the only thread is available again
                    assertEquals(42, idle.execute(jexl.createScript("42"), null), src);
                }
            }
        }
    }
}
