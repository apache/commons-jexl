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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.commons.jexl3.internal.Script;
import org.apache.commons.lang3.ThreadUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Tests around asynchronous script execution and interrupts.
 */
@SuppressWarnings({ "UnnecessaryBoxing", "AssertEqualsBetweenInconvertibleTypes" })
class ScriptCallableTest extends JexlTestCase {
    public static class AnnotationContext extends MapContext implements JexlContext.AnnotationProcessor {
        @Override
        public Object processAnnotation(final String name, final Object[] args, final Callable<Object> statement) throws Exception {
            if ("timeout".equals(name) && args != null && args.length > 0) {
                final long ms = args[0] instanceof Number ? ((Number) args[0]).longValue() : Long.parseLong(args[0].toString());
                final Object def = args.length > 1 ? args[1] : null;
                if (ms > 0) {
                    final ExecutorService executor = Executors.newFixedThreadPool(1);
                    Future<?> future = null;
                    try {
                        future = executor.submit(statement);
                        return future.get(ms, TimeUnit.MILLISECONDS);
                    } catch (final TimeoutException xtimeout) {
                        future.cancel(true);
                    } finally {
                        executor.shutdownNow();
                    }

                }
                return def;
            }
            return statement.call();
        }

        public void sleep(final long ms) throws InterruptedException {
            Thread.sleep(ms);
        }

    }

    public static class CancellationContext extends MapContext implements JexlContext.CancellationHandle {
        private final AtomicBoolean cancellation;

        CancellationContext(final AtomicBoolean c) {
            cancellation = c;
        }

        @Override
        public AtomicBoolean getCancellation() {
            return cancellation;
        }
    }

    /** Calls that can be interrupted. */
    public static class Interruptible {
        final CountDownLatch started = new CountDownLatch(1);
        volatile boolean cleaned;
        volatile Script.Callable inner;

        public Object call(final JexlScript script) throws Exception {
            inner = (Script.Callable) script.callable(null, this);
            try {
                return inner.call();
            } catch (final JexlException.Cancel xcancel) {
                return null;
            }
        }

        public void clean() {
            cleaned = true;
        }

        public Object recall() throws Exception {
            return inner.call();
        }

        public void close() {
            Thread.currentThread().interrupt();
        }

        public Object getSlow() throws InterruptedException {
            Thread.sleep(60000);
            return null;
        }

        public Object invoke(final Callable<Object> callable) throws Exception {
            return callable.call();
        }

        public boolean isCleaned() {
            return cleaned;
        }

        public void handle(final JexlScript script) {
            // the script is cancelled through its own handle, not the one calling it
            final JexlContext context = new CancellationContext(new AtomicBoolean(true));
            assertThrows(JexlException.Cancel.class, () -> script.execute(context));
        }

        public void setSlow(final Object value) throws InterruptedException {
            Thread.sleep(60000);
        }

        public void sleep() throws InterruptedException {
            Thread.sleep(60000);
        }

        public void start() {
            started.countDown();
        }

        public Object swallow(final JexlScript script) {
            try {
                return script.execute(null);
            } catch (final JexlException.Cancel xcancel) {
                return null;
            }
        }
    }

    /** Annotations changing the arithmetic options or failing because of another thread. */
    public static class InterruptibleContext extends MapContext implements JexlContext.AnnotationProcessor, JexlContext.OptionsHandle {
        private final JexlOptions options = new JexlOptions();

        @Override
        public JexlOptions getEngineOptions() {
            return options;
        }

        @Override
        public Object processAnnotation(final String name, final Object[] args, final Callable<Object> statement) throws Exception {
            if ("worker".equals(name)) {
                throw new ExecutionException(new InterruptedException());
            }
            options.setMathScale(5);
            return statement.call();
        }
    }

    /** An arithmetic whose operator can be interrupted. */
    public static class InterruptibleArithmetic extends JexlArithmetic {
        public InterruptibleArithmetic(final boolean strict) {
            super(strict);
        }

        public Object add(final Interruptible left, final Object right) throws InterruptedException {
            Thread.sleep(60000);
            return left;
        }
    }

    public static class TestContext extends MapContext implements JexlContext.NamespaceResolver {
        public int hangs(final Object t) {
            return 1;
        }

        public int interrupt() {
            Thread.currentThread().interrupt();
            return 42;
        }

        @Override
        public Object resolveNamespace(final String name) {
            return name == null ? this : null;
        }

        public int runForever() {
            while (true) {
                if (Thread.currentThread().isInterrupted()) {
                    break;
                }
            }
            return 1;
        }

        public void sleep(final long millis) throws InterruptedException {
            Thread.sleep(millis);
        }

        public int wait(final int s) throws InterruptedException {
            Thread.sleep(1000 * s);
            return s;
        }

        public int waitInterrupt(final int s) {
            try {
                Thread.sleep(1000 * s);
                return s;
            } catch (final InterruptedException xint) {
                Thread.currentThread().interrupt();
            }
            return -1;
        }
    }

    // private Log logger = LogFactory.getLog(JexlEngine.class);
    public ScriptCallableTest() {
        super("ScriptCallableTest");
    }

    /**
     * Redundant test with previous ones but impervious to JEXL engine configuration.
     *
     * @throws Exception Thrown if there is a regression
     */
    private void runInterrupt(final JexlEngine jexl) throws Exception {
        List<Runnable> lr = null;
        final ExecutorService executorService = Executors.newFixedThreadPool(2);
        try {
            final JexlContext ctxt = new TestContext();
            // run an interrupt
            final JexlScript sint = jexl.createScript("interrupt(); return 42");
            Object t = null;
            Script.Callable c = (Script.Callable) sint.callable(ctxt);
            try {
                t = c.call();
                assertFalse(c.isCancellable(), "should have thrown a Cancel");
            } catch (final JexlException.Cancel xjexl) {
                assertTrue(c.isCancellable(), () -> "should not have thrown " + xjexl);
            }
            assertTrue(c.isCancelled());
            assertNotEquals(42, t);

            // self interrupt
            c = (Script.Callable) sint.callable(ctxt);
            final Future<Object> f = executorService.submit(c);
            try {
                t = f.get();
                assertFalse(c.isCancellable(), "should have thrown a Cancel");
            } catch (final ExecutionException xexec) {
                assertTrue(c.isCancellable(), () -> "should not have thrown " + xexec);
            }
            assertTrue(c.isCancelled());
            assertNotEquals(42, t);

            // timeout a sleep
            final JexlScript ssleep = jexl.createScript("sleep(30000); return 42");
            final Future<Object> f0 = executorService.submit(ssleep.callable(ctxt));
            assertThrows(TimeoutException.class, () -> f0.get(100L, TimeUnit.MILLISECONDS));
            f0.cancel(true);
            assertNotEquals(42, t);

            // cancel a sleep
            final Future<Object> fc0 = executorService.submit(ssleep.callable(ctxt));
            final Runnable cancels0 = () -> {
                ThreadUtils.sleepQuietly(Duration.ofMillis(200));
                fc0.cancel(true);
            };
            executorService.submit(cancels0);
            assertThrows(CancellationException.class, () -> f0.get(100L, TimeUnit.MILLISECONDS));

            // timeout a while(true)
            final JexlScript swhile = jexl.createScript("while(true); return 42");
            final Future<Object> f1 = executorService.submit(swhile.callable(ctxt));
            assertThrows(TimeoutException.class, () -> f1.get(100L, TimeUnit.MILLISECONDS));
            f1.cancel(true);

            assertNotEquals(42, t);

            // cancel a while(true)
            final Future<Object> fc = executorService.submit(swhile.callable(ctxt));
            final Runnable cancels = () -> {
                ThreadUtils.sleepQuietly(Duration.ofMillis(200));
                fc.cancel(true);
            };
            executorService.submit(cancels);
            assertThrows(CancellationException.class, fc::get);
            assertNotEquals(42, t);
        } finally {
            lr = executorService.shutdownNow();
        }
        assertTrue(lr.isEmpty());
    }

    @Test
    void testCallableCancel() throws Exception {
        final Semaphore latch = new Semaphore(0);
        final JexlContext ctxt = new MapContext();
        ctxt.set("latch", latch);

        final JexlScript e = JEXL.createScript("latch.release(); while(true);");
        final Script.Callable c = (Script.Callable) e.callable(ctxt);
        final Callable<Object> kc = () -> {
            latch.acquire();
            return c.cancel();
        };
        final List<Runnable> list;
        final ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            final Future<?> future = executor.submit(c);
            final Future<?> kfc = executor.submit(kc);
            assertTrue((Boolean) kfc.get());
            final ExecutionException xexec = assertThrows(ExecutionException.class, future::get);
            assertInstanceOf(JexlException.Cancel.class, xexec.getCause());
        } finally {
            list = executor.shutdownNow();
        }
        assertTrue(c.isCancelled());
        assertTrue(list == null || list.isEmpty());
    }

    /**
     * Tests JEXL-317.
     */
    @Test
    void testCallableCancellation() throws Exception {
        final Semaphore latch = new Semaphore(0);
        final AtomicBoolean cancel = new AtomicBoolean();
        final JexlContext ctxt = new CancellationContext(cancel);
        ctxt.set("latch", latch);

        final JexlScript e = JEXL.createScript("latch.release(); while(true);");
        final Script.Callable c = (Script.Callable) e.callable(ctxt);
        final Callable<Object> kc = () -> {
            latch.acquire();
            return cancel.compareAndSet(false, true);
        };
        final List<Runnable> list;
        final ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            final Future<?> future = executor.submit(c);
            final Future<?> kfc = executor.submit(kc);
            assertTrue((Boolean) kfc.get());
            final ExecutionException xexec = assertThrows(ExecutionException.class, future::get);
            assertInstanceOf(JexlException.Cancel.class, xexec.getCause());
        } finally {
            list = executor.shutdownNow();
        }
        assertTrue(c.isCancelled());
        assertTrue(list == null || list.isEmpty());
    }

    @Test
    void testCallableClosure() {
        final JexlScript e = JEXL.createScript("function(t) {while(t);}");
        final Callable<Object> c = e.callable(null, Boolean.TRUE);
        final List<Runnable> list;
        final ExecutorService executor = Executors.newFixedThreadPool(1);
        final Future<?> future;
        try {
            future = executor.submit(c);
            assertThrows(TimeoutException.class, () -> future.get(100, TimeUnit.MILLISECONDS));
            future.cancel(true);
        } finally {
            list = executor.shutdownNow();
        }
        assertTrue(future.isCancelled());
        assertTrue(list.isEmpty());
    }

    @Test
    void testCallableTimeout() throws Exception {
        final Semaphore latch = new Semaphore(0);
        final JexlContext ctxt = new MapContext();
        ctxt.set("latch", latch);
        final JexlScript e = JEXL.createScript("latch.release(); while(true);");
        final Callable<Object> c = e.callable(ctxt);
        final List<Runnable> list;
        final ExecutorService executor = Executors.newFixedThreadPool(1);
        final Future<?> future;
        try {
            future = executor.submit(c);
            latch.acquire();
            assertThrows(TimeoutException.class, () -> future.get(100, TimeUnit.MILLISECONDS));
            future.cancel(true);
        } finally {
            list = executor.shutdownNow();
        }
        assertTrue(future.isCancelled());
        assertTrue(list.isEmpty());
    }

    @Test
    void testCancelForever() throws Exception {
        final Semaphore latch = new Semaphore(0);
        final JexlContext ctxt = new TestContext();
        ctxt.set("latch", latch);

        final JexlScript e = JEXL.createScript("latch.release(); runForever()");
        final Callable<Object> c = e.callable(ctxt);

        final List<Runnable> list;
        final ExecutorService executor = Executors.newFixedThreadPool(1);
        final Future<?> future;
        try {
            future = executor.submit(c);
            assertThrows(TimeoutException.class, () -> future.get(100, TimeUnit.MILLISECONDS));
            future.cancel(true);
        } finally {
            list = executor.shutdownNow();
        }
        assertTrue(future.isCancelled());
        assertTrue(list.isEmpty());
    }

    @Test
    void testCancelLoopWait() throws Exception {
        final List<Runnable> list;
        final JexlScript e = JEXL.createScript("while (true) { wait(10) }");
        final Callable<Object> c = e.callable(new TestContext());
        final ExecutorService executor = Executors.newFixedThreadPool(1);
        final Future<?> future;
        try {
            future = executor.submit(c);
            assertThrows(TimeoutException.class, () -> future.get(100, TimeUnit.MILLISECONDS));
            future.cancel(true);
        } finally {
            list = executor.shutdownNow();
        }
        assertTrue(future.isCancelled());
        assertTrue(list.isEmpty());
    }

    @Test
    void testCancelWait() throws Exception {
        final List<Runnable> list;
        final JexlScript e = JEXL.createScript("wait(10)");
        final Callable<Object> c = e.callable(new TestContext());
        final ExecutorService executor = Executors.newFixedThreadPool(1);
        try {
            final Future<?> future = executor.submit(c);
            assertThrows(TimeoutException.class, () -> future.get(100, TimeUnit.MILLISECONDS));
            future.cancel(true);
            assertTrue(future.isCancelled());
        } finally {
            list = executor.shutdownNow();
        }
        assertTrue(list.isEmpty());
    }

    @Test
    void testCancelWaitInterrupt() throws Exception {
        final List<Runnable> list;
        final JexlScript e = JEXL.createScript("waitInterrupt(42)");
        final Callable<Object> c = e.callable(new TestContext());
        final ExecutorService executor = Executors.newFixedThreadPool(1);
        final Future<?> future;
        try {
            future = executor.submit(c);
            assertThrows(TimeoutException.class, () -> future.get(100, TimeUnit.MILLISECONDS));
            future.cancel(true);
        } finally {
            list = executor.shutdownNow();
        }
        assertTrue(future.isCancelled());
        assertTrue(list.isEmpty());
    }

    @Test
    void testFuture() throws Exception {
        final JexlScript e = JEXL.createScript("while(true);");
        final FutureTask<Object> future = new FutureTask<>(e.callable(null));
        final ExecutorService executor = Executors.newFixedThreadPool(1);
        try {
            executor.submit(future);
            assertThrows(TimeoutException.class, () -> future.get(100, TimeUnit.MILLISECONDS));
            future.cancel(true);
        } finally {
            executor.shutdown();
        }
        assertTrue(future.isCancelled());
    }

    @Test
    void testHangs() throws Exception {
        final JexlScript e = JEXL.createScript("hangs()");
        final Callable<Object> c = e.callable(new TestContext());
        final ExecutorService executor = Executors.newFixedThreadPool(1);
        try {
            final Future<?> future = executor.submit(c);
            final ExecutionException xexec = assertThrows(ExecutionException.class, () -> future.get(1, TimeUnit.SECONDS));
            assertTrue(xexec.getCause() instanceof JexlException.Method);
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void testInterruptCancellable() throws Exception {
        runInterrupt(new JexlBuilder().silent(true).strict(true).cancellable(true).create());
    }

    @Test
    void testInterruptSilentLenient() throws Exception {
        runInterrupt(new JexlBuilder().silent(true).strict(false).create());
    }

    @Test
    void testInterruptSilentStrict() throws Exception {
        runInterrupt(new JexlBuilder().silent(true).strict(true).create());
    }

    @Test
    void testInterruptVerboseLenient() throws Exception {
        runInterrupt(new JexlBuilder().silent(false).strict(false).create());
    }

    @Test
    void testInterruptVerboseStrict() throws Exception {
        runInterrupt(new JexlBuilder().silent(false).strict(true).create());
    }

    @Test
    void testNoWait() throws Exception {
        List<Runnable> lr = null;
        final JexlScript e = JEXL.createScript("wait(0)");
        final Callable<Object> c = e.callable(new TestContext());

        final ExecutorService executor = Executors.newFixedThreadPool(1);
        try {
            final Future<?> future = executor.submit(c);
            final Object t = future.get(2, TimeUnit.SECONDS);
            assertTrue(future.isDone());
            assertEquals(0, t);
        } finally {
            lr = executor.shutdownNow();
        }
        assertTrue(lr.isEmpty());
    }

    @Test
    void testTimeout() throws Exception {
        JexlScript script = JEXL.createScript("(flag)->{ @timeout(100) { while(flag); return 42 }; 'cancelled' }");
        final JexlContext ctxt = new AnnotationContext();
        Object result = script.execute(ctxt, true);
        assertEquals("cancelled", result);

        result = script.execute(ctxt, false);
        assertEquals(42, result);
        script = JEXL.createScript("(flag)->{ @timeout(100, 'cancelled') { while(flag); 42; } }");
        result = script.execute(ctxt, true);
        assertEquals("cancelled", result);

        result = script.execute(ctxt, false);
        assertEquals(42, result);
        script = JEXL.createScript("@timeout(100) {sleep(1000); 42; } -42;");
        result = script.execute(ctxt);
        assertEquals(-42, result);

        script = JEXL.createScript("@timeout(100) {sleep(1000); return 42; } return -42;");
        result = script.execute(ctxt);
        assertEquals(-42, result);
        script = JEXL.createScript("@timeout(1000) {sleep(100); return 42; } return -42;");
        result = script.execute(ctxt);
        assertEquals(42, result);
    }

    @Test
    void testWait() throws Exception {
        List<Runnable> lr = null;
        final JexlScript e = JEXL.createScript("wait(1)");
        final Callable<Object> c = e.callable(new TestContext());

        final ExecutorService executor = Executors.newFixedThreadPool(1);
        try {
            final Future<?> future = executor.submit(c);
            final Object t = future.get(2, TimeUnit.SECONDS);
            assertEquals(1, t);
        } finally {
            lr = executor.shutdownNow();
        }
        assertTrue(lr.isEmpty());
    }

    @Test
    void testAbort() throws Exception {
        // cancelling without an interrupt reaches the lambdas and does not execute the finally blocks
        final String[] sources = {
            "h.start(); while (true);",
            "h.start(); (() -> { while (true); })()",
            "h.start(); (() -> { (() -> { while (true); })() })()",
            "h.start(); while (true) { h.swallow(() -> { while (true); }) }",
            "try { h.start(); while (true); } finally { h.clean() }",
            "try { h.start(); (() -> { while (true); })() } finally { h.clean() }",
            "(() -> { try { h.start(); while (true); } finally { h.clean() } })()",
            "(() -> { try { h.start(); while (true); } finally { while (true); } })()"
        };
        for (final String source : sources) {
            for (final boolean cancellable : new boolean[] {true, false}) {
                final JexlEngine jexl = new JexlBuilder().cancellable(cancellable).create();
                final Interruptible target = new Interruptible();
                final Script.Callable callable = (Script.Callable) jexl.createScript(source, "h").callable(null, target);
                final ExecutorService executor = Executors.newSingleThreadExecutor();
                try {
                    executor.submit(callable);
                    assertTrue(target.started.await(10, TimeUnit.SECONDS), source);
                    assertTrue(callable.cancel(), source);
                } finally {
                    executor.shutdown();
                }
                assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS), () -> source + ", cancellable: " + cancellable);
                assertFalse(target.cleaned, source);
            }
        }
    }

    @Test
    void testAbortNested() throws Exception {
        // cancelling a script called by another one aborts its lambdas, not the script calling it
        final JexlScript script = JEXL.createScript("h.call(s); 42", "h", "s");
        final JexlScript inner = JEXL.createScript("h.start(); (() -> { while (true); })()", "h");
        final Interruptible target = new Interruptible();
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            final Future<Object> future = executor.submit(() -> script.execute(null, target, inner));
            assertTrue(target.started.await(10, TimeUnit.SECONDS));
            assertTrue(target.inner.cancel());
            assertEquals(42, future.get(10, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void testCallableTwice() throws Exception {
        // a callable that failed keeps its arguments when called again
        final JexlScript script = JEXL.createScript("if (!h.cleaned) { throw 'first' }; 42", "h");
        final Interruptible target = new Interruptible();
        final Callable<Object> callable = script.callable(null, target);
        assertThrows(JexlException.class, callable::call);
        target.clean();
        assertEquals(42, callable.call());
    }

    @Test
    @Timeout(10)
    void testReentrantCallables() {
        // callables calling each other re-enter their interpreters: they overflow the stack, they do not hang
        final JexlEngine jexl = new JexlBuilder().stackOverflow(32).create();
        final JexlContext context = new MapContext();
        final Interruptible target = new Interruptible();
        final Callable<Object> c1 = jexl.createScript("h.invoke(c2)", "h").callable(context, target);
        final Callable<Object> c2 = jexl.createScript("h.invoke(c1)", "h").callable(context, target);
        context.set("c1", c1);
        context.set("c2", c2);
        final JexlException.StackOverflow xstack = assertThrows(JexlException.StackOverflow.class, c1::call);
        assertTrue(xstack.getMessage().contains("jexl (32)"), xstack::getMessage);
    }

    @Test
    void testRecursiveDeferredCallables() {
        // the deferred callables called by a script count as calls
        final JexlEngine jexl = new JexlBuilder().stackOverflow(32).create();
        final JexlScript script = jexl.createScript("(s, n) -> { n > 0 ? s.deferredCallable(null, s, n - 1).call() : 42 }");
        assertEquals(42, script.execute(null, script, 8));
        final JexlException.StackOverflow xstack = assertThrows(JexlException.StackOverflow.class, () -> script.execute(null, script, 64));
        assertTrue(xstack.getMessage().contains("jexl"), xstack::getMessage);
    }

    @Test
    void testRetryCallable() throws Exception {
        // a callable that failed and is called again keeps its arguments and follows the script calling it,
        // not the one that first did
        final JexlScript inner = JEXL.createScript("if (!h.cleaned) { throw 'first' }; 42", "h");
        final JexlScript first = JEXL.createScript("try { h.call(s) } catch (let e) { }; 7", "h", "s");
        final Interruptible target = new Interruptible();
        final Script.Callable callable = (Script.Callable) first.callable(null, target, inner);
        assertEquals(7, callable.call());
        assertTrue(callable.cancel());
        target.clean();
        assertEquals(42, JEXL.createScript("h.recall()", "h").execute(null, target));
    }

    @Test
    void testInterruptAnnotation() throws Exception {
        // the thread waiting for the annotated statement is interrupted
        final JexlContext context = new AnnotationContext();
        runInterrupted("h.start(); while (true) { try { @timeout(60000) { h.sleep() } } catch (let e) { } }", context);
    }

    @Test
    void testInterruptAnnotationOptions() {
        // the block needs another interpreter, the interrupt pending when it ends does not become an abort
        final JexlScript script = JEXL.createScript("try { @scale { try (let r = h) { 42 } } } finally { h.clean() } 42", "h");
        final Interruptible target = new Interruptible();
        assertThrows(JexlException.Cancel.class, () -> script.execute(new InterruptibleContext(), target));
        assertFalse(Thread.interrupted());
        assertTrue(target.cleaned);
    }

    @Test
    void testInterruptAnnotationWorker() {
        // interrupting another thread is an error, not a cancellation
        final JexlScript script = JEXL.createScript("try { @worker { 1 } } catch (let e) { 42 }");
        assertEquals(42, script.execute(new InterruptibleContext()));
    }

    @Test
    void testInterruptFinally() throws Exception {
        // once in the try, the finally block is executed but does not prevent the script from being cancelled
        final String[] sources = {
            "try { h.start(); while (true); } finally { h.clean() }",
            "try { h.start(); h.sleep() } finally { h.clean() }",
            "try { h.start(); (() -> { while (true); })() } finally { h.clean() }",
            "try { h.start(); (() -> { h.sleep() })() } finally { h.clean() }",
            "(() -> { try { h.start(); h.sleep() } finally { h.clean() } })()",
            "try { try { h.start(); while (true); } finally { h.clean() } } finally { h.clean() } while (true);",
            "while (true) { try { h.start(); h.swallow(() -> { h.sleep() }) } finally { h.clean(); continue } }"
        };
        for (final String source : sources) {
            runInterrupted(source, null);
        }
    }

    @Test
    void testInterruptNested() throws Exception {
        final String[] sources = {
            "while (true) { h.sleep() }",
            "while (true) { (() -> { while (true); })() }",
            "while (true) { (() -> { h.sleep() })() }",
            "while (true) { (() -> { (() -> { h.sleep() })() })() }",
            "while (true) { h.swallow(() -> { while (true); }) }",
            "while (true) { h.swallow(() -> { h.sleep() }) }",
            "while (true) { try { h.slow } catch (let e) { } }",
            "while (true) { try { h.slow = 42 } catch (let e) { } }",
            "while (true) { try { h + 42 } catch (let e) { } }",
            "while (true) { (() -> { h.slow ?: 42 })() }"
        };
        for (final String source : sources) {
            runInterrupted("h.start(); " + source, null);
        }
    }

    @Test
    @Timeout(10)
    void testNestedHandle() {
        final JexlScript script = JEXL.createScript("h.handle(s); 42", "h", "s");
        final JexlScript forever = JEXL.createScript("while (true);");
        assertEquals(42, script.execute(null, new Interruptible(), forever));
    }

    /**
     * Checks that an interrupt, and nothing else, terminates a script after it called clean() if it does.
     *
     * @param source The script source, calling start() when it can be interrupted
     * @param context The context
     */
    private void runInterrupted(final String source, final JexlContext context) throws Exception {
        for (final boolean cancellable : new boolean[] {true, false}) {
            final JexlEngine jexl = new JexlBuilder().arithmetic(new InterruptibleArithmetic(true)).cancellable(cancellable).create();
            final JexlScript script = jexl.createScript(source, "h");
            final Interruptible target = new Interruptible();
            final ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                final Future<?> future = executor.submit(() -> script.execute(context, target));
                assertTrue(target.started.await(10, TimeUnit.SECONDS), source);
                future.cancel(true);
            } finally {
                executor.shutdown();
            }
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS), () -> source + ", cancellable: " + cancellable);
            assertEquals(source.contains("h.clean()"), target.cleaned, source);
        }
    }
}
