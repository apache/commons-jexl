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
package org.apache.commons.jexl3.internal;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.commons.jexl3.JexlArithmetic;
import org.apache.commons.jexl3.JexlContext;
import org.apache.commons.jexl3.JexlContext.NamespaceFunctor;
import org.apache.commons.jexl3.JexlEngine;
import org.apache.commons.jexl3.JexlException;
import org.apache.commons.jexl3.JexlException.VariableIssue;
import org.apache.commons.jexl3.JexlInfo;
import org.apache.commons.jexl3.JexlOperator;
import org.apache.commons.jexl3.JexlOptions;
import org.apache.commons.jexl3.introspection.JexlMethod;
import org.apache.commons.jexl3.introspection.JexlPropertyGet;
import org.apache.commons.jexl3.introspection.JexlPropertySet;
import org.apache.commons.jexl3.introspection.JexlUberspect;
import org.apache.commons.jexl3.parser.ASTArrayAccess;
import org.apache.commons.jexl3.parser.ASTAssignment;
import org.apache.commons.jexl3.parser.ASTFunctionNode;
import org.apache.commons.jexl3.parser.ASTIdentifier;
import org.apache.commons.jexl3.parser.ASTIdentifierAccess;
import org.apache.commons.jexl3.parser.ASTMethodNode;
import org.apache.commons.jexl3.parser.ASTNullpNode;
import org.apache.commons.jexl3.parser.ASTReference;
import org.apache.commons.jexl3.parser.ASTTernaryNode;
import org.apache.commons.jexl3.parser.ASTVar;
import org.apache.commons.jexl3.parser.JexlNode;
import org.apache.commons.jexl3.parser.ParserVisitor;
import org.apache.commons.logging.Log;

/**
 * The helper base of an interpreter of JEXL syntax.
 *
 * @since 3.0
 */
public abstract class InterpreterBase extends ParserVisitor {

    /**
     * Helping dispatch function calls.
     */
    protected class CallDispatcher {

        /** The syntactic node. */
        final JexlNode node;

        /** Whether solution is cacheable. */
        final boolean cacheable;

        /** Whether arguments have been narrowed.  */
        boolean narrow;

        /** The method to call. */
        JexlMethod vm;

        /** The method invocation target. */
        Object target;

        /** The actual arguments. */
        Object[] argv;

        /** The cacheable funcall if any. */
        Funcall funcall;

        /**
         * Dispatcher ctor.
         *
         * @param anode The syntactic node.
         * @param acacheable whether resolution can be cached
         */
        CallDispatcher(final JexlNode anode, final boolean acacheable) {
            this.node = anode;
            this.cacheable = acacheable;
        }

        /**
         * Evaluates the method previously dispatched.
         *
         * @param methodName The method name
         * @return The method invocation result
         * @throws Exception when invocation fails
         */
        protected Object eval(final String methodName) throws Exception {
            // we have either evaluated and returned or might have found a method
            if (vm != null) {
                // vm cannot be null if xjexl is null
                final Object eval = vm.invoke(target, argv);
                // cache executor in volatile JexlNode.value
                if (funcall != null) {
                    node.jjtSetValue(funcall);
                }
                return eval;
            }
            return unsolvableMethod(node, methodName, argv);
        }

        /**
         * Whether the method is an arithmetic method.
         *
         * @param methodName The method name
         * @param arguments The method arguments
         * @return true if arithmetic, false otherwise
         */
        protected boolean isArithmeticMethod(final String methodName, final Object[] arguments) {
            vm = uberspect.getMethod(arithmetic, methodName, arguments);
            if (vm != null) {
                argv = arguments;
                target = arithmetic;
                if (cacheable && vm.isCacheable()) {
                    funcall = new ArithmeticFuncall(vm, narrow);
                }
                return true;
            }
            return false;
        }

        /**
         * Whether the method is a context method.
         *
         * @param methodName The method name
         * @param arguments The method arguments
         * @return true if arithmetic, false otherwise
         */
        protected boolean isContextMethod(final String methodName, final Object[] arguments) {
            vm = uberspect.getMethod(context, methodName, arguments);
            if (vm != null) {
                argv = arguments;
                target = context;
                if (cacheable && vm.isCacheable()) {
                    funcall = new ContextFuncall(vm, narrow);
                }
                return true;
            }
            return false;
        }

        /**
         * Whether the method is a target method.
         *
         * @param ntarget The target instance
         * @param methodName The method name
         * @param arguments The method arguments
         * @return true if arithmetic, false otherwise
         */
        protected boolean isTargetMethod(final Object ntarget, final String methodName, final Object[] arguments) {
            // try a method
            vm = uberspect.getMethod(ntarget, methodName, arguments);
            if (vm != null) {
                argv = arguments;
                target = ntarget;
                if (cacheable && vm.isCacheable()) {
                    funcall = new Funcall(vm, narrow);
                }
                return true;
            }
            return false;
        }

        /**
         * Attempt to reuse last funcall cached in volatile JexlNode.value (if
         * it was cacheable).
         *
         * @param ntarget The target instance
         * @param methodName The method name
         * @param arguments The method arguments
         * @return TRY_FAILED if invocation was not possible or failed, the
         * result otherwise
         */
        protected Object tryEval(final Object ntarget, final String methodName, final Object[] arguments) {
            // do we have  a method/function name ?
            // attempt to reuse last funcall cached in volatile JexlNode.value (if it was not a variable)
            if (methodName != null && cacheable && ntarget != null) {
                final Object cached = node.jjtGetValue();
                if (cached instanceof Funcall) {
                    return ((Funcall) cached).tryInvoke(InterpreterBase.this, methodName, ntarget, arguments);
                }
            }
            return JexlEngine.TRY_FAILED;
        }
    }

    /**
     * Cached arithmetic function call.
     */
    protected static class ArithmeticFuncall extends Funcall {

        /**
         * Constructs a new instance.
         *
         * @param jme  The method
         * @param flag The narrow flag
         */
        protected ArithmeticFuncall(final JexlMethod jme, final boolean flag) {
            super(jme, flag);
        }

        @Override
        protected Object tryInvoke(final InterpreterBase ii, final String name, final Object target, final Object[] args) {
            return me.tryInvoke(name, ii.arithmetic, ii.functionArguments(target, narrow, args));
        }
    }

    /**
     * Cached context function call.
     */
    protected static class ContextFuncall extends Funcall {

        /**
         * Constructs a new instance.
         *
         * @param jme  The method
         * @param flag The narrow flag
         */
        protected ContextFuncall(final JexlMethod jme, final boolean flag) {
            super(jme, flag);
        }

        @Override
        protected Object tryInvoke(final InterpreterBase ii, final String name, final Object target, final Object[] args) {
            return me.tryInvoke(name, ii.context, ii.functionArguments(target, narrow, args));
        }
    }

    /**
     * A ctor that needs a context as 1st argument.
     */
    protected static class ContextualCtor extends Funcall {

        /**
         * Constructs a new instance.
         *
         * @param jme The method
         * @param flag The narrow flag
         */
        protected ContextualCtor(final JexlMethod jme, final boolean flag) {
            super(jme, flag);
        }

        @Override
        protected Object tryInvoke(final InterpreterBase ii, final String name, final Object target, final Object[] args) {
            return me.tryInvoke(name, target, ii.callArguments(ii.context, narrow, args));
        }
    }

    /**
     * Cached function call.
     */
    protected static class Funcall implements JexlNode.Funcall {

        /** Whether narrow should be applied to arguments. */
        protected final boolean narrow;

        /** The JexlMethod to delegate the call to. */
        protected final JexlMethod me;

        /**
         * Constructs a new instance.
         *
         * @param jme  The method
         * @param flag The narrow flag
         */
        protected Funcall(final JexlMethod jme, final boolean flag) {
            this.me = jme;
            this.narrow = flag;
        }

        /**
         * Try invocation.
         *
         * @param ii     The interpreter
         * @param name   The method name
         * @param target The method target
         * @param args   The method arguments
         * @return The method invocation result (or JexlEngine.TRY_FAILED)
         */
        protected Object tryInvoke(final InterpreterBase ii, final String name, final Object target, final Object[] args) {
            return me.tryInvoke(name, target, ii.functionArguments(null, narrow, args));
        }
    }

    /** Empty parameters for method matching. */
    protected static final Object[] EMPTY_PARAMS = {};

    /**
     * Pretty-prints a failing property value (de)reference.
     * <p>Used by calls to unsolvableProperty(...).</p>
     *
     * @param node The property node
     * @return The (pretty) string value
     */
    protected static String stringifyPropertyValue(final JexlNode node) {
        return node != null ? new Debugger().depth(1).data(node) : "???";
    }

    /** The JEXL engine. */
    protected final Engine jexl;

    /** The logger. */
    protected final Log logger;

    /** The uberspect. */
    protected final JexlUberspect uberspect;

    /** The arithmetic handler. */
    protected final JexlArithmetic arithmetic;

    /** The context to store/retrieve variables. */
    protected final JexlContext context;

    /** The options. */
    protected final JexlOptions options;

    /** Cache executors. */
    protected final boolean cache;

    /**
     * The cancellation flag of an interpreter, linked to the one of its caller.
     * <p>Cancelling an interpreter aborts it and the ones it calls. A link references a flag, not an interpreter,
     * so that a callable kept after its call does not retain the interpreters that called it.</p>
     */
    static final class Cancellation {
        /** The flag, the one of the context cancellation handle if any. */
        final AtomicBoolean flag;

        /** The cancellation of the caller, null if this is the outermost interpreter. */
        private Cancellation caller;

        /**
         * Creates a cancellation.
         *
         * @param flag The flag, a new one if null
         */
        Cancellation(final AtomicBoolean flag) {
            this.flag = flag != null ? flag : new AtomicBoolean();
        }

        /**
         * Links this cancellation to the one of the caller for the duration of a call.
         * <p>An interpreter re-entered by the template interpreter or through the callables it calls keeps its link,
         * the chain must never become a cycle.</p>
         *
         * @param cancellation The caller cancellation, null if this is the outermost interpreter
         * @return The previous link, to restore when the call ends
         */
        Cancellation calledBy(final Cancellation cancellation) {
            final Cancellation previous = caller;
            if (cancellation == null || !cancellation.isCalledBy(this)) {
                caller = cancellation;
            }
            return previous;
        }

        /**
         * @param cancellation The cancellation to look for
         * @return true if this cancellation is or is called by the argument, false otherwise
         */
        private boolean isCalledBy(final Cancellation cancellation) {
            for (Cancellation c = this; c != null; c = c.caller) {
                if (c == cancellation) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Restores the link to the caller when a call ends.
         * <p>A cancelled call keeps its link until the next one, another thread may still run an annotated statement.</p>
         *
         * @param previous The previous link
         */
        void restore(final Cancellation previous) {
            if (!isAborted() && !Thread.currentThread().isInterrupted()) {
                caller = previous;
            }
        }

        /**
         * @return true if this interpreter or one of its callers was cancelled, false otherwise
         */
        boolean isAborted() {
            for (Cancellation cancellation = this; cancellation != null; cancellation = cancellation.caller) {
                if (cancellation.flag.get()) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Cancellation support. */
    final Cancellation cancelled;

    /** The namespace resolver. */
    protected final JexlContext.NamespaceResolver ns;

    /** The class name resolver. */
    protected final JexlUberspect.ClassNameResolver fqcnSolver;

    /** The operators evaluation delegate. */
    protected final JexlOperator.Uberspect operators;

    /** The map of 'prefix:function' to object resolving as namespaces. */
    protected final Map<String, Object> functions;

    /** The map of dynamically created namespaces, NamespaceFunctor or duck-types of those. */
    protected Map<String, Object> functors;

    /**
     * Creates an interpreter base.
     *
     * @param engine   The engine creating this interpreter
     * @param opts     The evaluation options
     * @param aContext The evaluation context
     */
    protected InterpreterBase(final Engine engine, final JexlOptions opts, final JexlContext aContext) {
        this.jexl = engine;
        this.logger = jexl.logger;
        this.uberspect = jexl.uberspect;
        this.context = aContext != null ? aContext : JexlEngine.EMPTY_CONTEXT;
        this.cache = engine.cache != null;
        final JexlArithmetic jexla = jexl.arithmetic;
        this.options = opts == null ? engine.evalOptions(aContext) : opts;
        this.arithmetic = jexla.options(options);
        if (arithmetic != jexla && !arithmetic.getClass().equals(jexla.getClass()) && logger.isWarnEnabled()) {
            logger.warn("expected arithmetic to be " + jexla.getClass().getSimpleName()
                    + ", got " + arithmetic.getClass().getSimpleName()
            );
        }
        if (this.context instanceof JexlContext.NamespaceResolver) {
            ns = (JexlContext.NamespaceResolver) context;
        } else {
            ns = JexlEngine.EMPTY_NS;
        }
        AtomicBoolean acancel = null;
        if (this.context instanceof JexlContext.CancellationHandle) {
            acancel = ((JexlContext.CancellationHandle) context).getCancellation();
        }
        this.cancelled = new Cancellation(acancel);
        this.functions = options.getNamespaces();
        this.functors = null;
        JexlOperator.Uberspect ops = uberspect.getOperator(arithmetic);
        if (ops == null) {
            ops = new Operator(uberspect, arithmetic);
        }
        this.operators = ops;
        // the import package facility
        this.fqcnSolver = engine.createConstantResolver(options.getImports());
    }

    /**
     * Copy constructor.
     *
     * @param ii The base to copy
     * @param jexla The arithmetic instance to use (or null)
     */
    protected InterpreterBase(final InterpreterBase ii, final JexlArithmetic jexla) {
        jexl = ii.jexl;
        logger = ii.logger;
        uberspect = ii.uberspect;
        arithmetic = jexla;
        context = ii.context;
        options = ii.options.copy();
        cache = ii.cache;
        ns = ii.ns;
        operators = ii.operators;
        cancelled = ii.cancelled;
        functions = ii.functions;
        functors = ii.functors;
        fqcnSolver = ii.fqcnSolver;
    }

    /**
     * Triggered when an annotation processing fails.
     *
     * @param node     The node where the error originated from
     * @param annotation The annotation name
     * @param cause    The cause of error (if any)
     * @return throws a JexlException if strict and not silent, null otherwise
     */
    protected Object annotationError(final JexlNode node, final String annotation, final Throwable cause) {
        rethrowCancel(node, cause);
        if (isStrictEngine()) {
            throw new JexlException.Annotation(node, annotation, cause);
        }
        if (logger.isDebugEnabled()) {
            logger.debug(JexlException.annotationError(node, annotation), cause);
        }
        return null;
    }

    /**
     * Concatenate arguments in call(...).
     *
     * @param target The pseudo-method owner, first to-be argument
     * @param narrow whether we should attempt to narrow number arguments
     * @param args   The other (non-null) arguments
     * @return The arguments array
     */
    protected Object[] callArguments(final Object target, final boolean narrow, final Object[] args) {
        // makes target 1st args, copy others - optionally narrow numbers
        final Object[] nargv = new Object[args.length + 1];
        if (narrow) {
            nargv[0] = functionArgument(true, target);
            for (int a = 1; a <= args.length; ++a) {
                nargv[a] = functionArgument(true, args[a - 1]);
            }
        } else {
            nargv[0] = target;
            System.arraycopy(args, 0, nargv, 1, args.length);
        }
        return nargv;
    }

    /**
     * Cancels this evaluation, setting the cancel flag that will result in a JexlException.Cancel to be thrown.
     *
     * @return false if already cancelled, true otherwise
     */
    protected  boolean cancel() {
        return cancelled.flag.compareAndSet(false, true);
    }

    /**
     * Throws a JexlException.Cancel if script execution was cancelled.
     *
     * @param node The node being evaluated
     */
    protected void cancelCheck(final JexlNode node) {
        if (isCancelled()) {
            throw new JexlException.Cancel(node);
        }
    }

    /**
     * Creates the cancellation that replaces what a cancelled script was about to throw.
     * <p>A Java method may throw its own exception when interrupted.</p>
     *
     * @param node The script or expression node
     * @param failure The exception, suppressed by the cancellation unless it already is one
     * @return The exception to throw
     */
    static JexlException.Cancel cancellation(final JexlNode node, final RuntimeException failure) {
        if (failure instanceof JexlException.Cancel) {
            return (JexlException.Cancel) failure;
        }
        final JexlInfo info = failure instanceof JexlException ? ((JexlException) failure).getInfo() : null;
        final JexlException.Cancel xcancel =
            new JexlException.Cancel(info != null ? info : node.jexlInfo(), "execution cancelled");
        xcancel.addSuppressed(failure);
        return xcancel;
    }

    /**
     * Clears the interrupt of the current thread, this interpreter remaining cancelled if there was one.
     * <p>Only the outermost interpreter does, the ones calling this one must also be cancelled.</p>
     *
     * @param caller The interpreter calling this one, null if this is the outermost
     */
    void consumeInterrupt(final Interpreter caller) {
        if (caller == null && Thread.interrupted()) {
            cancelled.flag.set(true);
        }
    }

    /**
     * Attempt to call close() if supported.
     * <p>This is used when dealing with auto-closeable (duck-like) objects
     *
     * @param closeable The object we'd like to close
     */
    protected void closeIfSupported(final Object closeable) {
        if (closeable != null) {
            final JexlMethod mclose = uberspect.getMethod(closeable, "close", EMPTY_PARAMS);
            if (mclose != null) {
                // a pending interrupt could prevent close() from completing, restore it afterward;
                // an aborted script interrupts close() since nothing else would if it blocks
                boolean interrupted = Thread.interrupted();
                final boolean abort = cancelled.isAborted();
                if (abort) {
                    Thread.currentThread().interrupt();
                }
                try {
                    mclose.invoke(closeable, EMPTY_PARAMS);
                } catch (final Exception xignore) {
                    interrupted |= !abort && isInterruption(xignore);
                    if (!(abort && isInterruption(xignore))) {
                        logger.warn(xignore);
                    }
                } finally {
                    // the thread leaves as it came, an aborted nested script must not interrupt its caller
                    if (interrupted) {
                        Thread.currentThread().interrupt();
                    } else if (abort) {
                        Thread.interrupted();
                    }
                }
            }
        }
    }

    /**
     * Attempt to call close() if supported.
     * <p>This is used when dealing with auto-closeable (duck-like) objects
     *
     * @param closeables The object queue we'd like to close
     */
    protected void closeIfSupported(final Queue<Object> closeables) {
        for(final Object closeable : closeables) {
            closeIfSupported(closeable);
        }
    }

    /**
     * Triggered when a captured variable is const and assignment is attempted.
     *
     * @param node  The node where the error originated from
     * @param variable   The variable name
     * @return throws JexlException if strict and not silent, null otherwise
     */
    protected Object constVariable(final JexlNode node, final String variable) {
        return variableError(node, variable, VariableIssue.CONST);
    }

    /**
     * Defines a variable.
     *
     * @param variable The variable to define
     * @param frame The frame in which it will be defined
     * @return true if definition succeeded, false otherwise
     */
    protected boolean defineVariable(final ASTVar variable, final LexicalFrame frame) {
        final int symbol = variable.getSymbol();
        if (symbol < 0) {
            return false;
        }
        if (variable.isRedefined()) {
            return false;
        }
        return frame.defineSymbol(symbol, variable.isCaptured());
    }

    /**
     * Finds the node causing a NPE for diadic operators.
     *
     * @param node  The parent node
     * @param left  The left argument
     * @param right The right argument
     * @return The left, right or parent node
     */
    protected JexlNode findNullOperand(final JexlNode node, final Object left, final Object right) {
        if (left == null) {
            return node.jjtGetChild(0);
        }
        if (right == null) {
            return node.jjtGetChild(1);
        }
        return node;
    }

    /**
     * @deprecated
     */
    @Deprecated
    protected JexlNode findNullOperand(final RuntimeException xrt, final JexlNode node, final Object left, final Object right) {
        return findNullOperand(node, left, right);
    }

    /**
     * Optionally narrows an argument for a function call.
     *
     * @param narrow whether narrowing should occur
     * @param arg    The argument
     * @return The narrowed argument
     */
    protected Object functionArgument(final boolean narrow, final Object arg) {
        return narrow && arg instanceof Number ? arithmetic.narrow((Number) arg) : arg;
    }

    /**
     * Concatenate arguments in call(...).
     * <p>When target == context, we are dealing with a global namespace function call
     *
     * @param target The pseudo-method owner, first to-be argument
     * @param narrow whether we should attempt to narrow number arguments
     * @param args   The other (non-null) arguments
     * @return The arguments array
     */
    protected Object[] functionArguments(final Object target, final boolean narrow, final Object[] args) {
        // when target == context, we are dealing with the null namespace
        if (target == null || target == context) {
            if (narrow) {
                arithmetic.narrowArguments(args);
            }
            return args;
        }
        // makes target 1st args, copy others - optionally narrow numbers
        final Object[] nargv = new Object[args.length + 1];
        if (narrow) {
            nargv[0] = functionArgument(true, target);
            for (int a = 1; a <= args.length; ++a) {
                nargv[a] = functionArgument(true, args[a - 1]);
            }
        } else {
            nargv[0] = target;
            System.arraycopy(args, 0, nargv, 1, args.length);
        }
        return nargv;
    }

    /**
     * Gets an attribute of an object.
     *
     * @param object    to retrieve value from
     * @param attribute The attribute of the object, e.g. an index (1, 0, 2) or key for a map
     * @param node      The node that evaluated as the object
     * @return The attribute value
     */
    protected Object getAttribute(final Object object, final Object attribute, final JexlNode node) {
        if (object == null) {
            throw new JexlException(node, "object is null");
        }
        cancelCheck(node);
        Exception xcause = null;
        try {
            final JexlOperator operator;
            if (node != null) {
                // attempt to reuse last executor cached in volatile JexlNode.value
                if (cache) {
                    final Object cached = node.jjtGetValue();
                    if (cached instanceof JexlPropertyGet) {
                        final JexlPropertyGet vg = (JexlPropertyGet) cached;
                        final Object value = vg.tryInvoke(object, attribute);
                        if (!vg.tryFailed(value)) {
                            return value;
                        }
                    }
                }
                // try operator overload
                operator = node.jjtGetParent() instanceof ASTArrayAccess ? JexlOperator.ARRAY_GET : JexlOperator.PROPERTY_GET;
                final Object result = operators.tryOverload(node, operator, object, attribute);
                if (result != JexlEngine.TRY_FAILED) {
                    return result;
                }
            } else {
                operator = JexlOperator.PROPERTY_GET;
            }
            // resolve that property
            final List<JexlUberspect.PropertyResolver> resolvers = uberspect.getResolvers(operator, object);
            final JexlPropertyGet vg = uberspect.getPropertyGet(resolvers, object, attribute);
            if (vg != null) {
                final Object value = vg.invoke(object);
                // cache executor in volatile JexlNode.value
                if (node != null && cache && vg.isCacheable()) {
                    node.jjtSetValue(vg);
                }
                return value;
            }
        } catch (final Exception xany) {
            xcause = xany;
        }
        // lets fail
        if (node == null) {
            // direct call
            final String error = "unable to get object property"
                    + ", class: " + object.getClass().getName()
                    + ", property: " + attribute;
            throw new UnsupportedOperationException(error, xcause);
        }
        // safe navigation may apply to an undefined property, an access that failed remains an error
        if (xcause == null && isSafeUndefined(node)) {
            return null;
        }
        final String attrStr = Objects.toString(attribute, null);
        return unsolvableProperty(node, attrStr, true, xcause);
    }

    /**
     * Gets a value of a defined local variable or from the context.
     *
     * @param frame The local frame
     * @param block The lexical block if any
     * @param identifier The variable node
     * @return The value
     */
    protected Object getVariable(final Frame frame, final LexicalScope block, final ASTIdentifier identifier) {
        final int symbol = identifier.getSymbol();
        final String name = identifier.getName();
        // if we have a symbol, we have a scope thus a frame
        if ((options.isLexicalShade() || identifier.isLexical()) && identifier.isShaded()) {
            return undefinedVariable(identifier, name);
        }
        // a local var ?
        if (symbol >= 0 && frame.has(symbol)) {
            final Object value = frame.get(symbol);
            // not out of scope with no lexical shade ?
            if (value != Scope.UNDEFINED) {
                // null operand of an arithmetic operator ?
                if (value == null && isStrictOperand(identifier)) {
                    return unsolvableVariable(identifier, name, false); // defined but null
                }
                return value;
            }
        }
        // consider global
        final Object value = context.get(name);
        // is it null ?
        if (value == null) {
            // is it defined ?
            if (!context.has(name)) {
                // not defined, ignore in some cases...
                final boolean ignore = identifier.jjtGetParent() instanceof ASTReference
                        || isSafeUndefined() && isSafe()
                            && (symbol >= 0 || identifier.jjtGetParent() instanceof ASTAssignment);
                if (!ignore) {
                    return undefinedVariable(identifier, name); // undefined
                }
            } else if (isStrictOperand(identifier)) {
                return unsolvableVariable(identifier, name, false); // defined but null
            }
        }
        return value;
    }

    /**
     * Unwraps what a reflective call threw, through the proxies it may have called.
     *
     * @param failure The failure, may be null
     * @return The exception thrown by the method
     */
    private static Throwable unwrap(final Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof InvocationTargetException
            || cause instanceof UndeclaredThrowableException
            || cause instanceof JexlException.TryFailed) {
            cause = cause.getCause();
        }
        return cause;
    }

    /**
     * Checks whether a failure is due to an interruption of the current thread, which must cancel the script.
     *
     * @param failure The failure, may be null
     * @return true if the failure is an InterruptedException or a reflective call that threw one, false otherwise
     */
    static boolean isInterruption(final Throwable failure) {
        return unwrap(failure) instanceof InterruptedException;
    }

    /**
     * Cancels the script if a failure is due to a cancellation or an interruption, does nothing otherwise.
     * <p>An InterruptedException clears the interrupt; this restores it so the calling interpreters are cancelled as well.</p>
     *
     * @param node The node being evaluated, may be null
     * @param failure The failure, may be null
     * @throws JexlException.Cancel if the script must be cancelled
     */
    public static void rethrowCancel(final JexlNode node, final Throwable failure) {
        final Throwable cause = unwrap(failure);
        if (cause instanceof JexlException.Cancel) {
            throw (JexlException.Cancel) cause;
        }
        if (cause instanceof InterruptedException) {
            Thread.currentThread().interrupt();
            throw new JexlException.Cancel(node);
        }
    }

    /**
     * Triggered when method, function or constructor invocation fails with an exception.
     *
     * @param node       The node triggering the exception
     * @param methodName The method/function name
     * @param xany       The cause
     * @return A JexlException that will be thrown
     */
    protected JexlException invocationException(final JexlNode node, final String methodName, final Throwable xany) {
        rethrowCancel(node, xany);
        final Throwable cause = xany.getCause();
        if (cause instanceof JexlException) {
            return (JexlException) cause;
        }
        return new JexlException(node, methodName, xany);
    }

    /**
     * @return true if interrupt throws a JexlException.Cancel.
     */
    protected boolean isCancellable() {
        return options.isCancellable();
    }

    /**
     * Checks whether this interpreter execution was cancelled, aborted by one of its callers or interrupted.
     *
     * @return true if cancelled, false otherwise
     */
    protected boolean isCancelled() {
        return cancelled.isAborted() || Thread.currentThread().isInterrupted();
    }

    /**
     * Whether this interpreter ignores null in navigation expression as errors.
     *
     * @return true if safe, false otherwise
     */
    protected boolean isSafe() {
        return options.isSafe();
    }

    /**
     * Whether this interpreter is currently evaluating with a silent mode.
     *
     * @return true if silent, false otherwise
     */
    protected boolean isSilent() {
        return options.isSilent();
    }

    /**
     * Whether safe navigation applies to what is undefined in this interpreter.
     *
     * @return true if safe navigation applies to undefined and null, false if it only applies to null
     */
    protected boolean isSafeUndefined() {
        return options.isSafeUndefined();
    }

    /**
     * Whether safe navigation excuses an undefined property.
     * <p>The access to the property is explicitly safe, as in x?.y or x?[y], or the access that follows it is,
     * as in x.y?.z; the safe option does not excuse an undefined property.</p>
     *
     * @param node the node accessing the property
     * @return true if the property evaluates as null, false if it is an error
     */
    protected boolean isSafeUndefined(final JexlNode node) {
        if (!isSafeUndefined()) {
            return false;
        }
        JexlNode access = node;
        JexlNode parent = node.jjtGetParent();
        if (parent instanceof ASTArrayAccess) {
            // an index, as in x?[y] or x[y]?[z]
            final ASTArrayAccess indexed = (ASTArrayAccess) parent;
            final int next = indexOf(indexed, node) + 1;
            if (indexed.isSafeChild(next - 1)) {
                return true;
            }
            if (next < indexed.jjtGetNumChildren()) {
                return indexed.isSafeChild(next);
            }
            access = indexed;
            parent = indexed.jjtGetParent();
        } else if (isSafeAccess(node)) {
            return true;
        }
        // the access that follows, as in x.y?.z
        if (parent == null) {
            return false;
        }
        final int next = indexOf(parent, access) + 1;
        return next > 0 && next < parent.jjtGetNumChildren() && isSafeAccess(parent.jjtGetChild(next));
    }

    /**
     * Seeks a node in its parent.
     *
     * @param parent the parent
     * @param child the child
     * @return the index of the child in its parent, -1 if not found
     */
    private static int indexOf(final JexlNode parent, final JexlNode child) {
        for (int c = 0; c < parent.jjtGetNumChildren(); ++c) {
            if (parent.jjtGetChild(c) == child) {
                return c;
            }
        }
        return -1;
    }

    /**
     * Checks whether an access in a reference is explicitly safe, as in ?.y, ?.y() or ?[y].
     *
     * @param access the access, a method node being checked through the member it calls
     * @return true if the access is safe, false otherwise
     */
    protected static boolean isSafeAccess(final JexlNode access) {
        final JexlNode member = access instanceof ASTMethodNode ? access.jjtGetChild(0) : access;
        if (member instanceof ASTIdentifierAccess) {
            return ((ASTIdentifierAccess) member).isSafe();
        }
        return member instanceof ASTArrayAccess && ((ASTArrayAccess) member).isSafeChild(0);
    }

    /**
     * Whether this interpreter is currently evaluating with a strict engine flag.
     *
     * @return true if strict engine, false otherwise
     */
    protected boolean isStrictEngine() {
        return options.isStrict();
    }

    /**
     * @param node The operand node
     * @return true if this node is an operand of a strict operator, false otherwise
     */
    protected boolean isStrictOperand(final JexlNode node) {
       return node.jjtGetParent().isStrictOperator(arithmetic);
    }

    /**
     * Check if a null evaluated expression is protected by a ternary expression.
     * <p>
     * The rationale is that the ternary / elvis expressions are meant for the user to explicitly take control
     * over the error generation; ie, ternaries can return null even if the engine in strict mode
     * would normally throw an exception.
     * </p>
     *
     * @return true if nullable variable, false otherwise
     */
    protected boolean isTernaryProtected(final JexlNode startNode) {
        JexlNode node = startNode;
        for (JexlNode walk = node.jjtGetParent(); walk != null; walk = walk.jjtGetParent()) {
            // protect only the condition part of the ternary
            if (walk instanceof ASTTernaryNode
                    || walk instanceof ASTNullpNode) {
                return node == walk.jjtGetChild(0);
            }
            if (!(walk instanceof ASTReference || walk instanceof ASTArrayAccess)) {
                break;
            }
            node = walk;
        }
        return false;
    }

    /**
     * Checks whether a variable is defined.
     * <p>The var may be either a local variable declared in the frame and
     * in scope or defined in the context.
     *
     * @param frame The frame
     * @param name The variable name
     * @return true if variable is defined, false otherwise
     */
    protected boolean isVariableDefined(final Frame frame, final String name) {
        if (frame != null) {
            final Integer ref = frame.getScope().getSymbol(name);
            final int symbol = ref != null ? ref : -1;
            // a local var, not out of scope; same as in getVariable
            if (symbol >= 0 && frame.has(symbol) && frame.get(symbol) != Scope.UNDEFINED) {
                return true;
            }
        }
        return context.has(name);
    }

    /**
     * Triggered when an operator fails.
     *
     * @param node     The node where the error originated from
     * @param operator The operator symbol
     * @param cause    The cause of error (if any)
     * @return throws JexlException if strict and not silent, null otherwise
     */
    protected Object operatorError(final JexlNode node, final JexlOperator operator, final Throwable cause) {
        if (isStrictEngine()) {
            throw new JexlException.Operator(node, operator.getOperatorSymbol(), cause);
        }
        if (logger.isDebugEnabled()) {
            logger.debug(JexlException.operatorError(node, operator.getOperatorSymbol()), cause);
        }
        return null;
    }

    /**
     * Triggered when a variable is lexically known as being redefined.
     *
     * @param node  The node where the error originated from
     * @param variable   The variable name
     * @return throws JexlException if strict and not silent, null otherwise
     */
    protected Object redefinedVariable(final JexlNode node, final String variable) {
        return variableError(node, variable, VariableIssue.REDEFINED);
    }

    /**
     * Creates a namespace functor.
     *
     * @param node The node being evaluated
     * @param functor The functor creator
     * @return The functor
     * @throws JexlException.Cancel if creating the functor was interrupted
     */
    private Object createFunctor(final JexlNode node, final JexlContext.NamespaceFunctor functor) {
        try {
            return functor.createFunctor(context);
        } catch (final Exception xany) {
            rethrowCancel(node, xany);
            throw xany;
        }
    }

    /**
     * Resolves a namespace, eventually allocating an instance using context as constructor argument.
     * <p>
     * The lifetime of such instances span the current expression or script evaluation.</p>
     *
     * @param prefix The prefix name (can be null for global namespace)
     * @param node   The AST node
     * @return The namespace instance
     */
    protected Object resolveNamespace(final String prefix, final JexlNode node) {
        Object namespace;
        // check whether this namespace is a functor
        synchronized (this) {
            if (functors != null) {
                namespace = functors.get(prefix);
                if (namespace != null) {
                    return namespace;
                }
            }
        }
        // check if namespace is a resolver
        namespace = ns.resolveNamespace(prefix);
        if (namespace == null) {
            namespace = functions.get(prefix);
            if (namespace == null) {
                namespace = jexl.getNamespace(prefix);
            }
            if (prefix != null && namespace == null) {
                throw new JexlException(node, "no such function namespace " + prefix, null);
            }
        }
        Object functor = null;
        // class or string (*1)
        if (namespace instanceof Class<?> || namespace instanceof String) {
            // the namespace(d) identifier
            final ASTIdentifier nsNode = (ASTIdentifier) node.jjtGetChild(0);
            final boolean cacheable = cache && prefix != null;
            final Object cached = cacheable ? nsNode.jjtGetValue() : null;
            // we know the class is used as namespace of static methods, no functor
            if (cached instanceof Class<?>) {
                return cached;
            }
            // whether reflective auto-instantiation of a functor is allowed for this namespace
            final boolean instantiate = options.isNamespaceInstantiation();
            // attempt to reuse last cached constructor
            if (instantiate && cached instanceof JexlContext.NamespaceFunctor) {
                final Object eval = createFunctor(node, (JexlContext.NamespaceFunctor) cached);
                if (JexlEngine.TRY_FAILED != eval) {
                    functor = eval;
                    namespace = cached;
                }
            }
            if (functor == null) {
                // find a constructor with that context as argument or without
                for (int tried = 0; instantiate && tried < 2; ++tried) {
                    final boolean withContext = tried == 0;
                    final JexlMethod ctor = withContext
                            ? uberspect.getConstructor(namespace, context)
                            : uberspect.getConstructor(namespace);
                    if (ctor != null) {
                        try {
                            functor = withContext
                                    ? ctor.invoke(namespace, context)
                                    : ctor.invoke(namespace);
                            // defensive
                            if (functor != null) {
                                // wrap the namespace in a NamespaceFunctor to shield us from the actual
                                // number of arguments to call it with.
                                final Object nsFinal = namespace;
                                // make it a class (not a lambda!) so instanceof (see *2) will catch it
                                namespace = (NamespaceFunctor) context -> withContext
                                        ? ctor.tryInvoke(null, nsFinal, context)
                                        : ctor.tryInvoke(null, nsFinal);
                                if (cacheable && ctor.isCacheable()) {
                                    nsNode.jjtSetValue(namespace);
                                }
                                break; // we found a constructor that did create a functor
                            }
                        } catch (final Exception xinst) {
                            rethrowCancel(node, xinst);
                            throw new JexlException(node, "unable to instantiate namespace " + prefix, xinst);
                        }
                    }
                }
                // did not, will not create a functor instance; use a class, namespace of static methods
                if (functor == null) {
                    // try to find a class with that name; getClassByName is permission-aware and returns
                    // null when the class is denied by permissions or cannot be located (f047).
                    if (namespace instanceof String) {
                        final Class<?> clazz = uberspect.getClassByName((String) namespace);
                        if (clazz == null) {
                            throw new JexlException(node, "no such class namespace " + prefix, null);
                        }
                        namespace = clazz;
                    }
                    // only cache the Class<?> when instantiation was attempted (and no ctor was found);
                    // when instantiation is disabled we skip the ctor search, so the cache entry would be
                    // ambiguous: a later execution with instantiation enabled would hit the Class<?> fast-path
                    // and never try the constructor.
                    if (cacheable && instantiate) {
                        nsNode.jjtSetValue(namespace);
                    }
                }
            }
        }
        // if a namespace functor, instantiate the functor (if not done already) and store it (*2)
        if (functor == null && namespace instanceof JexlContext.NamespaceFunctor) {
            functor = createFunctor(node, (JexlContext.NamespaceFunctor) namespace);
        }
        // got a functor, store it and return it
        if (functor != null) {
            synchronized (this) {
                if (functors == null) {
                    functors = new HashMap<>();
                }
                functors.put(prefix, functor);
            }
            return functor;
        }
        return namespace;
    }

    /**
     * Sets an attribute of an object.
     *
     * @param object    to set the value to
     * @param attribute The attribute of the object, e.g. an index (1, 0, 2) or key for a map
     * @param value     The value to assign to the object's attribute
     * @param node      The node that evaluated as the object
     */
    protected void setAttribute(final Object object, final Object attribute, final Object value, final JexlNode node) {
        cancelCheck(node);
        Exception xcause = null;
        try {
            final JexlOperator operator;
            if (node != null) {
                // attempt to reuse last executor cached in volatile JexlNode.value
                if (cache) {
                    final Object cached = node.jjtGetValue();
                    if (cached instanceof JexlPropertySet) {
                        final JexlPropertySet setter = (JexlPropertySet) cached;
                        final Object eval = setter.tryInvoke(object, attribute, value);
                        if (!setter.tryFailed(eval)) {
                            return;
                        }
                    }
                }
                // try operator overload
                operator = node.jjtGetParent() instanceof ASTArrayAccess ? JexlOperator.ARRAY_SET : JexlOperator.PROPERTY_SET;
                final Object result = operators.tryOverload(node, operator, object, attribute, value);
                if (result != JexlEngine.TRY_FAILED) {
                    return;
                }
            } else {
                operator = JexlOperator.PROPERTY_SET;
            }
            // resolve that property
            final List<JexlUberspect.PropertyResolver> resolvers = uberspect.getResolvers(operator, object);
            JexlPropertySet vs = uberspect.getPropertySet(resolvers, object, attribute, value);
            // if we can't find an exact match, narrow the value argument and try again
            if (vs == null) {
                // replace all numbers with the smallest type that will fit
                final Object[] narrow = {value};
                if (arithmetic.narrowArguments(narrow)) {
                    vs = uberspect.getPropertySet(resolvers, object, attribute, narrow[0]);
                }
            }
            if (vs != null) {
                // cache executor in volatile JexlNode.value
                vs.invoke(object, value);
                if (node != null && cache && vs.isCacheable()) {
                    node.jjtSetValue(vs);
                }
                return;
            }
        } catch (final Exception xany) {
            xcause = xany;
        }
        // lets fail
        if (node == null) {
            // direct call
            final String error = "unable to set object property"
                    + ", class: " + object.getClass().getName()
                    + ", property: " + attribute
                    + ", argument: " + value.getClass().getSimpleName();
            throw new UnsupportedOperationException(error, xcause);
        }
        final String attrStr = Objects.toString(attribute, null);
        unsolvableProperty(node, attrStr, true, xcause);
    }

    /**
     * Sets a variable in the global context.
     * <p>If interpretation applies lexical shade, the variable must exist (ie
     * the context has(...) method returns true) otherwise an error occurs.
     *
     * @param node The node
     * @param name The variable name
     * @param value The variable value
     */
    protected void setContextVariable(final JexlNode node, final String name, final Object value) {
        boolean lexical = options.isLexicalShade();
        if (!lexical && node instanceof ASTIdentifier) {
            lexical = ((ASTIdentifier) node).isLexical();
        }
        if (lexical && !context.has(name)) {
            throw new JexlException.Variable(node, name, true);
        }
        try {
            context.set(name, value);
        } catch (final UnsupportedOperationException xsupport) {
            throw new JexlException(node, "context is readonly", xsupport);
        }
    }

    /**
     * Pretty-prints a failing property (de)reference.
     * <p>Used by calls to unsolvableProperty(...).</p>
     *
     * @param node The property node
     * @return The (pretty) string
     */
    protected String stringifyProperty(final JexlNode node) {
        if (node instanceof ASTArrayAccess) {
            return "[" + stringifyPropertyValue(node.jjtGetChild(0)) + "]";
        }
        if (node instanceof ASTMethodNode) {
            return stringifyPropertyValue(node.jjtGetChild(0));
        }
        if (node instanceof ASTFunctionNode) {
            return stringifyPropertyValue(node.jjtGetChild(0));
        }
        if (node instanceof ASTIdentifier) {
            return ((ASTIdentifier) node).getName();
        }
        if (node instanceof ASTReference) {
            return stringifyProperty(node.jjtGetChild(0));
        }
        return stringifyPropertyValue(node);
    }

    /**
     * Triggered when a variable is lexically known as undefined.
     *
     * @param node  The node where the error originated from
     * @param variable   The variable name
     * @return throws JexlException if strict and not silent, null otherwise
     */
    protected Object undefinedVariable(final JexlNode node, final String variable) {
        return variableError(node, variable, VariableIssue.UNDEFINED);
    }

    /**
     * Triggered when a method cannot be resolved.
     *
     * @param node   The node where the error originated from
     * @param method The method name
     * @return throws JexlException if strict and not silent, null otherwise
     */
    protected Object unsolvableMethod(final JexlNode node, final String method) {
        return unsolvableMethod(node, method, null);
    }

    /**
     * Triggered when a method cannot be resolved.
     *
     * @param node   The node where the error originated from
     * @param method The method name
     * @param args The method arguments
     * @return throws JexlException if strict and not silent, null otherwise
     */
    protected Object unsolvableMethod(final JexlNode node, final String method, final Object[] args) {
        if (isStrictEngine() && !isTernaryProtected(node)) {
            throw new JexlException.Method(node, method, args);
        }
        if (logger.isDebugEnabled()) {
            logger.debug(JexlException.methodError(node, method, args));
        }
        return null;
    }

    /**
     * Triggered when a property cannot be resolved.
     *
     * @param node  The node where the error originated from
     * @param property   The property node
     * @param cause The cause if any
     * @param undef whether the property is undefined or null
     * @return throws JexlException if strict and not silent, null otherwise
     */
    protected Object unsolvableProperty(final JexlNode node, final String property, final boolean undef, final Throwable cause) {
        rethrowCancel(node, cause);
        if (isStrictEngine() && !isTernaryProtected(node)) {
            throw new JexlException.Property(node, property, undef, cause);
        }
        if (logger.isDebugEnabled()) {
            logger.debug(JexlException.propertyError(node, property, undef));
        }
        return null;
    }

    /**
     * Triggered when a variable cannot be resolved.
     *
     * @param node  The node where the error originated from
     * @param variable   The variable name
     * @param undef whether the variable is undefined or null
     * @return throws JexlException if strict and not silent, null otherwise
     */
    protected Object unsolvableVariable(final JexlNode node, final String variable, final boolean undef) {
        return variableError(node, variable, undef? VariableIssue.UNDEFINED : VariableIssue.NULLVALUE);
    }

    /**
     * Triggered when a variable generates an issue.
     *
     * @param node  The node where the error originated from
     * @param variable   The variable name
     * @param issue The issue type
     * @return throws JexlException if strict and not silent, null otherwise
     */
    protected Object variableError(final JexlNode node, final String variable, final VariableIssue issue) {
        if (isStrictEngine() && !isTernaryProtected(node)) {
            throw new JexlException.Variable(node, variable, issue);
        }
        if (logger.isDebugEnabled()) {
            logger.debug(JexlException.variableError(node, variable, issue));
        }
        return null;
    }
}
