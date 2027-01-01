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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.Closeable;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.apache.commons.jexl3.internal.Script;
import org.apache.commons.jexl3.internal.introspection.Uberspect;
import org.apache.commons.jexl3.introspection.JexlMethod;
import org.apache.commons.jexl3.introspection.JexlPropertyGet;
import org.apache.commons.jexl3.introspection.JexlUberspect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests executing scripts with a timeout.
 */
class JexlExecutorTest extends JexlTestCase {

    /** A context whose scripts are cancelled through a flag. */
    public static class HandleContext extends MapContext implements JexlContext.CancellationHandle {
        final AtomicBoolean cancellation = new AtomicBoolean();

        @Override
        public AtomicBoolean getCancellation() {
            return cancellation;
        }
    }

    /** An arithmetic whose operators on hostile objects get interrupted. */
    public static class HostileArithmetic extends JexlArithmetic {
        public HostileArithmetic(final boolean strict) {
            super(strict);
        }

        public Object arrayGet(final Hostile h, final Object key) throws InterruptedException {
            return propertyGet(h, key);
        }

        public Object arraySet(final Hostile h, final Object key, final Object value) throws InterruptedException {
            return propertyGet(h, key);
        }

        public boolean contains(final Hostile h, final Object value) throws InterruptedException {
            return startsWith(h, value);
        }

        public boolean endsWith(final Hostile h, final Object value) throws InterruptedException {
            return startsWith(h, value);
        }

        public Object propertyGet(final Hostile h, final Object key) throws InterruptedException {
            Thread.sleep(60000);
            return key;
        }

        public Object propertySet(final Hostile h, final Object key, final Object value) throws InterruptedException {
            return propertyGet(h, key);
        }

        public Object selfAdd(final Hostile h, final Object value) throws InterruptedException {
            return propertyGet(h, value);
        }

        public boolean startsWith(final Hostile h, final Object value) throws InterruptedException {
            Thread.sleep(60000);
            return true;
        }
    }

    /** An object whose constructor, iterator and properties get interrupted. */
    public static class Blocked {
        public Blocked() {
        }

        public Blocked(final long ms) throws InterruptedException {
            Thread.sleep(ms);
        }

        public Object getValue() throws InterruptedException {
            Thread.sleep(60000);
            return null;
        }

        public Iterator<?> iterator() throws InterruptedException {
            Thread.sleep(60000);
            return null;
        }

        public void setValue(final Object value) throws InterruptedException {
            Thread.sleep(60000);
        }
    }

    /** A namespace whose constructor gets interrupted. */
    public static class BlockedNamespace {
        static volatile long delay;

        public BlockedNamespace() throws InterruptedException {
            Thread.sleep(delay);
        }

        public int value() {
            return 42;
        }
    }

    /** Methods that make cancelling a script harder. */
    public static class Hostile implements AutoCloseable {
        volatile boolean cleaned;
        volatile boolean closed;
        volatile boolean closing;
        final CountDownLatch started = new CountDownLatch(1);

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
            closing = true;
            Thread.sleep(10);
            closed = true;
        }

        public AutoCloseable closer(final long ms) {
            return () -> Thread.sleep(ms);
        }

        public Object deferred(final JexlScript script) throws Exception {
            return ((Script) script).deferredCallable(null).call();
        }

        public Object fail(final boolean error) {
            if (error) {
                throw new AssertionError("fail");
            }
            throw new IllegalStateException("fail");
        }

        public Object failInterrupted() {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("unrelated");
        }

        public void interrupt() {
            Thread.currentThread().interrupt();
        }

        public void interrupt(final HandleContext context) {
            context.cancellation.set(true);
            Thread.currentThread().interrupt();
        }

        public void quit() throws InterruptedException {
            throw new InterruptedException();
        }

        public AutoCloseable quitter() {
            return () -> {
                throw new InterruptedException();
            };
        }

        public Object run(final JexlScript script, final HandleContext context) {
            return script.execute(context, this, context);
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

        public Object sleepWrapped(final long ms) {
            try {
                Thread.sleep(ms);
            } catch (final InterruptedException xint) {
                // the recommended way to handle an interruption that can not be declared
                Thread.currentThread().interrupt();
                throw new IllegalStateException(xint);
            }
            return null;
        }

        public Hostile start() {
            started.countDown();
            return this;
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

    /** Runs the annotated statements on another thread. */
    public static class WorkerContext extends MapContext implements JexlContext.AnnotationProcessor {
        final ExecutorService worker = Executors.newSingleThreadExecutor();

        /** Whether the statement is cancelled when waiting for it fails. */
        final boolean cancel;

        public WorkerContext() {
            this(true);
        }

        WorkerContext(final boolean cancel) {
            this.cancel = cancel;
        }

        @Override
        public Object processAnnotation(final String name, final Object[] args, final Callable<Object> statement) throws Exception {
            final Future<Object> future = worker.submit(statement);
            try {
                return future.get();
            } catch (final InterruptedException xinterrupt) {
                if (cancel) {
                    throw xinterrupt;
                }
                Thread.currentThread().interrupt();
                throw new IllegalStateException(xinterrupt);
            } finally {
                if (cancel) {
                    future.cancel(true);
                }
            }
        }
    }

    /** A writer that gets interrupted. */
    public static class HostileWriter extends StringWriter {
        public void print(final Object arg) throws InterruptedException {
            throw new InterruptedException();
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

    /** A namespace whose close() gets interrupted. */
    public static class Quitter {
        public void close() throws InterruptedException {
            throw new InterruptedException();
        }

        public int value() {
            return 42;
        }
    }

    /** Its properties are interrupted. */
    public static class Interrupted {
        public Object get(final String name) throws InterruptedException {
            throw new InterruptedException(name);
        }

        public boolean isBusy() throws InterruptedException {
            throw new InterruptedException();
        }

        public void set(final String name, final Object value) throws InterruptedException {
            throw new InterruptedException(name);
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

    /**
     * Asserts that interrupting the current thread cancels what it is running and that the interrupt is consumed.
     *
     * @param src The description
     * @param call What to run
     */
    private void assertCancelled(final String src, final Callable<?> call) throws Exception {
        final Thread main = Thread.currentThread();
        final Future<?> interrupt = service.submit(() -> {
            Thread.sleep(50);
            main.interrupt();
            return null;
        });
        try {
            assertThrows(JexlException.Cancel.class, call::call, src);
            assertFalse(Thread.interrupted(), src);
        } finally {
            // when failing, do not leave an interrupt to the next test
            Thread.interrupted();
            interrupt.cancel(true);
        }
    }

    @Test
    void testAbortAnnotation() throws Exception {
        // the lambdas called by an annotated statement that another thread runs are aborted with the script
        final JexlScript script = JEXL.createScript("@worker { (() -> { try { while (true); } finally { while (true); } })() }");
        final WorkerContext context = new WorkerContext();
        try {
            assertThrows(JexlException.Timeout.class, () -> new JexlExecutor(service, SHORT).execute(script, context));
        } finally {
            context.worker.shutdown();
        }
        assertTrue(context.worker.awaitTermination(10, TimeUnit.SECONDS));
    }

    @Test
    void testAbortAnnotationWorker() throws Exception {
        // an annotated statement whose thread is never interrupted is aborted even if the script already ended
        final JexlScript inner = JEXL.createScript("@worker { h.sleepQuietly(300); while (true); }", "h");
        final JexlScript direct = JEXL.createScript("s.execute(c, h)", "s", "c", "h");
        final JexlScript callable = JEXL.createScript("s.callable(c, h).call()", "s", "c", "h");
        final JexlScript deferred = JEXL.createScript("s.deferredCallable(c, h).call()", "s", "c", "h");
        // a script that is not cancellable ends without a cancellation
        final JexlEngine lenient = new JexlBuilder().cancellable(false).create();
        final JexlScript stubborn = lenient.createScript(inner.getSourceText(), "h");
        for (final Duration grace : new Duration[] {Duration.ZERO, SHORT}) {
            final JexlExecutor timed = new JexlExecutor(service, SHORT, grace);
            assertWorkerAborted(context -> timed.execute(inner, context, new Hostile()));
            assertWorkerAborted(context -> timed.execute(stubborn, context, new Hostile()));
            for (final JexlScript caller : new JexlScript[] {direct, callable, deferred}) {
                assertWorkerAborted(context -> timed.execute(caller, null, stubborn, context, new Hostile()));
            }
            assertWorkerAborted(context -> timed.execute(direct, null, inner, context, new Hostile()));
            assertWorkerAborted(context -> timed.execute(callable, null, inner, context, new Hostile()));
            assertWorkerAborted(context -> timed.execute(deferred, null, inner, context, new Hostile()));
        }
    }

    private static void assertWorkerAborted(final Consumer<JexlContext> execution) throws Exception {
        final WorkerContext context = new WorkerContext(false);
        try {
            assertThrows(JexlException.Timeout.class, () -> execution.accept(context));
        } finally {
            context.worker.shutdown();
        }
        assertTrue(context.worker.awaitTermination(10, TimeUnit.SECONDS));
    }

    @Test
    void testAbortThenCall() throws Exception {
        // a callable aborted by the script calling it can be called again by another one, or by none
        final long[] delay = {60000};
        final Callable<Object> callable = JEXL.createScript("h.sleep(ms[0]); 42", "h", "ms").callable(null, new Hostile(), delay);
        final JexlScript outer = JEXL.createScript("c.call()", "c");
        assertThrows(JexlException.Timeout.class, () -> new JexlExecutor(service, SHORT).execute(outer, null, callable));
        delay[0] = 0;
        assertEquals(42, new JexlExecutor(service, LONG).execute(JEXL.createScript("42"), null));
        assertEquals(42, callable.call());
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
    void testCloseBlocked() {
        // a close() that blocks does not keep the thread, even if the body swallowed the interrupt
        final String[] sources = {
            "try (let r = h.closer(60000)) { while (true); }",
            "try (let r = h.closer(60000)) { h.sleepQuietly(60000); while (true); }",
            "try (let r = h.closer(60000); let s = h.closer(60000)) { while (true); }",
            "(() -> { try (let r = h.closer(60000)) { while (true); } })()"
        };
        for (final Duration grace : new Duration[] {Duration.ZERO, SHORT}) {
            for (final String src : sources) {
                final JexlScript script = JEXL.createScript(src, "h");
                assertThrows(JexlException.Timeout.class,
                        () -> new JexlExecutor(service, SHORT, grace).execute(script, null, new Hostile()), src);
                // the only thread is available again
                assertEquals(42, new JexlExecutor(service, Duration.ofSeconds(5)).execute(JEXL.createScript("42"), null), src);
            }
        }
    }

    @Test
    void testCloseInterruptedProxy() {
        // a proxy wraps the InterruptedException that close() does not declare
        final Object proxy = Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Closeable.class}, (self, method, args) -> {
            throw new InterruptedException();
        });
        final JexlScript script = JEXL.createScript("try (let r = h) { 42 }", "h");
        try {
            assertThrows(JexlException.Cancel.class, () -> script.execute(null, proxy));
        } finally {
            Thread.interrupted();
        }
    }

    /** Runs a script. */
    public interface Runner {
        Object run(JexlScript script);
    }

    @Test
    void testCancelledProxy() {
        // a cancellation can not be caught, even when thrown through a proxy
        final HandleContext context = new HandleContext();
        context.cancellation.set(true);
        final Runner runner = script -> script.execute(context);
        final Runner proxy = (Runner) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Runner.class},
            (self, method, args) -> method.invoke(runner, args));
        final JexlScript inner = JEXL.createScript("42");
        final JexlScript outer = JEXL.createScript("try { r.run(s) } catch (let e) { 'caught' }", "r", "s");
        for (final Runner r : new Runner[] {runner, proxy}) {
            assertThrows(JexlException.Cancel.class, () -> outer.execute(null, r, inner));
        }
    }

    @Test
    void testCloseBlockedNested() {
        // a script called by another one is cancelled by its own context
        final JexlEngine jexl = new JexlBuilder().cancellable(true).create();
        final HandleContext context = new HandleContext();
        final JexlScript inner = jexl.createScript("try (let r = h.closer(60000)) { h.interrupt(context) }", "h", "context");
        final JexlScript outer = jexl.createScript("h.run(s, context)", "s", "context", "h");
        final JexlException.Cancel xcancel = assertThrows(JexlException.Cancel.class,
                () -> new JexlExecutor(service, Duration.ofSeconds(5)).execute(outer, null, inner, context, new Hostile()));
        assertFalse(xcancel instanceof JexlException.Timeout);
    }

    @Test
    void testCurried() {
        final JexlScript script = JEXL.createScript("(h, x) -> { try { while (true); } finally { while (x); } }");
        for (final Duration grace : new Duration[] {Duration.ZERO, SHORT}) {
            final JexlExecutor timed = new JexlExecutor(service, SHORT, grace);
            assertThrows(JexlException.Timeout.class, () -> timed.execute(script.curry(new Hostile()), null, true));
            // the only thread is available again
            assertEquals(42, new JexlExecutor(service, LONG).execute(JEXL.createScript("42"), null));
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
            "try (let r = h.start()) { while (true); } finally { h.sleep(10); h.clean() }",
            "try (let r = h.start()) { h.sleep(60000) } finally { h.sleep(10); h.clean() }",
            "try (let r = h.start()) { (() -> { while (true); })() } finally { h.sleep(10); h.clean() }",
            "(() -> { try (let r = h.start()) { h.sleep(60000) } finally { h.sleep(10); h.clean() } })()"
        };
        // long enough for a script to start on a busy machine
        final Duration timeout = Duration.ofMillis(200);
        final JexlExecutor abort = new JexlExecutor(service, timeout);
        final JexlExecutor grace = new JexlExecutor(service, timeout, LONG);
        final JexlExecutor idle = new JexlExecutor(service, LONG);
        for (final String src : sources) {
            final JexlScript script = JEXL.createScript(src, "h");
            // the caller waits for the interrupted script
            final Hostile interrupted = new Hostile();
            assertThrows(JexlException.Timeout.class, () -> grace.execute(script, null, interrupted), src);
            assumeTrue(interrupted.started.getCount() == 0, "script did not start");
            assertTrue(interrupted.closed, src);
            assertTrue(interrupted.cleaned, src);
            // resources are closed even when aborting, although close() may be interrupted
            final Hostile aborted = new Hostile();
            assertThrows(JexlException.Timeout.class, () -> abort.execute(script, null, aborted), src);
            assumeTrue(aborted.started.getCount() == 0, "script did not start");
            assertEquals(42, idle.execute(JEXL.createScript("42"), null), src);
            assertTrue(aborted.closing, src);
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
    void testFutureCancelled() {
        final ExecutorService pool = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) {
            @Override
            protected void beforeExecute(final Thread thread, final Runnable task) {
                ((Future<?>) task).cancel(false);
            }
        };
        try {
            final JexlException.Cancel xcancel = assertThrows(JexlException.Cancel.class,
                    () -> new JexlExecutor(pool, LONG).execute(JEXL.createScript("42"), null));
            assertFalse(xcancel instanceof JexlException.Timeout);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void testFutureCancelledRunning() throws Exception {
        final BlockingQueue<Future<?>> running = new LinkedBlockingQueue<>();
        final ExecutorService pool = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) {
            @Override
            protected void beforeExecute(final Thread thread, final Runnable task) {
                running.add((Future<?>) task);
            }
        };
        try {
            final Hostile target = new Hostile();
            service.submit(() -> {
                target.started.await();
                return running.take().cancel(false);
            });
            final JexlScript script = JEXL.createScript("h.start(); while (true);", "h");
            assertThrows(JexlException.Cancel.class, () -> new JexlExecutor(pool, LONG).execute(script, null, target));
            // the script is aborted, it does not keep the thread
            pool.shutdown();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void testInterruptBlocked() throws Exception {
        final String[] sources = {
            "try { ns:value() } catch (let e) { }; 7",
            "for (let x : b) { }; 7",
            "try { new(c, 60000L) } catch (let e) { }; 7"
        };
        for (final boolean strict : new boolean[] {true, false}) {
            final JexlEngine jexl = new JexlBuilder().features(JexlFeatures.createAll()).strict(strict).cancellable(true).cache(16)
                    .namespaces(Collections.singletonMap("ns", BlockedNamespace.class)).create();
            BlockedNamespace.delay = 60000;
            for (final String src : sources) {
                final JexlScript script = jexl.createScript(src, "b", "c");
                assertCancelled(src, () -> script.execute(null, new Blocked(), Blocked.class));
            }
            // the constructors are cached by a first execution
            final JexlScript cached = jexl.createScript("try { ns:value(); new(c, ms) } catch (let e) { }; 7", "c", "ms");
            BlockedNamespace.delay = 0;
            assertEquals(7, cached.execute(null, Blocked.class, 0L));
            assertCancelled("cached constructor", () -> cached.execute(null, Blocked.class, 60000L));
            BlockedNamespace.delay = 60000;
            assertCancelled("cached namespace", () -> cached.execute(null, Blocked.class, 0L));
            // the context itself
            final JexlContext context = new ObjectContext<>(jexl, new Blocked());
            for (final String src : new String[] {"value", "value = 1", "try { value } catch (let e) { }; 7"}) {
                assertCancelled(src, () -> jexl.createScript(src).execute(context));
            }
        }
    }

    @Test
    void testInterruptCleared() throws Exception {
        // namespaces are closed after the script, an interrupt then comes too late; the thread does not keep it
        final JexlContext.NamespaceFunctor functor = context -> new Lingering();
        final JexlEngine jexl = new JexlBuilder().namespaces(Collections.singletonMap("ns", functor)).create();
        final BlockingQueue<Boolean> interrupted = new LinkedBlockingQueue<>();
        final ExecutorService pool = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) {
            @Override
            protected void afterExecute(final Runnable task, final Throwable failure) {
                interrupted.add(Thread.currentThread().isInterrupted());
            }
        };
        try {
            final JexlScript script = jexl.createScript("ns:value()");
            assertThrows(JexlException.Timeout.class, () -> new JexlExecutor(pool, SHORT).execute(script, null));
            assertEquals(false, interrupted.poll(10, TimeUnit.SECONDS));
            // nor does it when a method throws an InterruptedException by itself
            final JexlScript quit = jexl.createScript("h.quit()", "h");
            assertThrows(JexlException.Cancel.class, () -> new JexlExecutor(pool, LONG).execute(quit, null, new Hostile()));
            assertEquals(false, interrupted.poll(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void testInterruptClose() throws Exception {
        final String[] sources = {
            "try (let r = h.quitter()) { 42 }",
            "try (let r = h.quitter()) { return 42 }",
            "while (true) { try (let r = h.quitter()) { break } } 42",
            "for (let i : 1..2) { try (let r = h.quitter()) { continue } } 42"
        };
        final JexlEngine jexl = new JexlBuilder().cancellable(true).create();
        for (final String src : sources) {
            final JexlScript script = jexl.createScript(src, "h");
            assertThrows(JexlException.Cancel.class, () -> script.execute(null, new Hostile()), src);
            assertFalse(Thread.interrupted(), src);
        }
        // the namespaces are closed before the interrupt is consumed
        final JexlContext.NamespaceFunctor functor = context -> new Quitter();
        final JexlEngine closing = new JexlBuilder().cancellable(true).namespaces(Collections.singletonMap("ns", functor)).create();
        final JexlScript script = closing.createScript("ns:value(); h.quit()", "h");
        assertThrows(JexlException.Cancel.class, () -> script.execute(null, new Hostile()));
        assertFalse(Thread.interrupted());
    }

    @Test
    void testInterruptError() {
        // when not cancellable, a pending interrupt does not hide an error
        final String[] sources = {
            "h.failInterrupted()",
            "(() -> { h.failInterrupted() })()",
            "try { h.failInterrupted() } finally { 7 }",
            "try (let r = h) { h.failInterrupted() }",
            "`${h.failInterrupted()}`"
        };
        final JexlEngine jexl = new JexlBuilder().strict(true).silent(false).cancellable(false).create();
        for (final String src : sources) {
            final JexlScript script = jexl.createScript(src, "h");
            final JexlException xjexl = assertThrows(JexlException.class, () -> script.execute(null, new Hostile()), src);
            assertTrue(Thread.interrupted(), src);
            Throwable cause = xjexl;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            assertEquals("unrelated", cause.getMessage(), src);
        }
        // when cancellable, the error is suppressed and locates the cancellation
        final JexlEngine cancellable = new JexlBuilder().strict(true).silent(false).cancellable(true).create();
        final JexlScript script = cancellable.createScript("let x = 1;\nh.failInterrupted();", "h");
        final JexlException.Cancel xcancel = assertThrows(JexlException.Cancel.class, () -> script.execute(null, new Hostile()));
        assertFalse(Thread.interrupted());
        assertEquals(2, xcancel.getInfo().getLine());
        assertEquals("unrelated", xcancel.getSuppressed()[0].getCause().getMessage());
        // an error thrown by the context is not a JexlException
        final JexlContext context = new MapContext() {
            @Override
            public Object get(final String name) {
                return new Hostile().failInterrupted();
            }

            @Override
            public boolean has(final String name) {
                return true;
            }
        };
        assertThrows(IllegalStateException.class, () -> jexl.createScript("x").execute(context));
        assertTrue(Thread.interrupted());
        assertThrows(JexlException.Cancel.class, () -> cancellable.createScript("x").execute(context));
        assertFalse(Thread.interrupted());
    }

    @Test
    void testInterruptMethod() {
        // a method that is not called by reflection
        for (final Exception failure : new Exception[] {new InterruptedException(), new JexlException.Cancel(null)}) {
            final JexlMethod method = new JexlMethod() {
                @Override
                public Class<?> getReturnType() {
                    return Object.class;
                }

                @Override
                public Object invoke(final Object obj, final Object... params) throws Exception {
                    throw failure;
                }

                @Override
                public boolean isCacheable() {
                    return false;
                }

                @Override
                public Object tryInvoke(final String name, final Object obj, final Object... params) {
                    return JexlEngine.TRY_FAILED;
                }

                @Override
                public boolean tryFailed(final Object rval) {
                    return rval == JexlEngine.TRY_FAILED;
                }
            };
            for (final boolean strict : new boolean[] {true, false}) {
                final JexlEngine jexl = new JexlBuilder().strict(strict).cancellable(true).create();
                final JexlScript script = jexl.createScript("try { f() } catch (let e) { }; 7", "f");
                assertThrows(JexlException.Cancel.class, () -> script.execute(null, method));
                assertFalse(Thread.interrupted());
            }
        }
    }

    @Test
    void testInterruptProperty() {
        // the context ignores or wraps the interruption
        for (final boolean strict : new boolean[] {true, false}) {
            final JexlEngine jexl = new JexlBuilder().strict(strict).cancellable(true).create();
            final JexlContext context = new ObjectContext<>(jexl, new Interrupted());
            for (final String src : new String[] {"return busy", "return duck", "duck = 1; 7", "try { busy } catch (let e) { }; 7"}) {
                final JexlScript script = jexl.createScript(src);
                final JexlException.Cancel xcancel = assertThrows(JexlException.Cancel.class, () -> script.execute(context), src);
                assertEquals(0, xcancel.getSuppressed().length, src);
                assertFalse(Thread.interrupted(), src);
            }
        }
    }

    @Test
    void testInterruptPropertyGet() {
        // a property that is not read by reflection
        final JexlPropertyGet getter = new JexlPropertyGet() {
            @Override
            public Object invoke(final Object obj) throws Exception {
                throw new InterruptedException();
            }

            @Override
            public boolean isCacheable() {
                return false;
            }

            @Override
            public boolean tryFailed(final Object rval) {
                return rval == JexlEngine.TRY_FAILED;
            }

            @Override
            public Object tryInvoke(final Object obj, final Object key) {
                return JexlEngine.TRY_FAILED;
            }
        };
        final JexlUberspect uberspect = new Uberspect(null, JexlUberspect.JEXL_STRATEGY) {
            @Override
            public JexlPropertyGet getPropertyGet(final List<PropertyResolver> resolvers, final Object obj, final Object identifier) {
                return getter;
            }
        };
        for (final boolean strict : new boolean[] {true, false}) {
            final JexlEngine jexl = new JexlBuilder().uberspect(uberspect).strict(strict).cancellable(true).create();
            final JexlScript script = jexl.createScript("try { o.value } catch (let e) { }; 7", "o");
            assertThrows(JexlException.Cancel.class, () -> script.execute(null, new Object()));
            assertFalse(Thread.interrupted());
        }
    }

    @Test
    void testInterruptNested() throws Exception {
        // a callable called by a script does not consume the interrupt that must also cancel that script
        final JexlEngine jexl = new JexlBuilder().cancellable(true).create();
        final JexlScript script = jexl.createScript("try { h.deferred(() -> { while (true); }) } catch (let e) { }; 7", "h");
        assertCancelled("nested", () -> script.execute(null, new Hostile()));
        final JexlScript swallow = jexl.createScript("h.swallow(() -> { h.deferred(() -> { while (true); }) }); 7", "h");
        assertCancelled("swallowed", () -> swallow.execute(null, new Hostile()));
        // the script is cancelled even if the method swallows the cancellation of the lambda
        final JexlScript property = jexl.createScript("h.swallow(() -> { o.busy }); 7", "h", "o");
        assertThrows(JexlException.Cancel.class, () -> property.execute(null, new Hostile(), new Interrupted()));
        assertFalse(Thread.interrupted());
        // when not cancellable, it returns null and does not keep the interrupt
        final JexlEngine lenient = new JexlBuilder().cancellable(false).create();
        final JexlScript interrupted = lenient.createScript("h.interrupt(); 3", "h");
        final Script.Callable deferred = ((Script) interrupted).deferredCallable(null, new Hostile());
        assertNull(deferred.call());
        assertFalse(Thread.interrupted());
        assertTrue(deferred.isCancelled());
    }

    @Test
    void testInterruptOperators() throws Exception {
        final String[] sources = {
            "h.x",
            "h['x']",
            "h.x = 1",
            "h['x'] = 1",
            "h += 1",
            "h =^ 1",
            "h !^ 1",
            "h =$ 1",
            "h !$ 1",
            "1 =~ h",
            "1 !~ h",
            "h.`${h.sleep(60000)}`",
            "`${h.sleep(60000)}`"
        };
        for (final boolean strict : new boolean[] {true, false}) {
            final JexlEngine jexl = new JexlBuilder().arithmetic(new HostileArithmetic(strict)).strict(strict).cancellable(true).create();
            for (final String src : sources) {
                // called directly, the script throws what the executor would hide
                final JexlScript script = jexl.createScript(src, "h");
                assertCancelled(src, () -> script.execute(null, new Hostile()));
            }
        }
    }

    @Test
    void testInterruptPrint() {
        final JexlEngine jexl = new JexlBuilder().create();
        final JxltEngine.Template template = jexl.createJxltEngine().createTemplate("${x}", "x");
        final Writer writer = new HostileWriter();
        assertThrows(JexlException.Cancel.class, () -> template.evaluate(null, writer, 42));
        assertFalse(Thread.interrupted());
    }

    @Test
    void testInterruptTemplate() throws Exception {
        for (final boolean silent : new boolean[] {true, false}) {
            final JxltEngine jxlt = new JexlBuilder().silent(silent).cancellable(true).create().createJxltEngine();
            final JexlContext context = new MapContext(Collections.singletonMap("h", new Hostile()));
            for (final String src : new String[] {"${h.sleep(60000)}", "a ${h.sleepWrapped(60000)} b"}) {
                assertCancelled(src, () -> jxlt.createExpression(src).evaluate(context));
            }
            final String deferred = "a #{1 + ${h.sleep(60000)}} b";
            assertCancelled(deferred, () -> jxlt.createExpression(deferred).prepare(context));
            assertCancelled(deferred, () -> {
                jxlt.createTemplate(deferred).evaluate(context, new StringWriter());
                return null;
            });
        }
    }

    @Test
    void testInterruptWrapped() throws Exception {
        final String[] sources = {
            "h.sleepWrapped(60000)",
            "h.sleepWrapped(60000) + 1",
            "(() -> { h.sleepWrapped(60000) })()",
            "try { h.sleepWrapped(60000) } catch (let e) { 7 }",
            "try { h.sleepWrapped(60000) } finally { 7 }",
            "try { h.sleepWrapped(60000) } finally { return 7 }",
            "try { h.sleepWrapped(60000) } finally { throw 'x' }",
            "try { h.sleepWrapped(60000) } catch (let e) { 7 } finally { return 7 }",
            "while (true) { try { h.sleepWrapped(60000) } finally { break } }",
            "`${h.sleepWrapped(60000)}`"
        };
        for (final boolean strict : new boolean[] {true, false}) {
            for (final boolean silent : new boolean[] {true, false}) {
                final JexlEngine jexl = new JexlBuilder().strict(strict).silent(silent).cancellable(true).create();
                for (final String src : sources) {
                    final JexlScript script = jexl.createScript(src, "h");
                    assertCancelled(src, () -> script.execute(null, new Hostile()));
                    final Script.Callable deferred = ((Script) script).deferredCallable(null, new Hostile());
                    assertCancelled(src, deferred);
                    assertTrue(deferred.isCancelled(), src);
                }
            }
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
    void testModuleAborted() {
        final JexlEngine jexl = new JexlBuilder().features(JexlFeatures.createAll()).create();
        final String[] modules = {
            "() -> { try { while (true); } finally { while (true); } }",
            "() -> { (() -> { try { while (true); } finally { while (true); } })() }"
        };
        for (final Duration grace : new Duration[] {Duration.ZERO, SHORT}) {
            for (final String module : modules) {
                final JexlScript script = jexl.createScript("#pragma jexl.module.m \"" + module + "\"\n42");
                assertThrows(JexlException.Timeout.class, () -> new JexlExecutor(service, SHORT, grace).execute(script, null), module);
                // the only thread is available again
                assertEquals(42, new JexlExecutor(service, Duration.ofSeconds(5)).execute(JEXL.createScript("42"), null), module);
            }
        }
    }

    @Test
    void testNested() {
        // the timeout cancels the inner script, not the one calling it
        final JexlScript script = JEXL.createScript("h.timeout(timed, () -> { while (true); }); 42", "h", "timed");
        assertEquals(42, script.execute(null, new Hostile(), new JexlExecutor(service, SHORT)));
    }

    @Test
    void testNestedAborted() {
        // aborting a timed script also aborts the deferred callables it calls
        final JexlScript script = JEXL.createScript("h.deferred(() -> { try { while (true); } finally { while (true); } })", "h");
        assertThrows(JexlException.Timeout.class, () -> new JexlExecutor(service, SHORT).execute(script, null, new Hostile()));
        // the only thread is available again
        assertEquals(42, new JexlExecutor(service, Duration.ofSeconds(5)).execute(JEXL.createScript("42"), null));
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
