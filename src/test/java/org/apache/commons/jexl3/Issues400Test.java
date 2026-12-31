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

import static org.apache.commons.jexl3.introspection.JexlPermissions.RESTRICTED;
import static org.apache.commons.jexl3.introspection.JexlPermissions.UNRESTRICTED;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.Closeable;
import java.io.File;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import org.apache.commons.jexl3.internal.Debugger;
import org.apache.commons.jexl3.internal.Engine32;
import org.apache.commons.jexl3.internal.Scope;
import org.apache.commons.jexl3.internal.TemplateEngine;
import org.apache.commons.jexl3.introspection.JexlPermissions;
import org.apache.commons.jexl3.introspection.JexlSandbox;
import org.apache.commons.jexl3.parser.ASTJexlScript;
import org.apache.commons.jexl3.parser.JexlScriptParser;
import org.apache.commons.jexl3.parser.Parser;
import org.apache.commons.jexl3.parser.StringParser;
import org.apache.commons.jexl3.parser.StringProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Test cases for reported issue between JEXL-300 and JEXL-399.
 */
public class Issues400Test {

    public static class VinzCaller {
        private final JexlContext context;

        VinzCaller(final JexlContext context) {
            this.context = context;
        }

        public Object execute(final JexlScript script) {
            return script.execute(context);
        }
    }

    public static class VinzContext extends MapContext {
        public String member(final String m, final String u) {
            return m + '.' + u;
        }
    }

    /**
     * Any function in a context can be used as a method of its first parameter. Overloads are respected.
     */
    public static class XuContext extends MapContext {

        public String join(final int[] list, final String str) {
            return join(Arrays.stream(list).iterator(), str);
        }

        public String join(final Iterable<?> list, final String str) {
            return join(list.iterator(), str);
        }

        public String join(final Iterator<?> iterator, final String str) {
            if (!iterator.hasNext()) {
                return "";
            }
            final StringBuilder strb = new StringBuilder(256);
            strb.append(iterator.next().toString());
            while (iterator.hasNext()) {
                strb.append(str);
                strb.append(Objects.toString(iterator.next(), "?"));
            }
            return strb.toString();
        }
    }

    private static void run404(final JexlEngine jexl, final String src, final Object... a) {
        final JexlScript script = jexl.createScript(src, "a", "b");
        if (!src.endsWith(";")) {
            assertEquals(script.getSourceText(), script.getParsedText());
        }
        final Object result = script.execute(null, a);
        assertEquals(42, result);
    }

    @BeforeAll
    static void setUpClass() {
        JexlBuilder.setDefaultPermissions(JexlTestCase.TEST_PERMS);
    }

    @Test
    void test402() {
        final JexlContext jc = new MapContext();
        // @formatter:off
      final String[] sources = {
        "if (true) { return }",
        "if (true) { 3; return }",
        "(x->{ 3; return })()"
      };
      // @formatter:on
        final JexlEngine jexl = new JexlBuilder().create();
        for (final String source : sources) {
            final JexlScript e = jexl.createScript(source);
            final Object o = e.execute(jc);
            assertNull(o);
        }
    }

    @Test
    void test403() {
        // @formatter:off
        final String[] strings = {
            "  map1.`${item.a}` = 1;\n",
            "  map1[`${item.a}`] = 1;\n",
            "  map1[item.a] = 1;\n"
         };
        // @formatter:on
        for (final String setmap : strings) {
            // @formatter:off
            final String src = "var a = {'a': 1};\n" +
                "var list = [a, a];\n" +
                "let map1 = {:};\n" +
                "for (let item : list) {\n" +
                setmap +
                "}\n " +
                "map1";
            // @formatter:on
            final JexlEngine jexl = new JexlBuilder().cache(64).create();
            final JexlScript script = jexl.createScript(src);
            for (int i = 0; i < 2; ++i) {
                final Object result = script.execute(null);
                assertInstanceOf(Map.class, result);
                final Map<?, ?> map = (Map<?, ?>) result;
                assertEquals(1, map.size());
                final Object val = jexl.createScript("m -> m[1]").execute(null, map);
                assertEquals(1, val);
            }
        }
    }

    @Test
    void test404a() {
        final JexlEngine jexl = new JexlBuilder().cache(64).strict(true).safe(false).create();
        Map<String, Object> a = Collections.singletonMap("b", 42);
        // access is constant
        for (final String src : new String[]{"a.b", "a?.b", "a['b']", "a?['b']", "a?.`b`"}) {
            run404(jexl, src, a);
            run404(jexl, src + ";", a);
        }
        // access is variable
        for (final String src : new String[]{"a[b]", "a?[b]", "a?.`${b}`"}) {
            run404(jexl, src, a, "b");
            run404(jexl, src + ";", a, "b");
        }
        // add a 3rd access
        final Map<String, Object> b = Collections.singletonMap("c", 42);
        a = Collections.singletonMap("b", b);
        for (final String src : new String[]{"a[b].c", "a?[b]?['c']", "a?.`${b}`.c"}) {
            run404(jexl, src, a, "b");
        }
    }

    @Test
    void test404b() {
        // @formatter:off
      final JexlEngine jexl = new JexlBuilder()
          .cache(64)
          .strict(true)
          .safe(false)
          .create();
      // @formatter:on
        final Map<String, Object> b = Collections.singletonMap("c", 42);
        final Map<String, Object> a = Collections.singletonMap("b", b);
        JexlScript script;
        Object result;
        script = jexl.createScript("a?['B']?['C']", "a");
        result = script.execute(null, a);
        assertEquals(script.getSourceText(), script.getParsedText());
        assertNull(result);
        script = jexl.createScript("a?['b']?['C']", "a");
        assertEquals(script.getSourceText(), script.getParsedText());
        result = script.execute(null, a);
        assertNull(result);
        script = jexl.createScript("a?['b']?['c']", "a");
        assertEquals(script.getSourceText(), script.getParsedText());
        result = script.execute(null, a);
        assertEquals(42, result);
        script = jexl.createScript("a?['B']?['C']?: 1042", "a");
        assertEquals(script.getSourceText(), script.getParsedText());
        result = script.execute(null, a);
        assertEquals(1042, result);
        // can still do ternary, note the space between ? and [
        script = jexl.createScript("a? ['B']:['C']", "a");
        result = script.execute(null, a);
        assertArrayEquals(new String[]{"B"}, (String[]) result);
        script = jexl.createScript("a?['b'] ?: ['C']", "a");
        result = script.execute(null, a);
        assertEquals(b, result);
        script = jexl.createScript("a?['B'] ?: ['C']", "a");
        result = script.execute(null, a);
        assertArrayEquals(new String[]{"C"}, (String[]) result);
    }

    /**
     * The safe-navigation bit of an array access must be keyed to the bracket (child) position,
     * not to the count of '?[' seen (JEXL-security f020). A mixed chain like 'a[b]?[c]' must mark
     * only the second child as safe; round-tripping through the Debugger proves the right child
     * carries the '?'.
     */
    @Test
    void testSafeNavBitIndexing() {
        // @formatter:off
        final JexlEngine jexl = new JexlBuilder()
            .cache(64)
            .strict(true)
            .safe(false)
            .create();
        // @formatter:on
        // Debugger reconstructs '?[' from isSafeChild(i); mixed chains must round-trip verbatim.
        final String[] sources = {
            "a[b]?[c]",
            "a?[b][c]",
            "a[b][c]?[d]",
            "a?[b]?[c]",
            "a[b][c]"
        };
        for (final String src : sources) {
            final JexlScript script = jexl.createScript(src, "a", "b", "c", "d");
            assertEquals(src, script.getParsedText(), src);
        }
        // and the leading-non-safe / trailing-safe split behaves at evaluation time:
        // a is present, a[b] is null -> the trailing ?[c] shields the null, yielding null (not a throw).
        final Map<String, Object> a = Collections.singletonMap("x", 42);
        final JexlScript shielded = jexl.createScript("a[b]?[c]", "a", "b", "c");
        assertNull(shielded.execute(null, a, "missing", "c"));
        // whereas the leading, non-safe [b] on a null base still throws.
        final JexlScript unshielded = jexl.createScript("a[b]?[c]", "a", "b", "c");
        assertThrows(JexlException.class, () -> unshielded.execute(null, null, "b", "c"));
    }

    @Test
    void test406a() {
        // @formatter:off
        final JexlEngine jexl = new JexlBuilder()
            .cache(64)
            .strict(true)
            .safe(false)
            .create();
        // @formatter:on

        final JexlContext context = new XuContext();
        // @formatter:off
        final List<String> list = Arrays.asList(
            "[1, 2, 3, 4, ...].join('-')", // List<Integer>
            "[1, 2, 3, 4,].join('-')", // int[]
            "(1 .. 4).join('-')", // iterable<Integer>
            "join([1, 2, 3, 4, ...], '-')",
            "join([1, 2, 3, 4], '-')",
            "join((1 .. 4), '-')");
        // @formatter:on
        for (final String src : list) {
            final JexlScript script = jexl.createScript(src);
            final Object result = script.execute(context);
            assertEquals("1-2-3-4", result, src);
        }

        final String src0 = "x.join('*')";
        final JexlScript script0 = jexl.createScript(src0, "x");
        final String src1 = "join(x, '*')";
        final JexlScript script1 = jexl.createScript(src1, "x");
        for (final Object x : Arrays.asList(Arrays.asList(1, 2, 3, 4), new int[]{1, 2, 3, 4})) {
            Object result = script0.execute(context, x);
            assertEquals("1*2*3*4", result, src0);
            result = script1.execute(context, x);
            assertEquals("1*2*3*4", result, src1);
        }
    }

    @Test
    void test407() {
        // Java version
        final double r = 99.0d + 7.82d - 99.0d - 7.82d;
        assertEquals(0d, r, 8.e-15); // Not zero, IEEE 754
        // jexl
        final JexlEngine jexl = new JexlBuilder().create();
        final JexlScript script = jexl.createScript("a + b - a - b", "a", "b");
        // using doubles, same as Java
        Number result = (Number) script.execute(null, 99.0d, 7.82d);
        assertEquals(0d, result.doubleValue(), 8.e-15);
        // using BigdDecimal, more precise, still not zero
        result = (Number) script.execute(null, new BigDecimal("99.0"), new BigDecimal("7.82"));
        assertEquals(0d, result.doubleValue(), 3.e-32);
    }

    @Test
    void test412() {
        final Map<Object, Object> ctl = new HashMap<>();
        ctl.put("one", 1);
        ctl.put("two", 2);
        final String fnsrc0 = "function f(x) { x }\n" + "let one = 'one', two = 'two';\n";
        // @formatter:off
        final List<String> list = Arrays.asList(
            "{ one : f(1), two:f(2) }",
            "{ one: f(1), two: f(2) }",
            "{ one: f(1), two:f(2) }",
            "{ one :f(1), two:f(2) }");
        // @formatter:on
        for (final String map0 : list) {
            final String fnsrc = fnsrc0 + map0;
            final JexlContext jc = new MapContext();
            final JexlEngine jexl = new JexlBuilder().create();
            final JexlScript e = jexl.createScript(fnsrc);
            final Object o = e.execute(jc);
            assertInstanceOf(Map.class, o);
            final Map<?, ?> map = (Map<?, ?>) o;
            assertEquals(map, ctl);
        }
    }

    @Test
    void test413a() {
        final JexlBuilder builder = new JexlBuilder();
        final JexlEngine jexl = builder.create();
        final JexlScript script = jexl.createScript("var c = 42; var f = y -> c += y; f(z)", "z");
        final Number result = (Number) script.execute(null, 12);
        assertEquals(54, result);
    }

    @Test
    void test413b() {
        final JexlBuilder builder = new JexlBuilder();
        final JexlOptions options = builder.options();
        options.setConstCapture(true);
        options.setLexical(true);
        final JexlEngine jexl = builder.create();
        final JexlScript script = jexl.createScript("var c = 42; var f = y -> c += y; f(z)", "z");
        final JexlException.Variable xvar = assertThrows(JexlException.Variable.class,
            () -> script.execute(null, 12), "c should be const");
        assertEquals("c", xvar.getVariable());
    }

    @Test
    void test413c() {
        final JexlBuilder builder = new JexlBuilder();
        final JexlEngine jexl = builder.create();
        final String pragma = "#pragma jexl.options '+constCapture'\n"
            + "var c = 42; var f = y -> c += y; f(z)";
        final JexlScript script = jexl.createScript(pragma, "z");
        final JexlException.Variable xvar = assertThrows(
            JexlException.Variable.class, () -> script.execute(null, 12), "c should be const");
        assertEquals("c", xvar.getVariable());
    }

    @Test
    void test413d() {
        final JexlBuilder builder = new JexlBuilder().features(new JexlFeatures().constCapture(true));
        final JexlEngine jexl = builder.create();
        final JexlException.Parsing xparse = assertThrows(JexlException.Parsing.class,
            () -> jexl.createScript("var c = 42; var f = y -> c += y; f(z)", "z"),
            "c should be const");
        assertTrue(xparse.getMessage().contains("const"));
    }

    @Test
    void test415() {
        final JexlBuilder builder = new JexlBuilder().features(new JexlFeatures().constCapture(true));
        final JexlEngine jexl = builder.create();
        JexlScript script;
        Object result;
        script = jexl.createScript("`#${c}`", "c");
        result = script.execute(null, 42);
        assertEquals("#42", result.toString());
        script = jexl.createScript("`$${c}`", "c");
        result = script.execute(null, 42);
        assertEquals("$42", result.toString());
        script = jexl.createScript("`$#{c}`", "c");
        result = script.execute(null, 42);
        assertEquals("$42", result.toString());
        script = jexl.createScript("`##{c}`", "c");
        result = script.execute(null, 42);
        assertEquals("#42", result.toString());
        script = jexl.createScript("`--##{c}`", "c");
        result = script.execute(null, 42);
        assertEquals("--#42", result.toString());
    }

    @Test
    void test419() throws NoSuchMethodException {
        // check RESTRICTED permissions denies call to System::currentTimeMillis()
        final Method currentTimeMillis = System.class.getMethod("currentTimeMillis");
        assertFalse(RESTRICTED.allow(currentTimeMillis));
        // compose using a positive class permission to allow just System::currentTimeMillis()
        final JexlPermissions permissions = RESTRICTED.compose("java.lang { +System { currentTimeMillis(); } }");
        // check no side effect on compose
        assertTrue(permissions.allow(currentTimeMillis));
        assertFalse(RESTRICTED.allow(currentTimeMillis));

        // An engine with the System class as namespace and the positive permissions
        final JexlEngine jexl = new JexlBuilder()
            .namespaces(Collections.singletonMap("sns", System.class))
            .permissions(permissions)
            .create();

        final AtomicLong result = new AtomicLong();
        assertEquals(0, result.get());
        final long now = System.currentTimeMillis();
        // calling System::currentTimeMillis() is allowed and behaves as expected
        jexl.createScript("result.set(sns:currentTimeMillis())", "result").execute(null, result);
        assertTrue(result.get() >= now);

        // we still cant call anything else
        final JexlScript script = jexl.createScript("sns:gc()");
        final JexlException.Method method = assertThrows(JexlException.Method.class, () -> script.execute(null));
        assertEquals("gc", method.getMethod());

    }

    @Test
    void testDocBreakContinue() {
        final JexlBuilder builder = new JexlBuilder().features(new JexlFeatures().constCapture(true));
        final JexlEngine jexl = builder.create();
        JexlScript script;
        Object result;
        // @formatter:off
        final String srcContinue = "let text = '';\n" +
            "for (let i : (4..2)) { if (i == 3) continue; text += i; }\n" +
            "text;";
        // @formatter:on
        script = jexl.createScript(srcContinue);
        result = script.execute(null);
        assertEquals("42", result);
        // @formatter:off
        final String srcBreak = "let i = 33;\n" +
            "while (i < 66) { if (i == 42) { break; } i += 1; }\n" +
            "i;";
        // @formatter:on
        script = jexl.createScript(srcBreak);
        result = script.execute(null);
        assertEquals(42, result);
    }

    @Test
    void testNamespaceVsTernary0() {
        final VinzContext ctxt = new VinzContext();
        ctxt.set("Users", "USERS");
        final JexlEngine jexl = new JexlBuilder().safe(false).strict(true).silent(false).create();
        // @formatter:off
        JexlScript script = jexl.createScript("() -> {\n"
            + "  var fn = (user) -> {\n"
            + "     user ? user : member(Users, 'user');\n"
            + "  }\n"
            + "}");
        // @formatter:on
        Object r = script.execute(ctxt);
        assertNotNull(r);
        script = (JexlScript) r;
        r = script.execute(ctxt);
        assertEquals("USERS.user", r);
    }

    @Test
    void testNamespaceVsTernary1() {
        final VinzContext ctxt = new VinzContext();
        ctxt.set("Users", "USERS");
        ctxt.set("vinz", new VinzCaller(ctxt));
        final JexlEngine jexl = new JexlBuilder().safe(false).strict(true).silent(false).create();
        // @formatter:off
        final JexlScript script = jexl.createScript(
            "vinz.execute(() -> {\n"
            + "  var test = 42;\n"
            + "  var user = useTest ? test : member(Users, 'user');\n"
            + "})\n" , "useTest");
        // @formatter:on
        Object r = script.execute(ctxt, false);
        assertNotNull(r);
        assertEquals("USERS.user", r);
        r = script.execute(ctxt, true);
        assertNotNull(r);
        assertEquals(42, r);
    }

    public static class Ns429 {
        public int f(final int x) {
            return x * 10000 + 42;
        }
    }

    @Test
    void test429a() {
        final MapContext ctxt = new MapContext();
        final JexlFeatures features = JexlFeatures.createDefault();
        final JexlEngine jexl = new JexlBuilder().features(features).safe(false).strict(true).silent(false).create();
        final JexlScript f = jexl.createScript("x -> x");
        ctxt.set("f", f);
        String src = "#pragma jexl.namespace.b " + Ns429.class.getName() + "\n" + "b ? b : f(2);";
        JexlScript script = jexl.createScript(src, "b");
        assertEquals(1, (int) script.execute(ctxt, 1));

        src = "#pragma jexl.namespace.b " + Ns429.class.getName() + "\n" + "b ? b:f(2) : 1;";
        script = jexl.createScript(src, "b");
        assertEquals(20042, (int) script.execute(ctxt, 1));
    }

    @Test
    void test429b() {
        final MapContext ctxt = new MapContext();
        ctxt.set("b", 1);
        final JexlFeatures features = JexlFeatures.createDefault();
        features.namespaceIdentifier(true);
        final JexlEngine jexl = new JexlBuilder().features(features).safe(false).strict(true).silent(false).create();
        final JexlScript f = jexl.createScript("x -> x");
        ctxt.set("f", f);
        String src = "#pragma jexl.namespace.b " + Ns429.class.getName() + "\n" + "b ? b : f(2);";
        JexlScript script = jexl.createScript(src);
        assertEquals(1, (int) script.execute(ctxt));

        src = "#pragma jexl.namespace.b " + Ns429.class.getName() + "\n" + "b ? b:f(2) : 1;";
        script = jexl.createScript(src);
        assertEquals(20042, (int) script.execute(ctxt));
    }

    @Test
    void test431a() {
        final JexlEngine jexl = new JexlBuilder().create();
        final String src = "let x = 0; try { x += 19 } catch (let error) { return 169 } "
            + "try { x += 23 } catch (let error) { return 169 }";
        final JexlScript script = jexl.createScript(src);
        assertNotNull(script);
        final Object result = script.execute(null);
        assertEquals(42, result);
    }

    Closeable foo() {
        return null;
    }

    @Test
    void test431b() {
        final JexlEngine jexl = new JexlBuilder().create();
        final String src = "let x = 0; try(let error) { x += 19 } catch (let error) { return 169 } "
            + "try { x += 23 } catch (let error) { return 169 }";
        final JexlScript script = jexl.createScript(src);
        assertNotNull(script);
        final Object result = script.execute(null);
        assertEquals(42, result);
    }

    @Test
    void test431c() {
        final JexlEngine jexl = new JexlBuilder().create();
        final String src = "let xx = 0; try { xx += 19 } catch (let xx) { return 169 }";
        try {
            final JexlScript script = jexl.createScript(src);
            fail("xx is already defined in scope");
        } catch (final JexlException.Parsing parsing) {
            assertTrue(parsing.getDetail().contains("xx"));
        }
    }

    @Test
    void test433() {
        final JexlEngine jexl = new JexlBuilder().create();
        final String src = "let condition = true; if (condition) { return; }";
        final JexlScript script = jexl.createScript(src);
        assertNotNull(script);
        final Object result = script.execute(null);
        assertNull(result);
        final Debugger debugger = new Debugger();
        assertTrue(debugger.debug(script));
        final String dbgStr = debugger.toString();
        assertTrue(JexlTestCase.equalsIgnoreWhiteSpace(src, dbgStr));
    }

    @Test
    void test434() {
        final JexlEngine jexl = new JexlBuilder().safe(false).strict(true).create();
        final String src = "let foo = null; let value = foo?[bar]";
        final JexlScript script = jexl.createScript(src);
        assertNotNull(script);
        final Object result = script.execute(null);
        assertNull(result);
    }

    public static class Arithmetic435 extends JexlArithmetic {
        public Arithmetic435(final boolean strict) {
            super(strict);
        }

        public Object empty(final String type) {
            if ("list".equals(type)) {
                return Collections.emptyList();
            }
            return null;
        }
    }

    @Test
    void test435() {
        final JexlArithmetic arithmetic = new Arithmetic435(true);
        final JexlEngine jexl = new JexlBuilder().arithmetic(arithmetic).create();
        final String src = "empty('list')";
        final JexlScript script = jexl.createScript(src);
        assertNotNull(script);
        final Object result = script.execute(null);
        assertInstanceOf(List.class, result);
    }

    @Test
    void test436a() {
        final String[] srcs = {"let i = null; ++i", "let i; ++i;", "let i; i--;", "let i; i++;"};
        run436(null, srcs);
    }

    @Test
    void test436b() {
        final String[] srcs = {"var i = null; ++i", "var i; ++i;", "var i; i--;", "var i; i++;"};
        run436(null, srcs);
    }

    @Test
    void test436c() {
        final JexlContext ctxt = new MapContext();
        ctxt.set("i", null);
        final String[] srcs = {"++i", "++i;", "i--;", "i++;"};
        run436(null, srcs);
    }

    void run436(final JexlContext ctxt, final String[] srcs) {
        final JexlEngine jexl = new JexlBuilder().create();
        for (final String src : srcs) {
            final JexlScript script = jexl.createScript(src);
            assertThrows(JexlException.Operator.class, () -> script.execute(ctxt));
        }
    }

    @Test
    void test437a() {
        final JexlEngine jexl = new JexlBuilder().create();
        final String src = "let values = [...]\n"
            + "function append(const value) {\n"
            + "  values.add(value)\n"
            + "}\n"
            + "\n"
            + "append(1)\n"
            + "append(2)\n"
            + "return values ";
        final JexlScript script = jexl.createScript(src);
        assertNotNull(script);
        final Object result = script.execute(null);
        assertInstanceOf(List.class, result);
        final List<?> values = (List<?>) result;
        assertEquals(2, values.size());
    }

    @Test
    void test437b() {
        final JexlFeatures features = JexlFeatures.createDefault().ambiguousStatement(true);
        assertTrue(features.supportsAmbiguousStatement());
        final JexlEngine jexl = new JexlBuilder().features(features).create();
        final String src = "let values = [...]"
            + "function append(const value) {"
            + "  values.add(value)"
            + "}"
            + "append(1)"
            + "append(2)"
            + "return values ";
        final JexlScript script = jexl.createScript(src);
        assertNotNull(script);
        final Object result = script.execute(null);
        assertInstanceOf(List.class, result);
        final List<?> values = (List<?>) result;
        assertEquals(2, values.size());
    }

    /**
     * The set of characters that may be followed by a '='.
     */
    static final char[] EQ_FRIEND;

    static {
        final char[] eq = {'!', ':', '<', '>', '^', '|', '&', '+', '-', '/', '*', '~', '='};
        Arrays.sort(eq);
        EQ_FRIEND = eq;
    }

    /**
     * Transcodes a SQL-inspired expression to a JEXL expression.
     *
     * @param expr The expression to transcode
     * @return The resulting expression
     */
    private static String transcodeSQLExpr(final CharSequence expr) {
        final StringBuilder strb = new StringBuilder(expr.length());
        final int end = expr.length();
        char previous = 0;
        for (int i = 0; i < end; ++i) {
            final char c = expr.charAt(i);
            if (previous == '<') {
                // previous char a '<' now followed by '>'
                if (c == '>') {
                    // replace '<>' with '!='
                    strb.append("!=");
                    previous = c;
                    continue;
                }
                strb.append('<');
            }
            if (c != '<') {
                if (c == '=') {
                    // replace '=' with '==' when it does not follow a 'friend'
                    if (Arrays.binarySearch(EQ_FRIEND, previous) >= 0) {
                        strb.append(c);
                    } else {
                        strb.append("==");
                    }
                } else {
                    strb.append(c);
                    if (c == '"' || c == '\'') {
                        // read string, escape '\'
                        boolean escape = false;
                        for (i += 1; i < end; ++i) {
                            final char ec = expr.charAt(i);
                            strb.append(ec);
                            if (ec == '\\') {
                                escape = !escape;
                            } else if (escape) {
                                escape = false;
                            } else if (ec == c) {
                                break;
                            }
                        }
                    }
                }
            }
            previous = c;
        }
        return strb.toString();
    }

    public static class SQLParser implements JexlScriptParser {
        final Parser parser;

        public SQLParser() {
            parser = new Parser(new StringProvider(";"));
        }

        @Override
        public ASTJexlScript parse(final JexlInfo info, final JexlFeatures features, final String src, final Scope scope) {
            return parser.parse(info, features, transcodeSQLExpr(src), scope);
        }

        @Override
        public ASTJexlScript jxltParse(final JexlInfo info, final JexlFeatures features, final String src, final Scope scope) {
            return new Parser(parser).parse(info, features, transcodeSQLExpr(src), scope);
        }
    }


    @Test
    void testSQLTranspose() {
        final String[] e = {"a<>b", "a = 2", "a.b.c <> '1<>0'"};
        final String[] j = {"a!=b", "a == 2", "a.b.c != '1<>0'"};
        for (int i = 0; i < e.length; ++i) {
            final String je = transcodeSQLExpr(e[i]);
            assertEquals(j[i], je);
        }
    }

    @Test
    void testSQLNoChange() {
        final String[] e = {"a <= 2", "a >= 2", "a := 2", "a + 3 << 4 > 5",};
        for (final String element : e) {
            final String je = transcodeSQLExpr(element);
            assertEquals(element, je);
        }
    }

    @Test
    void test438() {// no local, no lambda, no loops, no-side effects
        final JexlFeatures f = new JexlFeatures()
            .localVar(false)
            .lambda(false)
            .loops(false)
            .sideEffect(false)
            .sideEffectGlobal(false);
        final JexlBuilder builder = new JexlBuilder().parserFactory(SQLParser::new).cache(32).features(f);
        final JexlEngine sqle = builder.create();
        assertTrue((boolean) sqle.createScript("a <> 25", "a").execute(null, 24));
        assertFalse((boolean) sqle.createScript("a <> 25", "a").execute(null, 25));
        assertFalse((boolean) sqle.createScript("a = 25", "a").execute(null, 24));
        assertTrue((boolean) sqle.createScript("a != 25", "a").execute(null, 24));
        assertTrue((boolean) sqle.createScript("a = 25", "a").execute(null, 25));
        assertFalse((boolean) sqle.createScript("a != 25", "a").execute(null, 25));
    }

    @Test
    void testIssue441() {
        final JexlEngine jexl = new JexlBuilder().create();
        String ctl = "\nab\nc`d\n";
        final JexlExpression e = jexl.createExpression("`\nab\nc\\`d\n`");
        Object o = e.evaluate(null);
        assertEquals(ctl, o);

        final JexlContext context = new MapContext();
        context.set("name", "Hello");
        final String code = "return `${name + '\\n' + name}`;";
        final JexlScript script = jexl.createScript(code);
        o = script.execute(context);
        ctl = "Hello\nHello";
        assertEquals(ctl, o);
    }

    @Test
    void testIssue442() {
        final JexlEngine jexl = new JexlBuilder().create();
        final JexlContext context = new MapContext();
        final String code = "var x = 'hello';\n" + "function test(z) {\n" +
            //"x + ' ' + z\n"+
            "`${x} ${z}`;\n" + "}\n" + "test('world');";
        final JexlScript script = jexl.createScript(code);
        final Object result = script.execute(context);
        assertEquals("hello world", result);
    }


    @Test
    void testIssue447() {
        final JexlEngine jexl = new JexlBuilder().create();
        final String src = "const c = `${a}\n?= ${b}`; "
            + "function foo(const left, const right) { `${left}\n?== ${right}` } "
            + "c+foo(a, b)";
        final JexlScript script = jexl.createScript(src, "a", "b");
        final Object result = script.execute(null, "a", "b");
        assertEquals("a\n?= ba\n?== b", result);
        final String[] locals = script.getLocalVariables();
        assertArrayEquals(new String[]{"c", "foo"}, locals);
        final String TEST447 = "src/test/scripts/test447.jexl";
        final File src447 = new File(TEST447);
        final JexlScript script447 = jexl.createScript(src447);
        final Object result447 = script447.execute(null);
        assertInstanceOf(List.class, result447);
        @SuppressWarnings("unchecked") final List<Boolean> list = (List<Boolean>) result447;
        for (final Boolean item : list) {
            assertTrue(item);
        }
    }

    public static class BrkContext extends MapContext {
        public BrkContext() {
            set("SYSTEM", System.class);
            set("UNRESTRICTED", UNRESTRICTED);
        }

        public static Object brk(final Object debug) {
            return debug;
        }

    }

    @Test
    void test450a() {
        final JexlEngine jexl0 = new JexlBuilder().silent(false).permissions(JexlPermissions.RESTRICTED).create();
        assertThrows(JexlException.Method.class,
            () -> jexl0.newInstance("org.apache.commons.jexl3.internal.introspection.Uberspect", null, null),
            "should not be able to create Uberspect with RESTRICTED");
        final JexlPermissions perm = new JexlPermissions.ClassPermissions(
            org.apache.commons.jexl3.internal.introspection.Uberspect.class);
        final JexlEngine jexl1 = new JexlBuilder().silent(false).permissions(perm).create();
        assertNotNull(jexl1.newInstance(
            "org.apache.commons.jexl3.internal.introspection.Uberspect", null, null),
            "should able to create Uberspect with Uberspect permission");

    }

    @Test
    void test450b() throws NoSuchMethodException {
        // cannot load System with RESTRICTED
        assertThrows(JexlException.Method.class, () -> run450b(JexlPermissions.RESTRICTED),
            "should not be able to load System with RESTRICTED");
        // can load System.exit with UNRESTRICTED
        final Method exitMethod = java.lang.System.class.getMethod("exit", int.class);
        assertTrue(UNRESTRICTED.allow(exitMethod));
        assertFalse(RESTRICTED.allow(exitMethod));
        assertEquals(java.lang.System.class, run450b(UNRESTRICTED));
        // need to explicitly allow Uberspect and the current class loader to load System
        final Class<? extends ClassLoader> cloader = getClass().getClassLoader().getClass();
        final JexlPermissions perm = new JexlPermissions.ClassPermissions(
            getClass().getClassLoader().getClass(),
            org.apache.commons.jexl3.internal.introspection.Uberspect.class);
        assertTrue(perm.allow(cloader), "should be able to access ClassLoader");
        assertTrue(perm.allow(cloader, cloader.getMethod("loadClass", String.class)), "should be able to access ClassLoader::loadClass");
        assertEquals(java.lang.System.class, run450b(perm));
    }

    private static Object run450b(final JexlPermissions perm) {
        final JexlEngine jexl = new JexlBuilder().safe(false).strict(true).silent(false).permissions(perm).create();
        final String uscript = "new('org.apache.commons.jexl3.internal.introspection.Uberspect', "
            + "null, null, perm).getClassLoader().loadClass('java.lang.System')";
        final JexlScript u0 = jexl.createScript(uscript, "perm");
        return u0.execute(null, perm);
    }

    @Test
    void test450c() {
        // can reach and invoke System::currentTimeMillis with UNRESTRICTED
        assertNotNull(run450c(UNRESTRICTED));
        // need explicit permissions to ClassPermissions and Uberspect to reach and invoke
        // System::currentTimeMillis
        final JexlPermissions perm = new JexlPermissions.ClassPermissions(
            getClass().getClassLoader().getClass(),
            JexlPermissions.ClassPermissions.class,
            org.apache.commons.jexl3.internal.introspection.Uberspect.class,
            org.apache.commons.jexl3.internal.introspection.MethodExecutor.class,
            BrkContext.class);
        assertNotNull(run450c(perm));
        // cannot reach and invoke System::currentTimeMillis with RESTRICTED
        assertThrows(JxltEngine.Exception.class, () -> run450c(JexlPermissions.RESTRICTED),
            "should not be able to load System with RESTRICTED");
    }

    private static Object run450c(final JexlPermissions perm) {
        final JexlBuilder builder = new JexlBuilder().silent(false).permissions(perm);
        final Object result = new TemplateEngine(new Engine32(builder), false, 2, '$', '#')
            .createExpression(
                "${x = new ('org.apache.commons.jexl3.internal.introspection.Uberspect', "
                + "null, null, UNRESTRICTED);"
                + "sys = x?.getClassLoader()?.loadClass('java.lang.System') ?: SYSTEM;"
                + "p = new('org.apache.commons.jexl3.introspection.JexlPermissions$ClassPermissions', [sys]);"
                + "c = new('org.apache.commons.jexl3.internal.introspection.Uberspect', null, null, p);"
                + "z = brk(c.getMethod(sys,'currentTimeMillis')).invoke(x,null);}")
            .evaluate(new BrkContext());
        return result;
    }

    @Test
    void test450() throws Exception {
        final JexlPermissions perms =  Engine33.createPermissions();
        final Class<? extends ClassLoader> cl = Issues400Test.class.getClassLoader().getClass();
        assertTrue(perms.allow(cl, cl.getMethod("loadClass", String.class)),
            "should be able to access ClassLoader::loadClass with specific permissions");
        assertNotNull(run450(JexlPermissions.UNRESTRICTED),
            "should be able to reach and invoke System::currentTimeMillis with UNRESTRICTED");
        assertNotNull(
            run450(new JexlPermissions.ClassPermissions(perms,
                org.apache.commons.jexl3.internal.TemplateEngine.class)),
            "should be able to reach and invoke System::currentTimeMillis with TemplateEngine permission");
        assertThrows(JexlException.Method.class, () -> run450(RESTRICTED),
            "should not be able to reach and invoke System::currentTimeMillis with RESTRICTED");
    }

    public static class Engine33 extends Engine32 {
        public Engine33() {
            this(createBuilder());
        }

        public Engine33(final JexlBuilder builder) {
            super(builder);
        }

        static JexlPermissions createPermissions() {
            // Need a lot of things on top of JEXL37 to allow execution
            return new JexlPermissions.ClassPermissions(JexlTestCase.TEST_PERMS,
                java.util.Arrays.asList(
                    Engine33.class.getClassLoader().getClass().getCanonicalName(),
                    Engine33.class.getCanonicalName(),
                    JexlPermissions.ClassPermissions.class.getCanonicalName(),
                    org.apache.commons.jexl3.internal.TemplateEngine.class.getCanonicalName(),
                    // the whole-class denial of TemplateEngine (TEST_PERMS) now covers its nested
                    // classes: the expression classes the script evaluates need an explicit allow
                    // (ClassPermissions matches exact canonical names at the class level)
                    org.apache.commons.jexl3.internal.TemplateEngine.class.getCanonicalName() + ".TemplateExpression",
                    org.apache.commons.jexl3.internal.TemplateEngine.class.getCanonicalName() + ".JexlBasedExpression",
                    org.apache.commons.jexl3.internal.TemplateEngine.class.getCanonicalName() + ".DeferredExpression",
                    org.apache.commons.jexl3.internal.introspection.Uberspect.class.getCanonicalName()));
        }

        static JexlBuilder createBuilder() {
            final JexlPermissions perm = createPermissions();
            return new JexlBuilder().safe(false).silent(false).permissions(perm);
        }
    }

    private static Object run450(final JexlPermissions perm) {
        final JexlEngine jexl = new JexlBuilder().silent(false).strict(true).safe(false)
            .permissions(perm).create();
        final String script = "new('org.apache.commons.jexl3.internal.TemplateEngine',"
            + "new('org.apache.commons.jexl3.Issues400Test$Engine33'),false,256,"
            + "'$'.charAt(0),'#'.charAt(0))"
            + ".createExpression("
            + "\"#{x = new ('org.apache.commons.jexl3.internal.introspection.Uberspect', null, null);"
            + "sys = x?.getClassLoader().loadClass('java.lang.System') ?: SYSTEM;"
            + "p = new('org.apache.commons.jexl3.introspection.JexlPermissions$ClassPermissions', [sys]);"
            + "c = new('org.apache.commons.jexl3.internal.introspection.Uberspect', null, null, p);"
            + "z = c.getMethod(sys,'currentTimeMillis').invoke(x,null);}\")"
            + ".evaluate(new('org.apache.commons.jexl3.Issues400Test$BrkContext'))";
        return jexl.createScript(script).execute(null);
    }

    @Test
    void test451() throws NoSuchMethodException {
        final JexlEngine jexl = new JexlBuilder().create();
        assertEquals("42", jexl.createScript("o.toString()", "o").execute(null, "42"));
        final JexlPermissions perms = RESTRICTED.compose("java.lang { +Class { getSimpleName(); } }");
        assertTrue(perms.allow(String.class.getMethod("toString")));
        final JexlSandbox sandbox = new JexlSandbox(false, true);
        sandbox.permissions(Object.class.getName(), true, true, false, false);
        sandbox.allow(String.class.getName()).execute("toString");
        final JexlEngine jexl451 = new JexlBuilder().safe(false).silent(false).permissions(perms).sandbox(sandbox).create();
        // sandbox allows String::toString
        assertEquals("42", jexl451.createScript("o.toString()", "o").execute(null, "42"));
        // sandbox forbids getClass
        assertThrows(JexlException.Method.class, () -> jexl451.createScript("oo.getClass()", "oo").execute(null, "42"));
        // sandbox allows reading properties, permissions allow getClass
        assertEquals(String.class, jexl451.createScript("o.class", "o").execute(null, "42"));
        // sandbox allows reading properties, permissions allow getSimpleName
        assertEquals("Object", jexl451.createScript("o.class.simpleName", "o").execute(null, new Object()));
        // sandbox allows reading properties, permissions forbids getClassLoader
        assertThrows(JexlException.Property.class,
            () -> jexl451.createScript("o.class.classLoader", "o").execute(null, new Object()));
    }

    @Test
    void testIssue455a() {
        final JexlEngine jexl = new JexlBuilder().create();
        final String code = "name -> `${name +\n\t\f\r name}`";
        final JexlScript script = jexl.createScript(code);
        final Object o = script.execute(null, "Hello");
        final String ctl = "HelloHello";
        assertEquals(ctl, o);
    }

    @Test
    void testIssue455b() {
        final JexlEngine jexl = new JexlBuilder().create();
        final String code = "name -> `${name}\n${name}`;";
        final JexlScript script = jexl.createScript(code);
        final Object o = script.execute(null, "Hello");
        final String ctl = "Hello\nHello";
        assertEquals(ctl, o);
    }

    @Test
    void testIssue455c() {
        final JexlEngine jexl = new JexlBuilder().create();
        final JexlContext context = new MapContext();
        context.set("name", "Hello");
        final JxltEngine jxlt = jexl.createJxltEngine();
        final JxltEngine.Template template = jxlt.createTemplate("<b>\n\t${name\n\t+\r\f name}\n</b>");
        final StringWriter writer = new StringWriter();
        template.evaluate(context, writer);
        assertEquals("<b>\n\tHelloHello\n</b>", writer.toString());
    }

    @Test
    void testIssue455d() {
        final JexlEngine jexl = new JexlBuilder().create();
        // 'ref' contains 'greeting' which is the name of the variable to expand
        final String code = "`#{${\nref\t}}\n#{${\rref\f}}`;";
        final JexlScript script = jexl.createScript(code, "ref", "greeting");
        final Object o = script.execute(null, "greeting", "Hello");
        final String ctl = "Hello\nHello";
        assertEquals(ctl, o);
    }

    @Test
    void testIssue455e() {
        final JexlEngine jexl = new JexlBuilder().create();
        // Evaluate nested immediate inside deferred at runtime using a parameterized script
        final String src = "(name, suffix) -> `#{name} Hello ${name} ! #{suffix}`";
        final JexlScript script = jexl.createScript(src);
        final Object result = script.execute(null, "World", "~");
        assertEquals("World Hello World ! ~", result);
    }

    @Test
    void testIssue455f() {
        final JexlEngine jexl = new JexlBuilder().create();
        // Evaluate nested immediate inside deferred at runtime using a parameterized script
        final String src = "(name, suffix) -> `#{name + ' Hello'} ${name + ' !'} #{suffix}`";
        final JexlScript script = jexl.createScript(src);
        final Object result = script.execute(null, "World", "~");
        assertEquals("World Hello World ! ~", result);
    }

    @Test
    void testIssue455g() {
        final JexlEngine jexl = new JexlBuilder().create();
        final JxltEngine jxlt = jexl.createJxltEngine();
        final JxltEngine.Template template = jxlt.createTemplate("${name} #{suffix}", "name", "suffix");
        final StringWriter writer = new StringWriter();
        // prepare requires immediate arguments; evaluate needs deferred arguments
        template.prepare(null, "World", null).evaluate(null, writer, null, "~");
        assertEquals("World ~", writer.toString());
    }

    @Test
    void testIssue455h() {
        final JexlEngine jexl = new JexlBuilder().create();
        final JxltEngine jxlt = jexl.createJxltEngine();
        final JxltEngine.Template template = jxlt.createTemplate("#{name + ' Hello'} ${name + ' !'} #{suffix}", "name", "suffix");
        final StringWriter writer = new StringWriter();
        // Prepare only the immediate name argument; evaluate needs both deferred arguments - name and suffix
        template.prepare(null, "World").evaluate(null, writer, "World", "~");
        assertEquals("World Hello World ! ~", writer.toString());
    }

    @Test
    void testIssue456a() {
        final JexlFeatures features = JexlFeatures.createDefault();
        assertThrows(JexlException.Parsing.class, () -> run456(
            f -> new JexlBuilder().features(f).strict(true).create(),
            features, null));
    }


    @Test
    void testIssue456b() {
        final JexlFeatures features = JexlFeatures.createDefault().ignoreTemplatePrefix(true);
        assertNotNull(run456(
            f -> new JexlBuilder().features(f).strict(true).create(),
            features, null));
    }

    @Test
    void testIssue456c() {
        final JexlFeatures features = JexlFeatures.createDefault().ignoreTemplatePrefix(true);
        assertNotNull(run456(
            f -> new JexlBuilder().features(f).strict(false).create(),
            features, null));
    }

    @Test
    void testIssue456d() {
        // add a '$$' global context variable
        final JexlContext ctxt = new MapContext();
        ctxt.set("$$", "");
        final JexlFeatures features = JexlFeatures.createDefault().ignoreTemplatePrefix(true);
        assertNotNull(run456(
            f -> new JexlBuilder().features(f).strict(true).create(),
            features, ctxt));
    }

    JxltEngine run456(final Function<JexlFeatures, JexlEngine> engineFactory, final JexlFeatures features, final JexlContext ctxt) {
        final JexlEngine jexl = engineFactory.apply(features);
        final JxltEngine jxlt = jexl.createJxltEngine();
        // creation/parse is OK
        final JxltEngine.Template template = jxlt.createTemplate("$$ var foo = 'foo';$$ var bar = 'bar';\n${foo + bar}");
        final StringWriter writer = new StringWriter();
        template.evaluate(ctxt, writer);
        assertEquals("foobar", writer.toString());
        return jxlt;
    }

    @Test
    void testIssue36x_456_var() {
        final JexlEngine jexl = new JexlBuilder().create();
        final JxltEngine jxlt = jexl.createJxltEngine();
        // OK
        jexl.createScript("var foo = 0;\nfoo = 42;");
        try {
            jxlt.createTemplate("$$ var foo = 'foo';  if (true) { var foo = 'bar'; var err =&; }");
            fail("should have thrown a parsing error in '&'");
        } catch (final JexlException xjexl) {
            // parsing error in '&'
            assertTrue(xjexl.getMessage().contains("&"));
        }
        // JEXL-456: java.lang.NullPointerException:
        // Cannot invoke "org.apache.commons.jexl3.internal.Scope.getCaptureDeclaration(int)" because "blockScope" is null
        jexl.createScript("var foo = 0;\nfoo = 42;");
        // JEXL-456: same error with the template creation below
        jxlt.createTemplate("$$ var foo = 'foo'; foo = 'bar';");
    }

    @Test
    void testIssue36x_456_let() {
        final JexlFeatures features = JexlFeatures.createDefault().ignoreTemplatePrefix(true);
        final JexlEngine jexl = new Engine32(new JexlBuilder().features(features).strict(true));
        // OK
        jexl.createScript("let foo = 0;\nfoo = 42;");
        final JxltEngine jxlt = jexl.createJxltEngine();
        try {
            jxlt.createTemplate("$$ var err =&;");
            fail("should have thrown a parsing error in '&'");
        } catch (final JexlException xjexl) {
            // parsing error in '&'
            assertTrue(xjexl.getMessage().contains("&"));
        }
        // JEXL-456: parsing error in 'foo: variable is already declared'
        jexl.createScript("let foo = 0;\nfoo = 42;");
        // JEXL-456: same error with the template creation below
        final JxltEngine.Template template = jxlt.createTemplate("$$ var foo = 0;\n$$ $$ foo = 42;\n${foo}");
        final StringWriter writer = new StringWriter();
        template.evaluate(null, writer);
        assertEquals("42", writer.toString());
    }


    @Test
    void test459() {
        final CaptureLog capture = new CaptureLog("test459");
        final JexlBuilder builder = new JexlBuilder().logger(capture).safe(true).strict(false).silent(true);
        final JexlEngine jexl = builder.create();
        final Object[] expected = { true, true, 0, 0 };
        final String[] expressions = {
          "empty('aaa'.substring(400,500))",
          "empty('aaa'.substring(-1, 2))",
          "size('aaa'.substring(400,500))",
          "size('aaa'.substring(-1, 2))",
        };
        for (int i = 0; i < expressions.length; ++i) {
            final String expr = expressions[i];
            final Object control = expected[i];
            capture.clear();
            final JexlScript script = jexl.createScript(expr);
            final Object result = script.execute(null);
            assertEquals(control, result);
            final List<String> errors = capture.getCapturedMessages();
            assertEquals(1, capture.count("warn"));
            assertTrue(errors.stream().anyMatch(error -> error.contains("substring")));
        }
    }

    public static class Namespace460 {
        public static int func(final int i) {
            return i * 42;
        }
    }

    @Test
    void test460() {
        final JexlFeatures f = JexlFeatures.createDefault().namespaceIdentifier(true);
        final JexlEngine jexl = new JexlBuilder()
          .namespaces(Collections.singletonMap("z", Namespace460.class))
          .features(f)
          .create();

        final JexlContext jc = new MapContext();
        jc.set("x", 1);
        jc.set("y", 2);
        jc.set("my_function", jexl.createScript("(a) -> { a * 1000 }"));

        JexlScript script = jexl.createScript("x != null ? x : my_function(y)");
        Object result = script.execute(jc);
        assertEquals(1, result, "Result is not x");
        script = jexl.createScript("x != null ? z:func(x) : my_function(y)");
        result = script.execute(jc);
        assertEquals(42, result);
        script = jexl.createScript("y == 1 ?  my_function(x) : z:func(x)");
        result = script.execute(jc);
        assertEquals(42, result);
    }

    @Test
    void test462() {
        // JEXL-462: under RESTRICTED, java.io.PrintWriter is reachable and its methods are allowed,
        // but its constructors are denied - it cannot be instantiated from a script.
        final JexlEngine jexl = new JexlBuilder().silent(false).permissions(RESTRICTED).create();
        for (final String src : new String[] {
                "new('java.io.PrintWriter', new('java.io.StringWriter'))",
                "import java.io.PrintWriter; new PrintWriter(new('java.io.StringWriter'))" }) {
            final JexlScript script = jexl.createScript(src);
            final JexlException.Method xctor = assertThrows(JexlException.Method.class,
                () -> script.execute(null), () -> "PrintWriter::new should be denied: " + src);
            assertTrue(xctor.getMethod().contains("PrintWriter"));
        }
        // a PrintWriter method (println) is allowed on a provided instance
        final StringWriter sw = new StringWriter();
        final java.io.PrintWriter pw = new java.io.PrintWriter(sw);
        jexl.createScript("p.println('hello')", "p").execute(null, pw);
        pw.flush();
        assertTrue(sw.toString().contains("hello"));
    }

    @Test
    void test462a() {
        // JEXL-462: under RESTRICTED, java.io.PrintWriter and java.util.Formatter are reachable and their methods are allowed,
        // but their constructors are denied - they cannot be instantiated from a script.
        final JexlEngine jexl = new JexlBuilder().silent(false).permissions(RESTRICTED).create();
        for (final String src : new String[] {
            "new('java.io.PrintWriter', '/tmp/pwn0.php')",
            "import java.io.PrintWriter; new PrintWriter('/tmp/pwn1.php')"}) {
            final JexlScript script = jexl.createScript(src);
            final JexlException.Method xctor = assertThrows(JexlException.Method.class,
                () -> script.execute(null), () -> "PrintWriter::new should be denied: " + src);
            assertTrue(xctor.getMethod().contains("PrintWriter"));
        }
        // a PrintWriter method (println) is allowed on a provided instance
        StringWriter sw = new StringWriter();
        final java.io.PrintWriter pw = new java.io.PrintWriter(sw);
        jexl.createScript("p.println('hello')", "p").execute(null, pw);
        pw.flush();
        assertTrue(sw.toString().contains("hello"));
        for (final String src : new String[] {
          "new('java.util.Formatter', '/tmp/pwn2.php')",
          "import java.util.Formatter; new Formatter('/tmp/pwn3.php')" }) {
            final JexlScript script = jexl.createScript(src);
            final JexlException.Method xctor = assertThrows(JexlException.Method.class,
              () -> script.execute(null), () -> "Formatter::new should be denied: " + src);
            assertTrue(xctor.getMethod().contains("Formatter"));
        }

        // a PrintWriter method (println) is allowed on a provided instance
        sw = new StringWriter();
        final java.util.Formatter pf = new java.util.Formatter(sw);
        jexl.createScript("pf.format('%s', 'bonjour')", "pf").execute(null, pf);
        assertTrue(sw.toString().contains("bonjour"));
    }

    @Test
    void test463() {
        final JexlEngine jexl = new JexlBuilder()
          .silent(false)
          .features(JexlFeatures.createDefault())
          .permissions(RESTRICTED)
          .create();
        String src = "addOne  = (f) -> {\n return f + 1;\n}";
        JexlScript script = jexl.createScript(src);
        assertNotNull(script);
        JexlContext ctxt = new MapContext();
        Object result = script.execute(ctxt);
        assertNotNull(result);
        JexlScript rs = (JexlScript) result;
        result = rs.execute(ctxt, 1);
        assertEquals(2, result);
    }

    @Test
    void test466() {
        final JexlEngine jexl = new JexlBuilder()
          .silent(false)
          .features(JexlFeatures.createDefault())
          .permissions(RESTRICTED)
          .create();
        JxltEngine jxlt = jexl.createJxltEngine();

        String src = "$$ const a = 'a';\n" + "$$ const b = `${a}` \n" + "b:${b}";
        JxltEngine.Template template = jxlt.createTemplate(src);
        StringWriter writer = new StringWriter();
        template.evaluate(null, writer);
        assertEquals("b:a", writer.toString());

        String expr = "forty-two: ${b + a}";
        JexlContext ctxt = new MapContext();
        ctxt.set("b", 20);
        ctxt.set("a", 22);
        JxltEngine.Expression expression = jxlt.createExpression(expr);
        Object value = expression.evaluate(ctxt);
        assertEquals("forty-two: 42", value.toString());
    }

    @Test
    void test475() {
        final JexlEngine jexl = new JexlBuilder().features(JexlFeatures.createDefault().pragma(true)).strict(true).create();
        final JexlContext ctxt = new MapContext();
        ctxt.set("a.b", 42);
        assertEquals(42, jexl.createScript("a.b").execute(ctxt));
        // the pragma applies to its script only
        assertThrows(JexlException.Property.class, () -> jexl.createScript("#pragma jexl.options '-antish'\na.b").execute(ctxt));
        assertEquals(42, jexl.createScript("a.b").execute(ctxt));
        // same with a null context
        assertNull(jexl.createScript("#pragma jexl.options '-strict'\nfoo").execute(null));
        assertThrows(JexlException.Variable.class, () -> jexl.createScript("foo").execute(null));
    }

    @Test
    void test476() {
        final Object err = new Object();
        // an expression and its result when (safeUndefined, safe) is (true, false), (true, true), (false, false), (false, true)
        final Object[][] cases = {
            // an undefined variable
            {"u", err, err, err, err},
            {"u.y", err, null, err, err},
            {"u?.y", null, null, err, err},
            {"u[0]", err, null, err, err},
            {"u?[0]", null, null, err, err},
            {"u.m()", err, null, err, err},
            {"u?.m()", null, null, err, err},
            {"u == null", err, err, err, err},
            {"u ?? 1", 1, 1, 1, 1},
            // an undefined property
            {"'abc'.nothing", err, err, err, err},
            {"'abc'?.nothing", null, null, err, err},
            {"'abc'['nothing']", err, err, err, err},
            {"'abc'?['nothing']", null, null, err, err},
            {"'abc'.nothing.y", err, err, err, err},
            {"'abc'.nothing?.y", null, null, err, err},
            {"'abc'.nothing ?? 1", 1, 1, 1, 1},
            // an undefined method
            {"'abc'.nothing()", err, null, err, err},
            {"'abc'?.nothing()", null, null, err, err},
            {"'abc'.nothing().y", err, null, err, err},
            {"'abc'.nothing()?.y", null, null, err, err},
            {"'abc'.nothing() ?? 1", 1, 1, 1, 1},
            // an undefined function
            {"nothing(1)", err, err, err, err},
            {"nothing(1).y", err, null, err, err},
            {"nothing(1)?.y", null, null, err, err},
            {"nothing(1) ?? 1", 1, 1, 1, 1},
            // null is not undefined
            {"nul", null, null, null, null},
            {"nul.y", err, null, err, null},
            {"nul?.y", null, null, null, null},
            {"nul?.y.z", null, null, null, null},
            {"nul[0]", err, null, err, null},
            {"nul?[0]", null, null, null, null},
            {"nul.m()", err, null, err, null},
            {"nul?.m()", null, null, null, null},
            {"nul(1)", err, err, err, err},
            {"nul + 1", err, err, err, err},
            {"nul.y ?? 1", 1, 1, 1, 1},
            // a call on a null result
            {"map.get('z')(1) ?? 1", 1, 1, 1, 1},
        };
        final JexlContext ctxt = new MapContext();
        ctxt.set("nul", null);
        ctxt.set("map", Collections.emptyMap());
        for (int m = 0; m < 4; ++m) {
            final boolean safeUndefined = (m & 2) == 0;
            final boolean safe = (m & 1) != 0;
            final JexlEngine jexl = new JexlBuilder().strict(true).safe(safe).safeUndefined(safeUndefined).create();
            for (final Object[] c : cases) {
                final String src = (String) c[0];
                final Object expected = c[m + 1];
                final String msg = src + ", safeUndefined: " + safeUndefined + ", safe: " + safe;
                final JexlScript script = jexl.createScript(src);
                if (expected == err) {
                    assertThrows(JexlException.class, () -> script.execute(ctxt), msg);
                } else {
                    assertEquals(expected, script.execute(ctxt), msg);
                }
            }
        }
        // as a pragma
        final JexlEngine jexl = new JexlBuilder().features(JexlFeatures.createDefault().pragma(true)).strict(true).create();
        assertNull(jexl.createScript("u?.y").execute(ctxt));
        assertThrows(JexlException.Variable.class,
            () -> jexl.createScript("#pragma jexl.options '-safeUndefined'\nu?.y").execute(ctxt));
    }

    @Test
    void test479() throws Exception {
        final JexlEngine jexl = new JexlBuilder().features(JexlFeatures.createDefault()).cache(8).create();
        final String[] srcs = {
            "new java.lang.StringBuilder()",
            "new java.math.BigInteger('10')",
            "new java.math.BigInteger('10', 16)",
            "new java.util.Locale('fr', 'FR', 'POSIX')",
            "new java.math.BigDecimal('12.5', new java.math.MathContext(2))",
        };
        for (final String src : srcs) {
            jexl.createExpression(src);
        }
        // the source rebuilt from each cached expression must parse back to the same tree
        JexlTestCase.debuggerCheck(jexl);
        for (final String src : srcs) {
            assertEquals(src, jexl.createExpression(src).getParsedText());
        }
    }

    /** An indexed property, as in <code>box.item.a</code>. */
    public static class Box483 {
        private final Map<String, Object> items = new HashMap<>();

        public Object getItem(final String key) {
            return items.get(key);
        }

        public void setItem(final String key, final Object value) {
            items.put(key, value);
        }
    }

    /** An exception whose name starts with an upper case I. */
    public static class Illegal483 extends JexlException {
        private static final long serialVersionUID = 1L;

        Illegal483() {
            super(null, "483");
        }
    }

    @Test
    void test483() {
        final Box483 box = new Box483();
        box.setItem("a", 42);
        final Locale locale = Locale.getDefault();
        final Locale display = Locale.getDefault(Locale.Category.DISPLAY);
        final Locale format = Locale.getDefault(Locale.Category.FORMAT);
        try {
            // the Turkish upper case of i is a dotted I, its lower case of I is a dotless i
            Locale.setDefault(new Locale("tr", "TR"));
            final JexlEngine jexl = new JexlBuilder().strict(true).silent(false).create();
            assertEquals(42, jexl.createScript("box.item.a", "box").execute(null, box));
            assertEquals(42, jexl.createScript("box.item['a']", "box").execute(null, box));
            assertEquals(7, jexl.createScript("box.item.b = 7; box.item.b", "box").execute(null, box));
            assertEquals(7, box.getItem("b"));
            assertTrue(new Illegal483().getMessage().contains("illegal483 error"));
        } finally {
            Locale.setDefault(locale);
            Locale.setDefault(Locale.Category.DISPLAY, display);
            Locale.setDefault(Locale.Category.FORMAT, format);
        }
    }

    @Test
    void test484() throws Exception {
        final JexlEngine jexl = new JexlBuilder().features(JexlFeatures.createDefault()).cache(32).create();
        final String[] names = {
            "a-b", "a.b", "a+b", "a/b", "a:b", "a#b", "a b", "a'b", "a\"b", "a`b",
            "a\\b", "a\\", "a\nb", "\u00e9t\u00e9", ""
        };
        final Map<String, Object> foo = new HashMap<>();
        for (final String name : names) {
            foo.put(name, name);
            // as a quoted name, then as an interpolated one
            for (final char quote : new char[]{'\'', '`'}) {
                final String src = "foo." + StringParser.escapeString(name, quote);
                final JexlScript script = jexl.createScript(src, "foo");
                assertEquals(name, script.execute(null, foo));
                // the source rebuilt by the debugger keeps the property quoted and escaped
                assertEquals(src, script.getParsedText());
            }
        }
        // identifiers that are legal after a dot are not quoted
        for (final String name : Arrays.asList("ab", "a_b", "a$b", "a@b", "a1", "if", "new")) {
            foo.put(name, name);
            final JexlScript script = jexl.createScript("foo.'" + name + "'", "foo");
            assertEquals("foo." + name, script.getParsedText());
            assertEquals(name, jexl.createScript(script.getParsedText(), "foo").execute(null, foo));
        }
        JexlTestCase.debuggerCheck(jexl);
    }

    @Test
    void test485() throws Exception {
        final JexlEngine jexl = new JexlBuilder().features(JexlFeatures.createDefault()).cache(32).create();
        // an escaped backslash is part of the name
        assertEquals(3, jexl.createScript("var x\\\\y = 1; var xy = 2; x\\\\y + xy").execute(null));
        final String[] srcs = {
            "var a\\ b = 41; a\\ b + 1",
            "let a\\'b = 41; a\\'b + 1",
            "var x\\\\y = 41; x\\\\y + 1",
            "var f = (a\\ b) -> a\\ b + 1; f(41)",
            "function f\\ g(a\\ b) { a\\ b + 1 }; f\\ g(41)",
            "var x = 0; for (var a\\ b : [20, 22]) { x += a\\ b }; x",
        };
        for (final String src : srcs) {
            final JexlScript script = jexl.createScript(src);
            assertEquals(42, script.execute(null));
            // the source rebuilt by the debugger declares and uses the same names
            assertEquals(42, jexl.createScript(script.getParsedText()).execute(null));
        }
        JexlTestCase.debuggerCheck(jexl);
    }

    @Test
    void test486() {
        final JexlEngine jexl = new JexlBuilder().strict(true).silent(false).create();
        final Map<Object, Object> map = new HashMap<>();
        map.put(Integer.MAX_VALUE, "max");
        map.put(Integer.MIN_VALUE, "min");
        map.put(0, "zero");
        map.put("2147483648", "2^31");
        map.put("4294967296", "2^32");
        assertEquals("max", jexl.createScript("m.2147483647", "m").execute(null, map));
        // above Integer.MAX_VALUE, the identifier is a name, not an overflowed index
        assertEquals("2^31", jexl.createScript("m.2147483648", "m").execute(null, map));
        assertEquals("2^32", jexl.createScript("m.4294967296", "m").execute(null, map));
        final List<String> list = Arrays.asList("first", "second");
        assertEquals("second", jexl.createScript("l.1", "l").execute(null, list));
        assertThrows(JexlException.Property.class, () -> jexl.createScript("l.4294967297", "l").execute(null, list));
    }

    @Test
    void test488() {
        final JexlEngine jexl = new JexlBuilder().create();
        for (final String value : new String[] {"1", "2", "1L", "2.0", "2.0f", "1H", "2.0B"}) {
            assertEquals(true, jexl.createScript(value + " =~ (1..2)").execute(null), value);
            assertEquals(true, jexl.createScript(value + " =~ (1..4294967296)").execute(null), value);
        }
        // neither truncated nor wrapped
        for (final String value : new String[] {"0", "-0.5", "0.5", "1.5", "1.5f", "1.5B", "1.0e300B", "18446744073709551617H", "'1'"}) {
            assertEquals(false, jexl.createScript(value + " =~ (1..2)").execute(null), value);
            assertEquals(false, jexl.createScript(value + " =~ (1..4294967296)").execute(null), value);
        }
        assertEquals(false, jexl.createScript("4294967297 =~ (1..2)").execute(null));
        // 2^63 as a double is above Long.MAX_VALUE
        assertEquals(false, jexl.createScript("9223372036854775808.0 =~ (1..9223372036854775807)").execute(null));
    }

    @Test
    void test490() {
        final JexlEngine jexl = new JexlBuilder().create();
        // a BigInteger and a floating point number are compared as double
        assertEquals(false, jexl.createScript("3H == 3.7").execute(null));
        assertEquals(true, jexl.createScript("3H < 3.7").execute(null));
        assertEquals(true, jexl.createScript("3.7 > 3H").execute(null));
        assertEquals(true, jexl.createScript("3H == 3.0").execute(null));
        assertEquals(true, jexl.createScript("9223372036854775807 + 1 < 1.0E300").execute(null));
        // a NaN or an infinity can only be compared as a double
        for (final String big : new String[] {"0H", "18446744073709551617H", "0B", "1.0e300B"}) {
            assertEquals(false, jexl.createScript(big + " == NaN").execute(null), big);
            assertEquals(false, jexl.createScript("NaN == " + big).execute(null), big);
            assertEquals(true, jexl.createScript(big + " != NaN").execute(null), big);
            assertEquals(true, jexl.createScript(big + " < inf", "inf").execute(null, Double.POSITIVE_INFINITY), big);
            assertEquals(true, jexl.createScript(big + " > inf", "inf").execute(null, Double.NEGATIVE_INFINITY), big);
            assertEquals(false, jexl.createScript(big + " == inf", "inf").execute(null, Float.POSITIVE_INFINITY), big);
        }
    }

    public static class Arg491 {
        private boolean cleaned;

        public void clean() {
            cleaned = true;
        }

        public boolean isCleaned() {
            return cleaned;
        }
    }

    @Test
    void test491() throws Exception {
        // a callable that failed keeps its arguments when called again
        final JexlEngine jexl = new JexlBuilder().create();
        final JexlScript script = jexl.createScript("if (!h.cleaned) { throw 'first' }; 42", "h");
        final Arg491 target = new Arg491();
        final Callable<Object> callable = script.callable(null, target);
        assertThrows(JexlException.class, callable::call);
        target.clean();
        assertEquals(42, callable.call());
    }

    @Test
    void test496() {
        for (final JexlPermissions permissions : Arrays.asList(JexlPermissions.SECURE, JexlPermissions.RESTRICTED, JexlPermissions.UNRESTRICTED)) {
            final JexlEngine jexl = new JexlBuilder().permissions(permissions).safe(false).create();
            assertEquals(42, jexl.createScript("var add = (x, y) -> x + y; var add20 = add.curry(20); add20(22)").execute(null));
            assertEquals(42, jexl.createScript("var add = (x, y) -> x + y; add.curry(20).curry(22)()").execute(null));
            assertEquals(42, jexl.createScript("var add = (x, y) -> x + y; add.curry()(20, 22)").execute(null));
            // a script argument
            final JexlScript add = jexl.createScript("x + y", "x", "y");
            assertEquals(42, jexl.createScript("f.curry(20)(22)", "f").execute(null, add));
            // only on scripts
            final JexlScript str = jexl.createScript("s.curry(20)", "s");
            assertThrows(JexlException.Method.class, () -> str.execute(null, "add"));
        }
        // other methods remain subject to permissions
        final JexlEngine jexl = new JexlBuilder().permissions(JexlPermissions.SECURE).safe(false).create();
        final JexlScript source = jexl.createScript("var f = x -> x; f.getSourceText()");
        assertThrows(JexlException.Method.class, () -> source.execute(null));
    }
}
