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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.commons.jexl3.internal.Debugger;
import org.junit.jupiter.api.Test;

/**
 * Tests switch/case statement and expression.
 */
@SuppressWarnings({"AssertEqualsBetweenInconvertibleTypes"})
public class SwitchTest extends JexlTestCase {

    public SwitchTest() {
        super("SwitchTest");
    }

    /**
     * 'continue' inside a switch statement must target the enclosing loop (as in Java), not be
     * swallowed and fall through into the following cases (JEXL-security f029). 'break' by contrast
     * only breaks out of the switch, leaving the rest of the loop body to run.
     */
    @Test
    void testContinueInSwitchStatement() {
        final JexlEngine jexl = new JexlBuilder().create();
        // continue skips the remainder of the loop iteration -> the append is not reached for i == 2
        final String continueSrc =
            "var r = '';\n" +
            "for (var i : [1, 2, 3]) {\n" +
            "  switch (i) {\n" +
            "    case 2 : continue;\n" +
            "    default : {}\n" +
            "  }\n" +
            "  r += i;\n" +
            "}\n" +
            "r";
        assertEquals("13", jexl.createScript(continueSrc).execute(null));
        // break only leaves the switch -> the append still runs for every i
        final String breakSrc =
            "var r = '';\n" +
            "for (var i : [1, 2, 3]) {\n" +
            "  switch (i) {\n" +
            "    case 2 : break;\n" +
            "    default : {}\n" +
            "  }\n" +
            "  r += i;\n" +
            "}\n" +
            "r";
        assertEquals("123", jexl.createScript(breakSrc).execute(null));
    }

    @Test
    void testSwitchExpression() {
        final JexlEngine jexl = new JexlBuilder().safe(false).strict(true).create();
        final JexlScript e = jexl.createScript("var j = switch(i) { case 1 -> 2; case 2 -> 3; default -> 4; }; j", "i");
        final JexlContext jc = new MapContext();
        final Object o = e.execute(jc, 1);
        assertEquals(2, o);
    }

    @Test
    void testBrokenSwitchExpression0() {
        final JexlEngine jexl = new JexlBuilder().safe(false).strict(true).create();
        try {
            jexl.createScript("var j = switch(i) { case 1 -> return 2;  }; j", "i");
            fail("should not be able to create script with return in switch expression");
        } catch (final JexlException.Parsing xparse) {
            assertTrue(xparse.getMessage().contains("return"));
        }
        try {
            jexl.createScript("var j = switch(i) { case 1 -> break; }; j", "i");
            fail("should not be able to create script with break in switch expression");
        } catch (final JexlException.Parsing xparse) {
            assertTrue(xparse.getMessage().contains("break"));
        }
    }

    @Test
    void testSwitchStatement() {
        final JexlEngine jexl = new JexlBuilder().safe(false).strict(true).create();
        final JexlScript e = jexl.createScript("switch(i) { case 1: i += 2; case 2: i += 3; default: i += 4; }; i + 33", "i");
        final JexlContext jc = new MapContext();
        final Object o = e.execute(jc, 2);
        assertEquals(42, o);
    }

    @Test
    void test440a() {
        final JexlFeatures f = JexlFeatures.createDefault().ambiguousStatement(true);
        final JexlEngine jexl = new JexlBuilder().features(f).safe(false).strict(true).create();
        String src =
            "let y = switch (x) { case 10,11 -> 3 case 20, 21 -> 4\n" + "default -> { let z = 4; z + x } } y";
        JexlScript script = jexl.createScript(src, "x");
        assertNotNull(script);
        final String dbgStr = script.getParsedText();
        assertNotNull(dbgStr);

        Object result = script.execute(null, 10);
        assertEquals(3, result);
        result = script.execute(null, 11);
        assertEquals(3, result);
        result = script.execute(null, 20);
        assertEquals(4, result);
        result = script.execute(null, 21);
        assertEquals(4, result);
        result = script.execute(null, 38);
        assertEquals(42, result);
        src = "let y = switch (x) { case 10,11 -> break; case 20, 21 -> 4; } y";
        try {
            script = jexl.createScript(src, "x");
            fail("should not be able to create script with break in switch");
        } catch (final JexlException.Parsing xparse) {
            assertTrue(xparse.getMessage().contains("break"));
        }
        assertNotNull(script);
    }

    @Test
    void test440b() {
        final JexlEngine jexl = new JexlBuilder().safe(false).strict(true).create();
        final String src =
            "switch (x) {\n" +
                " case 10 : return 3\n;" +
                " case 20 : case 21 : return 4;\n" +
                " case 32: break; \n" +
                " default : return x + 4;\n" +
                " }\n" +
                " 169";
        final JexlScript script = jexl.createScript(src, "x");
        assertNotNull(script);
        final String dbgStr = script.getParsedText();
        assertNotNull(dbgStr);

        Object result = script.execute(null, 10);
        assertEquals(3, result);
        result = script.execute(null, 20);
        assertEquals(4, result);
        result = script.execute(null, 21);
        assertEquals(4, result);
        result = script.execute(null, 32);
        assertEquals(169, result);
        result = script.execute(null, 38);
        assertEquals(42, result);
    }

    public enum Scope440 {
        UNDEFINED, UNDECLARED, GLOBAL, LOCAL, THIS, SUPER;
    }


    @Test
    void test440p() {
        assertTrue(TEST_PERMS.allow(this.getClass()));
    }

    @Test
    void test440c() {
        final JexlEngine jexl = new JexlBuilder().loader(getClass().getClassLoader()).imports(this.getClass().getName()).create();
        final String src =
            "let s = switch (x) { case Scope440.UNDEFINED -> 'undefined'; case Scope440.THIS -> 'this'; default -> 'OTHER'; } s";
        final JexlScript script = jexl.createScript(src, "x");
        assertNotNull(script);
        final String dbgStr = script.getParsedText();
        assertNotNull(dbgStr);

        Object result = script.execute(null, Scope440.UNDEFINED);
        assertEquals("undefined", result);
        result = script.execute(null, Scope440.THIS);
        assertEquals("this", result);
        result = script.execute(null, 21);
        assertEquals("OTHER", result);
    }

    @Test
    void test440d() {
        final JexlEngine jexl = new JexlBuilder().loader(getClass().getClassLoader()).imports(this.getClass().getName()).create();
        final String src = "let s = switch (x) { case Scope440.UNDEFINED -> 'undefined'; } s";
        final JexlScript script = jexl.createScript(src, "x");
        try {
            script.execute(null, Scope440.THIS);
            fail("should not be able to execute script with switch expression with no default");
        } catch (final JexlException xjexl) {
            assertTrue(xjexl.getMessage().contains("switch"));
        }
    }

    @Test
    void test440e() {
        final JexlEngine jexl = new JexlBuilder().loader(getClass().getClassLoader()).imports(this.getClass().getName()).create();
        final String src = "function f(x) { switch (x) { case Scope440.UNDEFINED : return 'undefined'; } } f(x)";
        final JexlScript script = jexl.createScript(src, "x");
        final Object result = script.execute(null, Scope440.UNDEFINED);
        assertEquals("undefined", result);
        try {
            script.execute(null, Scope440.THIS);
            fail("should not be able to execute script with switch expression with no default");
        } catch (final JexlException xjexl) {
            assertTrue(xjexl.getMessage().contains("switch"));
        }
    }

    @Test
    void testSwitchStatement1() {
        // a one statement script
        final String src = "switch (x) {\n"
            + "  case 1: return 'one';\n"
            + "  case 2: return 'two';\n"
            + "  case 3: return 'three';\n"
            + "  default: return 'many';\n"
            + "}";
        runSwitch(src);
        final String src2 = "if (true) { " + src + " }";
        runSwitch(src2);
    }

    @Test
    void testSwitchExpression1() {
        // a one statement script that uses the expression syntax
        final String src = "switch (x) {\n"
            + "  case 1 -> 'one';\n"
            + "  case 2 -> 'two';\n"
            + "  case 3 -> 'three';\n"
            + "  default -> 'many';\n"
            + "}";
        runSwitch(src);
        final String src2 = "if (true) { " + src + " }";
        runSwitch(src2);
    }

    void runSwitch(final String src) {
        final JexlEngine jexl = new JexlBuilder().create();
        final JexlScript script = jexl.createScript(src, "x");
        Object result;
        result = script.execute(null, 1);
        assertEquals("one", result);
        result = script.execute(null, 2);
        assertEquals("two", result);
        result = script.execute(null, 3);
        assertEquals("three", result);
        result = script.execute(null, 4);
        assertEquals("many", result);
        result = script.execute(null, 42);
        assertEquals("many", result);
        final Debugger debugger = new Debugger();
        assertTrue(debugger.debug(script));
        final String dbgStr = debugger.toString();
        assertTrue(JexlTestCase.equalsIgnoreWhiteSpace(src, dbgStr));
    }

    @Test
    void testSwitchExpressionFail() {
        final List<String> err = Arrays.asList("break", "continue");
        for (final String keyword : err) {
            switchExpressionFailKeyword(keyword);
        }
    }

    private void switchExpressionFailKeyword(final String keyword) {
        // a one statement script that uses the expression syntax
        final String src = "switch (x) {\n"
            + "  case 1 -> 'one';\n"
            + "  case 2 -> " + keyword + ";\n"
            + "  default -> 'many';\n"
            + "}";
        final JexlEngine jexl = new JexlBuilder().create();
        try {
            jexl.createScript(src, "x");
            fail("should not be able to create script with " + keyword + " in switch expression");
        } catch (final JexlException.Parsing xparse) {
            assertTrue(xparse.getMessage().contains(keyword));
        }
    }

    @Test
    void testTryCatchFinally() {
        final JexlEngine jexl = new JexlBuilder().create();
        final String src = "try { return 42 } catch(const xerror){} finally { return 169 }";
        final JexlScript script = jexl.createScript(src);
        assertNotNull(script);
        final Object result = script.execute(null);
        assertEquals(169, result);
    }

    @Test
    void testSwitchNaN0() {
        // a one statement script
        final String src = "switch (x) {\n"
            + "  case NaN: return 'NotANumber';\n"
            + "  case 1: return 'one';\n"
            + "  case 2: return 'two';\n"
            + "  case 3: return 'three';\n"
            + "  default: return 'many';\n"
            + "}";
        runSwitchNaN(src);
    }

    @Test
    void testSwitchNaN1() {
        // a one statement script
        final String src = "switch (x) {\n"
            + "  case NaN -> 'NotANumber';\n"
            + "  case 1 -> 'one';\n"
            + "  case 2 -> 'two';\n"
            + "  case 3 -> 'three';\n"
            + "  default -> 'many';\n"
            + "}";
        runSwitchNaN(src);
    }

    static void runSwitchNaN(final String src) {
        final JexlEngine jexl = new JexlBuilder().create();
        final JexlScript script = jexl.createScript(src, "x");
        Object result = script.execute(null, Double.NaN);
        assertEquals("NotANumber", result);
        result = script.execute(null, 1);
        assertEquals("one", result);
        result = script.execute(null, 42);
        assertEquals("many", result);
    }

    /** The case of a number is the one that == finds, whatever the class of the number is. */
    @Test
    void testSwitchNumberClasses() {
        final JexlEngine jexl = new JexlBuilder().create();
        final Object[] ones = {
            1, 1L, (short) 1, (byte) 1, 1.0d, 1.0f, BigInteger.ONE, BigDecimal.ONE, new BigDecimal("1.00"), new AtomicInteger(1), new AtomicLong(1)
        };
        final String[] literals = {"1", "1L", "1H", "1B", "1.0", "1.0f"};
        for (final String literal : literals) {
            final JexlScript equals = jexl.createScript("x == " + literal, "x");
            final JexlScript expression = jexl.createScript("switch (x) { case 0 -> 'zero'; case " + literal + " -> 'one'; default -> 'many'; }", "x");
            final JexlScript statement = jexl.createScript(
                "switch (x) { case 0: return 'zero'; case " + literal + ": return 'one'; default: return 'many'; }", "x");
            for (final Object one : ones) {
                final String msg = one.getClass().getSimpleName() + " " + one + ", case " + literal;
                assertEquals(true, equals.execute(null, one), msg);
                assertEquals("one", expression.execute(null, one), msg);
                assertEquals("one", statement.execute(null, one), msg);
            }
            assertEquals("many", expression.execute(null, 2L));
            assertEquals("many", expression.execute(null, 1.5d));
            assertEquals("many", expression.execute(null, "1"));
        }
    }

    @Test
    void testSwitchNumberValues() {
        final JexlEngine jexl = new JexlBuilder().create();
        final JexlScript script = jexl.createScript(
            "switch (x) { case 1.5 -> 'real'; case 9223372036854775807L -> 'max'; "
            + "case 9223372036854775808H -> 'more'; case -3 -> 'minus'; default -> 'other'; }", "x");
        assertEquals("real", script.execute(null, 1.5f));
        assertEquals("real", script.execute(null, new BigDecimal("1.5")));
        assertEquals("max", script.execute(null, BigInteger.valueOf(Long.MAX_VALUE)));
        assertEquals("max", script.execute(null, new AtomicLong(Long.MAX_VALUE)));
        assertEquals("more", script.execute(null, new BigDecimal("9223372036854775808")));
        assertEquals("minus", script.execute(null, -3L));
        assertEquals("other", script.execute(null, Double.POSITIVE_INFINITY));
        assertEquals("other", script.execute(null, Float.NaN));
        // the remainder of a long is a long
        assertEquals("odd", jexl.createScript("switch (id % 2) { case 1 -> 'odd'; case 0 -> 'even'; }", "id").execute(null, 7L));
    }

    @Test
    void testSwitchCharacter() {
        final JexlEngine jexl = new JexlBuilder().create();
        final JexlScript script = jexl.createScript("switch (s.charAt(0)) { case 'a' -> 1; case 'b' -> 2; default -> 0; }", "s");
        assertEquals(2, script.execute(null, "bcd"));
        assertEquals(0, script.execute(null, "xyz"));
    }

}
