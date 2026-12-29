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

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.apache.commons.jexl3.internal.Script;

/**
 * Executes scripts and expressions through an executor service, cancelling those that exceed a timeout.
 *
 * <pre>
 * JexlExecutor timed = new JexlExecutor(executorService, Duration.ofSeconds(2));
 * try {
 *     Object result = timed.execute(script, context);
 * } catch (JexlException.Timeout xtimeout) {
 *     // the script ran for too long and was cancelled
 * }
 * </pre>
 *
 * <p>An evaluation error is thrown as if the script had been executed by the calling thread. A timeout always throws
 * {@link JexlException.Timeout}, even when the engine is silent or not cancellable.</p>
 *
 * <p>Some considerations apply:</p>
 * <ul>
 * <li>The timeout starts when the script is submitted; time spent waiting for an available thread counts.</li>
 * <li>Cancelling is cooperative: a Java method called by the script that ignores interruption keeps its thread busy
 * till it returns. The caller gets the timeout nonetheless.</li>
 * <li>The script may still be terminating when the timeout is thrown; its context should not be reused. If that
 * context is a {@link JexlContext.CancellationHandle}, its cancellation flag is set.</li>
 * <li>The script runs in another thread; the {@link java.lang.ThreadLocal} variables of the caller are not visible.</li>
 * <li>The executor service must interrupt the thread of a cancelled task, as a
 * {@link java.util.concurrent.ThreadPoolExecutor} does; a {@link java.util.concurrent.ForkJoinPool} may not.</li>
 * </ul>
 *
 * <p>The executor service is neither created nor shut down by this class. Instances are thread-safe.</p>
 *
 * @since 3.7.2
 */
public class JexlExecutor {

    /** The service running the scripts. */
    private final ExecutorService executor;

    /** The maximum duration of an execution in nanoseconds. */
    private final long timeout;

    /**
     * Creates an executor.
     *
     * @param executor The service used to run scripts
     * @param timeout The maximum duration of an execution
     * @throws IllegalArgumentException if the timeout is not positive
     */
    public JexlExecutor(final ExecutorService executor, final Duration timeout) {
        this.executor = Objects.requireNonNull(executor, "executor");
        this.timeout = Objects.requireNonNull(timeout, "timeout").toNanos();
        if (this.timeout <= 0) {
            throw new IllegalArgumentException("timeout must be positive: " + timeout);
        }
    }

    /**
     * Submits a callable and waits for its result, cancelling it on timeout or if the calling thread is interrupted.
     *
     * @param info The script information
     * @param callable The script callable
     * @return The script result
     */
    private Object call(final JexlInfo info, final Callable<Object> callable) {
        final Future<Object> future = executor.submit(callable);
        try {
            return future.get(timeout, TimeUnit.NANOSECONDS);
        } catch (final TimeoutException xtimeout) {
            cancel(callable, future);
            throw new JexlException.Timeout(info, Duration.ofNanos(timeout));
        } catch (final InterruptedException xinterrupt) {
            cancel(callable, future);
            Thread.currentThread().interrupt();
            throw new JexlException.Cancel(info, "execution cancelled");
        } catch (final ExecutionException xexec) {
            final Throwable cause = xexec.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new JexlException(info, "execution failed", cause);
        }
    }

    /**
     * Cancels an execution.
     * <p>Interrupting unblocks Java calls but can be swallowed by those; the soft cancel can not. Both are needed.</p>
     *
     * @param callable The script callable
     * @param future The script future
     */
    private static void cancel(final Callable<Object> callable, final Future<Object> future) {
        if (callable instanceof Script.Callable) {
            ((Script.Callable) callable).cancel();
        }
        future.cancel(true);
    }

    /**
     * Evaluates an expression.
     *
     * @param expression The expression
     * @param context The context
     * @return The result of the evaluation
     * @throws JexlException.Timeout if the evaluation exceeds the timeout
     * @throws JexlException.Cancel if the calling thread is interrupted
     * @throws JexlException if the evaluation fails
     * @throws java.util.concurrent.RejectedExecutionException if the executor service does not accept the evaluation
     */
    public Object evaluate(final JexlExpression expression, final JexlContext context) {
        final JexlInfo info = expression instanceof JexlScript ? JexlInfo.from((JexlScript) expression) : null;
        return call(info, expression.callable(context));
    }

    /**
     * Executes a script.
     *
     * @param script The script
     * @param context The context
     * @param args The script arguments
     * @return The result of the script
     * @throws JexlException.Timeout if the execution exceeds the timeout
     * @throws JexlException.Cancel if the calling thread is interrupted
     * @throws JexlException if the execution fails
     * @throws java.util.concurrent.RejectedExecutionException if the executor service does not accept the script
     */
    public Object execute(final JexlScript script, final JexlContext context, final Object... args) {
        return call(JexlInfo.from(script), script.callable(context, args));
    }
}
