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
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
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
 * <li>With a grace period, a script that exceeds the timeout is first interrupted: its {@code finally} blocks are
 * executed. It is aborted if it is still running after that period, which the caller waits for. Without one, it is
 * aborted at once: its {@code finally} blocks may not be executed. The resources of a {@code try} are closed in both
 * cases, but aborting also interrupts their {@code close()} method. The same applies when the calling thread is
 * interrupted.</li>
 * <li>The script may still be terminating when the timeout is thrown; its context should not be reused. If that
 * context is a {@link JexlContext.CancellationHandle}, aborting the script sets its cancellation flag.</li>
 * <li>Only the scripts and expressions created by a {@link JexlEngine} can be aborted; an implementation of
 * {@link JexlScript} or {@link JexlExpression} from elsewhere is only interrupted and its timeout carries no
 * location.</li>
 * <li>The script runs in another thread; the {@link java.lang.ThreadLocal} variables of the caller are not visible.</li>
 * <li>The executor service must not run the script in the submitting thread, as a
 * {@link java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy} does when saturated; this could not be timed and
 * throws a {@link RejectedExecutionException}. A thread of a {@link java.util.concurrent.ForkJoinPool} may also run the
 * scripts it submits to its own pool.</li>
 * <li>The executor service must not block when a script is submitted, as a rejection handler waiting for a place in the
 * queue does; the timeout does not cover submitting the script.</li>
 * </ul>
 *
 * <p>The executor service is neither created nor shut down by this class. Instances are thread-safe.</p>
 *
 * @since 3.7.2
 */
public class JexlExecutor {

    /**
     * Calls a script callable, allowing to interrupt or abort it.
     */
    private static final class Task implements Callable<Object> {

        /** The script callable. */
        private final Callable<Object> callable;

        /** The thread submitting this task. */
        private final Thread submitter = Thread.currentThread();

        /** Released when this task is done or will never run. */
        private final CountDownLatch done = new CountDownLatch(1);

        /** The thread running this task, null if it is not running. */
        private Thread runner;

        /** Whether this task was interrupted. */
        private boolean interrupted;

        /**
         * Creates a task.
         *
         * @param callable The script callable
         */
        Task(final Callable<Object> callable) {
            this.callable = callable;
        }

        /**
         * Aborts the script; contrary to an interrupt, a Java method can not swallow it.
         */
        synchronized void abort() {
            if (callable instanceof Script.Callable) {
                ((Script.Callable) callable).cancel();
            }
            interrupt();
        }

        @Override
        public Object call() throws Exception {
            if (submitter == Thread.currentThread()) {
                throw new RejectedExecutionException("can not time a script run by the submitting thread");
            }
            synchronized (this) {
                if (interrupted) {
                    // already cancelled, no one is waiting for the result
                    return null;
                }
                runner = Thread.currentThread();
            }
            try {
                return callable.call();
            } finally {
                synchronized (this) {
                    runner = null;
                    // the script may have restored an interrupt or got it too late, the thread must not keep it
                    Thread.interrupted();
                }
                done.countDown();
            }
        }

        /**
         * Interrupts the thread running the script if any, prevents the script from running otherwise.
         */
        synchronized void interrupt() {
            interrupted = true;
            if (runner != null) {
                runner.interrupt();
            } else {
                done.countDown();
            }
        }
    }

    /** The service running the scripts. */
    private final ExecutorService executor;

    /** The maximum duration of an execution in nanoseconds. */
    private final long timeout;

    /** The maximum duration between interrupting and aborting an execution in nanoseconds. */
    private final long grace;

    /**
     * Creates an executor that aborts scripts on timeout, without a grace period.
     *
     * @param executor The service used to run scripts
     * @param timeout The maximum duration of an execution
     * @throws IllegalArgumentException if the timeout is not positive
     * @throws ArithmeticException if the timeout exceeds {@link Long#MAX_VALUE} nanoseconds
     */
    public JexlExecutor(final ExecutorService executor, final Duration timeout) {
        this(executor, timeout, Duration.ZERO);
    }

    /**
     * Creates an executor that interrupts scripts on timeout, then aborts those still running after a grace period.
     *
     * @param executor The service used to run scripts
     * @param timeout The maximum duration of an execution
     * @param grace The maximum duration an interrupted script has to terminate before being aborted, may be zero
     * @throws IllegalArgumentException if the timeout is not positive or the grace period is negative
     * @throws ArithmeticException if any duration exceeds {@link Long#MAX_VALUE} nanoseconds
     */
    public JexlExecutor(final ExecutorService executor, final Duration timeout, final Duration grace) {
        this.executor = Objects.requireNonNull(executor, "executor");
        this.timeout = Objects.requireNonNull(timeout, "timeout").toNanos();
        if (this.timeout <= 0) {
            throw new IllegalArgumentException("timeout must be positive: " + timeout);
        }
        this.grace = Objects.requireNonNull(grace, "grace").toNanos();
        if (this.grace < 0) {
            throw new IllegalArgumentException("grace must not be negative: " + grace);
        }
    }

    /**
     * Submits a script and waits for its result, cancelling it on timeout or if the calling thread is interrupted.
     *
     * @param info The script information
     * @param callable The script callable
     * @return The script result
     */
    private Object call(final JexlInfo info, final Callable<Object> callable) {
        final Task task = new Task(callable);
        final Future<Object> future = executor.submit(task);
        try {
            return future.get(timeout, TimeUnit.NANOSECONDS);
        } catch (final TimeoutException xtimeout) {
            cancel(task, future);
            throw new JexlException.Timeout(info, Duration.ofNanos(timeout));
        } catch (final InterruptedException xinterrupt) {
            cancel(task, future);
            Thread.currentThread().interrupt();
            throw new JexlException.Cancel(info, "execution cancelled");
        } catch (final CancellationException xcancel) {
            // cancelled by the executor service
            cancel(task, future);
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
     * Cancels a task, interrupting it then aborting it when it ends or after the grace period.
     *
     * @param task The task
     * @param future The future of that task
     */
    private void cancel(final Task task, final Future<Object> future) {
        // the task interrupts its own thread since a future only does it once, if at all
        future.cancel(false);
        if (grace > 0) {
            task.interrupt();
            try {
                task.done.await(grace, TimeUnit.NANOSECONDS);
            } catch (final InterruptedException xinterrupt) {
                // no longer waiting
                Thread.currentThread().interrupt();
            }
        }
        // even if the script ended, another thread may still run one of its annotated statements
        task.abort();
    }

    /**
     * Evaluates an expression.
     *
     * @param expression The expression
     * @param context The context
     * @return The result of the evaluation
     * @throws JexlException.Timeout if the evaluation exceeds the timeout
     * @throws JexlException.Cancel if the calling thread is interrupted while waiting or the executor service cancels the evaluation
     * @throws JexlException if the evaluation fails
     * @throws java.util.concurrent.RejectedExecutionException if the executor service does not accept the evaluation
     */
    public Object evaluate(final JexlExpression expression, final JexlContext context) {
        return expression instanceof Script
            ? execute((Script) expression, context)
            : call(null, () -> expression.callable(context).call());
    }

    /**
     * Executes a script.
     *
     * @param script The script
     * @param context The context
     * @param args The script arguments
     * @return The result of the script
     * @throws JexlException.Timeout if the execution exceeds the timeout
     * @throws JexlException.Cancel if the calling thread is interrupted while waiting or the executor service cancels the script
     * @throws JexlException if the execution fails
     * @throws java.util.concurrent.RejectedExecutionException if the executor service does not accept the script
     */
    public Object execute(final JexlScript script, final JexlContext context, final Object... args) {
        return call(JexlInfo.from(script), script instanceof Script
            ? ((Script) script).deferredCallable(context, args)
            : () -> script.callable(context, args).call());
    }
}
