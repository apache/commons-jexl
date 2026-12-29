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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests executing scripts with a timeout.
 */
class JexlExecutorTest extends JexlTestCase {

    /** Methods that make cancelling a script harder. */
    public static class Hostile {
        public Object fail(final boolean error) {
            if (error) {
                throw new AssertionError("fail");
            }
            throw new IllegalStateException("fail");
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
    void testNested() {
        // the timeout cancels the inner script, not the one calling it
        final JexlScript script = JEXL.createScript("h.timeout(timed, () -> { while (true); }); 42", "h", "timed");
        assertEquals(42, script.execute(null, new Hostile(), new JexlExecutor(service, SHORT)));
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
