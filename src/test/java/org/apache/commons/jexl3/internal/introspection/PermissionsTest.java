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
package org.apache.commons.jexl3.internal.introspection;

import static org.apache.commons.jexl3.introspection.JexlPermissions.RESTRICTED;
import static org.apache.commons.jexl3.introspection.JexlPermissions.UNRESTRICTED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.FileWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.commons.jexl3.CaptureLog;
import org.apache.commons.jexl3.JexlArithmetic;
import org.apache.commons.jexl3.JexlBuilder;
import org.apache.commons.jexl3.JexlConfigLoader;
import org.apache.commons.jexl3.JexlContext;
import org.apache.commons.jexl3.JexlEngine;
import org.apache.commons.jexl3.JexlException;
import org.apache.commons.jexl3.JexlScript;
import org.apache.commons.jexl3.JexlTestCase;
import org.apache.commons.jexl3.JxltEngine;
import org.apache.commons.jexl3.MapContext;
import org.apache.commons.jexl3.annotations.NoJexl;
import org.apache.commons.jexl3.internal.Engine32;
import org.apache.commons.jexl3.internal.TemplateEngine;
import org.apache.commons.jexl3.internal.introspection.nojexlpackage.Invisible;
import org.apache.commons.jexl3.introspection.JexlPermissions;
import org.apache.commons.jexl3.introspection.JexlSandbox;
import org.apache.commons.jexl3.introspection.JexlUberspect;
import org.example.Pair;
import org.junit.jupiter.api.Test;

/**
 * Checks the CacheMap.MethodKey implementation
 */
@SuppressWarnings({"unused","empty"})
class PermissionsTest {

    public static class A {
        public int i;
        public A() {}
        public int method() { return 0; }
    }

    public static class A0 extends A implements InterNoJexl0 {
        /*@NoJexl*/ public int i0;
        /*@NoJexl*/ public A0() {}
        @Override public int method() { return 1; }
    }

    public static class A1 extends A implements InterNoJexl1 {
        private int i1;
        /*@NoJexl*/ public A1() {}
        @Override public int method() { return 2; }
    }

    //@NoJexl
    public static class A2 extends A  {
        public A2() {}
        @Override public int method() { return 3; }
    }

    protected static class A3 {
        protected int i3;
        protected A3() {}
        int method() { return 4; }
    }

    public static class A5 implements InterNoJexl5 {
        public A5() {}
        @Override public int method() { return 0; }
    }

    protected static class Foo2 {
        protected String protectedMethod() {
            return "foo2";
        }
        public String publicMethod() {
            return "foo2";
        }
    }

    public static class Foo3 extends Foo2 {
        @Override public String protectedMethod() {
            return "foo3";
        }
        @Override public String publicMethod() {
            return "foo3";
        }
    }

    public static class I33Arithmetic extends JexlArithmetic {
        public I33Arithmetic(final boolean astrict) {
            super(astrict);
        }

        /**
         * Same name signature as default private method.
         * @param s The string
         * @return A double, NaN if fail
         */
        public double parseDouble(final String s) {
            try {
                return Double.parseDouble(s);
            } catch (final NumberFormatException nfe) {
                return Double.NaN;
            }
        }
    }

    //@NoJexl
    public interface InterNoJexl0 {
        int method();
    }

    public interface InterNoJexl1 {
        //@NoJexl
        int method();
    }

    //@NoJexl
    public interface InterNoJexl5 {
        int method();
    }

    public static class Outer {
        public static class Inner {
            public void callMeNot() {}
        }
    }

    static Method getMethod(final Class<?> clazz, final String method) {
        return Arrays.stream(clazz.getMethods()).filter(mth->mth.getName().equals(method)).findFirst().get();
    }

    JexlPermissions permissions0() {
        final String src = " org.apache.commons.jexl3.internal.introspection { PermissionsTest { " +
                "InterNoJexl0 { } " +
                "InterNoJexl1 { method(); } " +
                "A0 { A0(); i0; } " +
                "A1 { A1(); } " +
                "A2 { } " +
                "InterNoJexl5 { } " +
                "} }";
        return JexlPermissions.parse(src);
    }

    private void runTestPermissions(final JexlPermissions p) throws Exception {
        assertFalse(p.allow((Field) null));
        assertFalse(p.allow((Package) null));
        assertFalse(p.allow((Method) null));
        assertFalse(p.allow((Constructor<?>) null));
        assertFalse(p.allow((Class<?>) null));

        assertFalse(p.allow(A2.class));
        assertTrue(p.allow(A3.class));
        assertTrue(p.allow(A5.class));

        final Method mA = A.class.getMethod("method");
        assertNotNull(mA);
        final Method mA0 = A0.class.getMethod("method");
        assertNotNull(mA0);
        final Method mA1 = A1.class.getMethod("method");
        assertNotNull(mA1);
        final Method mA2 = A2.class.getMethod("method");
        assertNotNull(mA2);
        final Method mA3 = A2.class.getDeclaredMethod("method");
        assertNotNull(mA3);

        assertTrue(p.allow(mA));
        assertFalse(p.allow(mA0));
        assertFalse(p.allow(mA1));
        assertFalse(p.allow(mA2));
        assertFalse(p.allow(mA3));

        final Field fA = A.class.getField("i");
        assertNotNull(fA);
        assertTrue(p.allow(fA));

        final Field fA0 = A0.class.getField("i0");
        assertNotNull(fA0);
        assertFalse(p.allow(fA0));
        assertFalse(p.allow(A0.class, fA0));
        final Field fA1 = A1.class.getDeclaredField("i1");
        assertNotNull(fA1);
        assertFalse(p.allow(fA0));

        final Constructor<?> cA = A.class.getConstructor();
        assertNotNull(cA);
        assertTrue(p.allow(cA));

        final Constructor<?> cA0 = A0.class.getConstructor();
        assertNotNull(cA0);
        assertFalse(p.allow(cA0));

        final Constructor<?> cA3 = A3.class.getDeclaredConstructor();
        assertNotNull(cA3);
        assertFalse(p.allow(cA3));
    }

    @Test
    void testGetPackageName() {
        final String PKG = "org.apache.commons.jexl3.internal.introspection";
        String pkg = ClassTool.getPackageName(Outer.class);
        assertEquals(PKG, pkg);
        pkg = ClassTool.getPackageName(Outer.Inner.class);
        assertEquals(PKG, pkg);
        final Outer[] oo = {};
        pkg = ClassTool.getPackageName(oo.getClass());
        assertEquals(PKG, pkg);
        final Outer.Inner[] ii = {};
        pkg = ClassTool.getPackageName(ii.getClass());
        assertEquals(PKG, pkg);
        pkg = ClassTool.getPackageName(Process.class);
        assertEquals("java.lang", pkg);
        pkg = ClassTool.getPackageName(Integer.TYPE);
        assertEquals("java.lang", pkg);
    }

    @Test
    void testParsePermissions0a() {
        final String src = "java.lang { Runtime { exit(); exec(); } }\njava.net { URL {} }";
        final Permissions p = (Permissions) JexlPermissions.parse(src);
        final Map<String, Permissions.NoJexlPackage> nojexlmap = p.getPackages();
        assertNotNull(nojexlmap);
        final Permissions.NoJexlPackage njp = nojexlmap.get("java.lang");
        assertNotNull(njp);
        final Method exit = getMethod(java.lang.Runtime.class,"exit");
        assertNotNull(exit);
        assertFalse(p.allow(exit));
        final Method exec = getMethod(java.lang.Runtime.class,"exec");
        assertNotNull(exec);
        assertFalse(p.allow(exec));
        final Method avp = getMethod(java.lang.Runtime.class,"availableProcessors");
        assertNotNull(avp);
        assertTrue(p.allow(avp));
        final JexlUberspect uber = new Uberspect(null, null, p);
        assertNull(uber.getClassByName("java.net.URL"));
    }

    @Test
    void testParsePermissions0b() {
        final String src = "java.lang { -Runtime { exit(); } }";
        final Permissions p = (Permissions) JexlPermissions.parse(src);
        final Method exit = getMethod(java.lang.Runtime.class,"exit");
        assertNotNull(exit);
        assertFalse(p.allow(exit));
    }

    @Test
    void testParsePermissions0a2() {
        // Deny-list package with partial class denial: Runtime is accessible, only exit()/exec() denied
        final String src = "java.lang.*\njava.lang { Runtime { exit(); exec(); } }";
        final Permissions p = (Permissions) JexlPermissions.parse(src);
        assertTrue(p.allow(Runtime.class));
        assertFalse(p.allow(getMethod(Runtime.class, "exit")));
        assertTrue(p.allow(getMethod(Runtime.class, "availableProcessors")));
    }

    @Test
    void testParsePermissions0b2() {
        // Positive package: all classes allowed, but deny specific methods on Runtime
        final String src = "java.lang +{ -Runtime { exit(); } }";
        final Permissions p = (Permissions) JexlPermissions.parse(src);
        assertTrue(p.allow(Runtime.class));
        final Method exit = getMethod(Runtime.class, "exit");
        assertNotNull(exit);
        assertFalse(p.allow(exit));
        final Method avp = getMethod(Runtime.class, "availableProcessors");
        assertNotNull(avp);
        assertTrue(p.allow(avp));
        assertTrue(p.allow(String.class));
    }

    @Test
    void testFormatterCtorDenied() throws Exception {
        // positive package java.util, Formatter class accessible, only the constructor denied
        final Constructor<?> ctor = java.util.Formatter.class.getConstructor();
        assertNotNull(ctor);
        assertFalse(RESTRICTED.allow(ctor));
        final Method format = getMethod(java.util.Formatter.class, "format");
        assertNotNull(format);
        assertTrue(RESTRICTED.allow(format));
        assertTrue(RESTRICTED.allow(java.util.Formatter.class));
    }

    @Test
    void testPrintWriterCtorDenied() {
        // negative package java.io, PrintWriter added as a positive class, only the constructor denied
        for (final Constructor<?> ctor : java.io.PrintWriter.class.getDeclaredConstructors()) {
            assertFalse(RESTRICTED.allow(ctor), () -> "should deny " + ctor);
        }
        final Method println = getMethod(java.io.PrintWriter.class, "println");
        assertNotNull(println);
        assertTrue(RESTRICTED.allow(println));
        assertTrue(RESTRICTED.allow(java.io.PrintWriter.class));
        // unlisted java.io class stays denied
        assertFalse(RESTRICTED.allow(java.io.File.class));
    }

    @Test
    void testForeignTypeRequiresExplicitAllow() {
        // a foreign class must NOT be reachable just because a super-type is allowed (no reach-through):
        // com.google.gson.internal.LinkedTreeMap extends java.util.AbstractMap but its own package is undeclared
        assertFalse(RESTRICTED.allow(com.google.gson.internal.LinkedTreeMap.class));
        // it becomes accessible only once its own package is explicitly allowed
        final JexlPermissions allowed = RESTRICTED.compose("com.google.gson.internal +{}");
        assertTrue(allowed.allow(com.google.gson.internal.LinkedTreeMap.class));
        // a class in an undeclared sub-package of a declared package stays denied
        assertFalse(RESTRICTED.allow(java.lang.annotation.ElementType.class));
    }

    @Test
    void testPositivePackageNoSubPackageWildcard() {
        // a positive package (java.util +{}) must not implicitly allow its sub-packages
        assertFalse(RESTRICTED.allow(java.util.zip.ZipEntry.class));
    }

    @Test
    void testSecureMinimum() throws Exception {
        final JexlPermissions secure = JexlPermissions.SECURE;
        // allowed: safe java.lang value types, java.math, java.util collections + their methods
        assertTrue(secure.allow(String.class));
        assertTrue(secure.allow(Integer.class));
        assertTrue(secure.allow(java.util.ArrayList.class));
        assertTrue(secure.allow(java.util.HashMap.class));
        assertTrue(secure.allow(java.math.BigInteger.class));
        assertTrue(secure.allow(getMethod(Integer.class, "intValue")));
        assertTrue(secure.allow(getMethod(java.math.BigInteger.class, "bitLength")));
        // Object: equals/hashCode/toString allowed, getClass denied
        assertTrue(secure.allow(getMethod(Object.class, "toString")));
        assertFalse(secure.allow(getMethod(Object.class, "getClass")));
        // denied: dangerous java.lang, java.io, sub-packages, other base packages
        assertFalse(secure.allow(System.class));
        assertFalse(secure.allow(Runtime.class));
        assertFalse(secure.allow(java.lang.Class.class));
        assertFalse(secure.allow(java.io.File.class));
        assertFalse(secure.allow(java.util.zip.ZipEntry.class));
        assertFalse(secure.allow(java.time.LocalDate.class));
    }

    @Test
    void testNoneDeniesEverything() throws Exception {
        final JexlPermissions none = JexlPermissions.NONE;
        assertFalse(none.allow(String.class));
        assertFalse(none.allow(Integer.class));
        assertFalse(none.allow(Object.class));
        assertFalse(none.allow(java.util.ArrayList.class));
        assertFalse(none.allow(getMethod(String.class, "length")));
        for (final java.lang.reflect.Constructor<?> ctor : String.class.getConstructors()) {
            assertFalse(none.allow(ctor));
        }
    }

    @Test
    void testCreateFromScratch() throws Exception {
        // create() with no rules denies everything
        assertFalse(JexlPermissions.create().allow(String.class));
        // a positive rule grants exactly that class, nothing else
        final JexlPermissions onlyString = JexlPermissions.create("java.lang { +String{} }");
        assertTrue(onlyString.allow(String.class));
        assertTrue(onlyString.allow(getMethod(String.class, "length")));
        assertFalse(onlyString.allow(Integer.class));
        assertFalse(onlyString.allow(java.util.ArrayList.class));
        // composing onto NONE behaves the same as create
        final JexlPermissions onlyUtil = JexlPermissions.NONE.compose("java.util.*");
        assertTrue(onlyUtil.allow(java.util.ArrayList.class));
        assertFalse(onlyUtil.allow(String.class));
    }

    @Test
    void testRestrictedNoFileMethods() throws Exception {
        final JexlPermissions r = RESTRICTED;
        // file / loader members are denied while the classes stay visible
        assertFalse(r.allow(getMethod(java.util.Properties.class, "load")));
        assertFalse(r.allow(getMethod(java.util.Properties.class, "store")));
        assertFalse(r.allow(getMethod(java.util.Properties.class, "loadFromXML")));
        assertFalse(r.allow(getMethod(java.util.ResourceBundle.class, "getBundle")));
        assertFalse(r.allow(getMethod(java.util.ServiceLoader.class, "load")));
        for (final java.lang.reflect.Constructor<?> ctor : java.util.Scanner.class.getConstructors()) {
            assertFalse(r.allow(ctor), () -> "Scanner ctor must be denied: " + ctor);
        }
        // classes remain visible and their benign members allowed (no over-restriction)
        assertTrue(r.allow(java.util.Properties.class));
        assertTrue(r.allow(java.util.Scanner.class));
        assertTrue(r.allow(java.util.ResourceBundle.class));
        assertTrue(r.allow(getMethod(java.util.Properties.class, "getProperty")));
        assertTrue(r.allow(getMethod(java.util.ResourceBundle.class, "getString")));
        // system-property readers denied; the classes and their other methods stay usable
        assertFalse(r.allow(getMethod(Integer.class, "getInteger")));
        assertFalse(r.allow(getMethod(Long.class, "getLong")));
        assertFalse(r.allow(getMethod(Boolean.class, "getBoolean")));
        assertTrue(r.allow(Integer.class));
        assertTrue(r.allow(getMethod(Integer.class, "intValue")));
    }

    @Test
    void testSecureNoFileNoEnv() throws Exception {
        final JexlPermissions secure = JexlPermissions.SECURE;
        // file / loader / thread bearing java.util classes are denied
        assertFalse(secure.allow(java.util.Formatter.class));
        assertFalse(secure.allow(java.util.Scanner.class));
        assertFalse(secure.allow(java.util.ServiceLoader.class));
        assertFalse(secure.allow(java.util.ResourceBundle.class));
        assertFalse(secure.allow(java.util.Properties.class));
        assertFalse(secure.allow(java.util.Timer.class));
        // no java.util.Formatter constructor may be reached (no file can be opened for writing)
        for (final java.lang.reflect.Constructor<?> ctor : java.util.Formatter.class.getConstructors()) {
            assertFalse(secure.allow(ctor), () -> "Formatter ctor must be denied: " + ctor);
        }
        // getClass()/wait()/notify() are denied even on a positively-allowed concrete type (bypass fix)
        assertFalse(secure.allow(String.class, getMethod(Object.class, "getClass")));
        assertFalse(secure.allow(Integer.class, getMethod(Object.class, "getClass")));
        assertFalse(secure.allow(String.class, getMethod(Object.class, "notify")));
        // system-property readers stay denied
        assertFalse(secure.allow(getMethod(Integer.class, "getInteger")));
        assertFalse(secure.allow(getMethod(Long.class, "getLong")));
        assertFalse(secure.allow(getMethod(Boolean.class, "getBoolean")));
        // no regression: collection literals + their entry iteration still work under SECURE
        assertTrue(secure.allow(java.util.LinkedHashMap.class));
        assertTrue(secure.allow(java.util.HashSet.class));
        assertTrue(secure.allow(java.util.LinkedHashSet.class));
        final java.util.Map<String, String> m = new java.util.HashMap<>();
        m.put("a", "b");
        final java.util.Map.Entry<String, String> e = m.entrySet().iterator().next();
        assertTrue(secure.allow(e.getClass()), () -> "map entry concrete class must be reachable: " + e.getClass());
        assertTrue(secure.allow(e.getClass(), getMethod(e.getClass(), "getKey")));
    }

    @Test
    void testRangeIteratesUnderRestrictedAndSecure() {
        // ranges are a language primitive and must iterate even under the tightest permissions
        for (final JexlPermissions p : new JexlPermissions[] { RESTRICTED, JexlPermissions.SECURE }) {
            final JexlEngine jexl = new JexlBuilder().permissions(p).create();
            final Object r = jexl.createScript("var s = 0; for (var i : 1..3) { s += i; } s").execute(null);
            assertEquals(6, ((Number) r).intValue(), () -> "range should iterate under " + p);
        }
    }

    @Test
    void testParsePermissions0c() {
        final String src = "java.lang { +Runtime { availableProcessorCount(); } }";
        final Permissions p = (Permissions) JexlPermissions.parse(src);
        final Method exit = getMethod(java.lang.Runtime.class,"exit");
        assertNotNull(exit);
        assertFalse(p.allow(exit));
    }

    @Test
    void testParsePermissions0d() throws Exception {
        final String src = "java.lang { +System { currentTimeMillis(); } }";
        final JexlPermissions p = RESTRICTED.compose(src);
        final Field in = System.class.getField("in");
        assertNotNull(in);
        assertFalse(p.allow(in));
        final Method ctm = getMethod(java.lang.System.class,"currentTimeMillis");
        assertNotNull(ctm);
        assertTrue(p.allow(ctm));
    }

    @Test
    void testParsePermissions0e() throws Exception {
        final String src = "java.lang { +System { in; } }";
        final JexlPermissions p = RESTRICTED.compose(src);
        final Field in = System.class.getField("in");
        assertNotNull(in);
        assertTrue(p.allow(in));
        final Method ctm = getMethod(java.lang.System.class,"currentTimeMillis");
        assertNotNull(ctm);
        assertFalse(p.allow(ctm));
    }

    @Test
    void testParsePermissions0f() {
        final String src = "java.lang { +Class { getName(); getSimpleName(); } }";
        final JexlPermissions p = RESTRICTED.compose(src);
        final Method getName = getMethod(java.lang.Class.class,"getName");
        assertNotNull(getName);
        assertTrue(p.allow(getName));
        assertFalse(RESTRICTED.allow(getName));
        final Method getSimpleName = getMethod(java.lang.Class.class,"getSimpleName");
        assertNotNull(getSimpleName);
        assertTrue(p.allow(getSimpleName));
        assertFalse(RESTRICTED.allow(getSimpleName));

        final Method getMethod = getMethod(java.lang.Class.class,"getMethod");
        assertNotNull(getMethod);
        assertFalse(p.allow(getMethod));

        final Method exit = getMethod(java.lang.Runtime.class,"exit");
        assertNotNull(exit);
        assertFalse(p.allow(exit));
    }

    @Test
    void testParsePermissions0g() {
        final String src = "java.lang { +Class {  } }";
        final JexlPermissions p = RESTRICTED.compose(src);
        final Method getName = getMethod(java.lang.Class.class,"getName");
        assertNotNull(getName);
        assertTrue(p.allow(getName));
        final Method getMethod = getMethod(java.lang.Class.class,"getMethod");
        assertNotNull(getMethod);
        assertTrue(p.allow(getMethod));

        final Method exit = getMethod(java.lang.Runtime.class,"exit");
        assertNotNull(exit);
        assertFalse(p.allow(exit));
    }

    @Test
    void testParsePermissions1() {
        final String[] src = {
            "java.lang.*",
            "java.math.*",
            "java.text.*",
            "java.util.*",
            "java.lang { Runtime {} }",
            "java.rmi {}",
            "java.io { File {} }",
            "java.nio { Path {} }" ,
            "org.apache.commons.jexl3.internal.introspection { " +
                "PermissionsTest { #level 0\n" +
                    " Outer { #level 1\n" +
                        " Inner { #level 2\n" +
                            " callMeNot();" +
                        " }" +
                    " }" +
                " }" +
            " }"};
        final Permissions p = (Permissions) JexlPermissions.parse(src);
        final Map<String, Permissions.NoJexlPackage> nojexlmap = p.getPackages();
        assertNotNull(nojexlmap);
        final Set<String> wildcards = p.getWildcards();
        assertEquals(4, wildcards.size());

        final JexlEngine jexl = new JexlBuilder().permissions(p).safe(false).lexical(true).create();
        final Class<?> longz = Long.TYPE;
        assertTrue(p.allow(longz));
        final Method exit = getMethod(java.lang.Runtime.class,"exit");
        assertNotNull(exit);
        assertFalse(p.allow(exit));
        final Method exec = getMethod(java.lang.Runtime.class,"getRuntime");
        assertNotNull(exec);
        assertFalse(p.allow(exec));
        final Method callMeNot = getMethod(Outer.Inner.class, "callMeNot");
        assertNotNull(callMeNot);
        assertFalse(p.allow(callMeNot));
        final JexlScript script = jexl.createScript("o.callMeNot()", "o");
        assertEquals("callMeNot", assertThrows(JexlException.Method.class, () -> script.execute(null, new Outer.Inner())).getMethod());
        final Method uncallable = getMethod(Invisible.class, "uncallable");
        assertFalse(p.allow(uncallable));
        final Package ip = Invisible.class.getPackage();
        assertFalse(p.allow(ip));
        final JexlScript script2 = jexl.createScript("o.uncallable()", "o");
        assertEquals("uncallable", assertThrows(JexlException.Method.class, () -> script2.execute(null, new Invisible())).getMethod());
    }

    @Test
    void testParsePermissionsFailures() {
        // @formatter:off
        final String[] srcs = {
                "java.lang.*.*",
                "java.math.*.",
                "java.text.*;",
                "java.lang {{ Runtime {} }",
                "java.rmi {}}",
                "java.io { Text File {} }",
                "java.io { File { m.x } }",
                // f008: mixing +/- signs on a single element is ambiguous and rejected
                "java.io { File { + -m(); } }",
                "java.io { File { - +f; } }"
        };
        // @formatter:on
        for (final String src : srcs) {
            assertThrows(IllegalStateException.class, () -> JexlPermissions.parse(src));
        }
    }

    @Test
    void testInnerClassDenySign() {
        // f008: a '-' sign on an inner class must deny it, even inside an allowing (+) outer class;
        // previously the inner-class sign was discarded and the outer polarity leaked in
        final String pkg = "org.apache.commons.jexl3.internal.introspection";
        final String src = pkg + " { PermissionsTest { +Outer { -Inner {} } } }";
        final Permissions p = (Permissions) JexlPermissions.parse(src);
        final Method callMeNot = getMethod(Outer.Inner.class, "callMeNot");
        assertFalse(p.allow(callMeNot), "-Inner must be denied");
    }

    @Test
    void testPositiveMemberDoesNotLeakToInnerClass() {
        // f008: a '+' before a member must not flip the enclosing class polarity and leak into a
        // following inner class; Inner inherits Outer's deny polarity and stays denied
        final String pkg = "org.apache.commons.jexl3.internal.introspection";
        final String src = pkg + " { PermissionsTest { Outer { +hashCode(); Inner {} } } }";
        final Permissions p = (Permissions) JexlPermissions.parse(src);
        final Method callMeNot = getMethod(Outer.Inner.class, "callMeNot");
        assertFalse(p.allow(callMeNot), "Inner must stay denied despite a preceding +member");
    }

    @Test
    void testEngineCompilerDeniedUnderRestricted() {
        // f009/f036: a live engine reachable from a script must not act as a second-stage compiler
        assertFalse(RESTRICTED.allow(getMethod(JexlEngine.class, "createScript")));
        assertFalse(RESTRICTED.allow(getMethod(JexlEngine.class, "createExpression")));
        assertFalse(RESTRICTED.allow(getMethod(JexlEngine.class, "createJxltEngine")));
        assertFalse(RESTRICTED.allow(getMethod(JexlEngine.class, "getThreadEngine")));

        final JexlEngine jexl = new JexlBuilder().permissions(RESTRICTED).safe(false).strict(true).create();
        final JexlContext ctxt = new MapContext();
        ctxt.set("e", jexl);
        final JexlScript script = jexl.createScript("e.createScript('1 + 1')");
        assertThrows(JexlException.Method.class, () -> script.execute(ctxt));
    }

    @Test
    void testPermissions0() throws Exception {
        runTestPermissions(permissions0());
    }

    @Test
    void testPermissions1() throws Exception {
        runTestPermissions(new JexlPermissions.Delegate(permissions0()) {
            @Override public String toString() {
                return "delegate:" + base.toString();
            }
        });
    }

    /** Permissions that deny calling length(). */
    public static class NoLength501 extends JexlPermissions.Delegate {
        NoLength501(final JexlPermissions permissions) {
            super(permissions);
        }

        @Override
        public boolean allow(final Class<?> clazz, final Method method) {
            return !"length".equals(method.getName()) && super.allow(clazz, method);
        }

        @Override
        public JexlPermissions compose(final String... src) {
            return new NoLength501(base.compose(src));
        }
    }

    @Test
    void testDelegateCompose501() throws Exception {
        final Method length = String.class.getMethod("length");
        final Method trim = String.class.getMethod("trim");
        // refinements are preserved
        final JexlPermissions permissions = new NoLength501(JexlPermissions.SECURE).compose("java.time +{}");
        assertFalse(permissions.allow(String.class, length));
        assertTrue(permissions.allow(String.class, trim));
        assertTrue(permissions.allow(java.time.LocalDate.class));
        // compose must be overridden
        for (final JexlPermissions delegate : Arrays.asList(
            new JexlPermissions.Delegate(JexlPermissions.SECURE) { },
            new JexlPermissions.LoggingPermissions(JexlPermissions.SECURE) { })) {
            assertTrue(delegate.allow(String.class, length));
            final UnsupportedOperationException xuns =
                assertThrows(UnsupportedOperationException.class, () -> delegate.compose("java.time +{}"));
            assertTrue(xuns.getMessage().contains(delegate.getClass().getName()));
        }
    }

    @Test
    void testPermissions2() throws Exception {
        runTestPermissions(new JexlPermissions.ClassPermissions(permissions0(), Collections.emptySet()));
    }

    @Test void testPrivateOverload1() {
        final String src = "parseDouble(\"PHM1\".substring(3)).intValue()";
        final JexlArithmetic jexla = new I33Arithmetic(true);
        final JexlEngine jexl = new JexlBuilder().safe(false).arithmetic(jexla).create();
        final JexlScript script = jexl.createScript(src);
        assertNotNull(script);
        final Object result = script.execute(null);
        assertEquals(1, result);
    }

    @Test void testProtectedOverride0() {
        JexlScript script;
        Object r;
        final Foo2 foo3 = new Foo3();
        final JexlEngine jexl = new JexlBuilder().safe(false).create();
        // call public override of protected, nok
        final Foo2 foo2 = new Foo2();
        script = jexl.createScript("x.protectedMethod()", "x");
        assertThrows(JexlException.class, () -> script.execute(null, foo2), "protectedMethod() is not public through superclass Foo2");
        // call public override, ok
        r = script.execute(null, foo3);
        assertEquals("foo3",r);
    }

    @Test void testProtectedOverride1() {
        final List<String> a = new LinkedList<>();
        a.add("aaa");
        a.add("bbb");

        final String src = "a.clone()";
        final JexlEngine jexl = new JexlBuilder().safe(true).create();
        final JexlScript script = jexl.createScript(src);
        final JexlContext context = new MapContext();
        context.set("a", a);
        final Object result = script.execute(context, a);
        assertNotNull(result);
    }

    @Test
    void testSecurePermissions() {
        assertNotNull(JexlTestCase.TEST_PERMS);
        final List<Class<?>> acs = Arrays.asList(
            java.lang.Runtime.class,
            java.math.BigDecimal.class,
            java.text.SimpleDateFormat.class,
            java.util.Map.class);
        for(final Class<?> ac: acs) {
            final Package p = ac.getPackage();
            assertNotNull(p, ac::getName);
            assertTrue(JexlTestCase.TEST_PERMS.allow(p), ac::getName);
        }
        final List<Class<?>> nacs = Arrays.asList(
                java.lang.annotation.ElementType.class,
                java.lang.instrument.ClassDefinition.class,
                java.lang.invoke.CallSite.class,
                java.lang.management.BufferPoolMXBean.class,
                java.lang.ref.SoftReference.class,
                java.lang.reflect.Method.class);
        for(final Class<?> nac : nacs) {
            assertFalse(JexlTestCase.TEST_PERMS.allow(nac), nac::getName);
            final Package p = nac.getPackage();
            assertNotNull(p, nac::getName);
            assertFalse(JexlTestCase.TEST_PERMS.allow(p), nac::getName);
        }
    }

    @Test
    void testWildCardPackages() {
        Set<String> wildcards;
        boolean found;
        wildcards = Collections.singleton("com.apache.*");
        found = Permissions.wildcardAllow(wildcards, "com.apache.commons.jexl3");
        assertTrue(found);
        found = Permissions.wildcardAllow(wildcards, "com.google.spexl");
        assertFalse(found);
    }

    public static class Scheme {
        public Pair cons(final Object first, final Object second) {
            return new Pair(first, second);
        }
    }

    @Test
    void testPair0() throws Exception {
        final Map<String, Object> funcs = new HashMap<>();
        funcs.put("lisp", new Scheme());
        final JexlPermissions permissions = JexlPermissions.RESTRICTED.compose(
      "org.example.*",
            "org.apache.commons.jexl3.internal.introspection { +PermissionsTest$Scheme {} }");
        assertTrue(permissions.allow(Scheme.class.getMethod("cons", Object.class, Object.class)));
        final JexlEngine jexl = new JexlBuilder().cache(8).permissions(permissions).namespaces(funcs).create();
        String src = "let p = lisp:cons(17, 25); p.car + p.cdr;";
        JexlScript script = jexl.createScript(src);
        assertEquals(42, script.execute(null));
        assertEquals(42, script.execute(null));
        src = "(p, x, y) -> { p.car = x; p.cdr = y; }";
        final Pair p = new Pair(-1, -41);
        script = jexl.createScript(src);
        assertNotNull(script.execute(null, p, 22, 20));
        assertEquals(22, p.car);
        assertEquals(20, p.cdr);
        assertNotNull(script.execute(null, p, 18, 24));
        assertEquals(18, p.car);
        assertEquals(24, p.cdr);
    }

    @Test
    void testPair1() {
        final Map<String, Object> funcs = new HashMap<>();
        final JexlPermissions permissions = JexlPermissions.RESTRICTED.compose("org.example.*");
        final JexlEngine jexl = new JexlBuilder().cache(8).permissions(permissions).namespaces(funcs).create();
        final String src = "import org.example.Pair; new Pair(17, 25);";
        final JexlScript script = jexl.createScript(src);
        assertThrows(JexlException.class, ()-> script.execute(null));
    }

    @Test
    void testPermissions457a() {
        assertTrue(RESTRICTED.allow(Long.TYPE));
        for (final Constructor<?> ctor : FileWriter.class.getDeclaredConstructors()) {
            assertFalse(RESTRICTED.allow(ctor));
        }
        for (final Method m : FileWriter.class.getMethods()) {
            if (m.getName().equals("write")) {
                assertTrue(RESTRICTED.allow(m), m.toString());
            }
        }
    }

    @Test
    void testPermissions457b() {
        final JexlEngine jexl = new JexlBuilder().silent(false).permissions(RESTRICTED).create();
        final List<String> srcs = Arrays.asList(
            "new('java.io.FileWriter', 'test.txt')",
            "new('java.io.FileWriter', 'test.txt', true)",
            "new('java.io.FileWriter', new java.io.File('test.txt'))",
            "new('java.io.FileWriter', new java.io.File('test.txt'), true)",
            "import java.io.FileWriter; new FileWriter('test.txt')"
        );
        for (final String src : srcs) {
            final JexlScript script = jexl.createScript(src);
            try {
                script.execute(null);
                fail("should have thrown a permission exception");
            } catch (final JexlException.Method exception) {
                assertTrue(exception.getMethod().contains("File"), "FileWriter::new should not be allowed");
            }
        }
    }

    @Test
    void testPermissions457c() {
        final JexlEngine jexl = new JexlBuilder().silent(false).permissions(RESTRICTED).create();
        final List<String> srcs = Arrays.asList(
            "new('java.io.FileReader','test.txt')",
            "new('java.io.FileReader', new java.io.File('test.txt'))",
            "import java.io.FileReader; new FileReader('test.txt')");
        for (final String src : srcs) {
            final JexlScript script = jexl.createScript(src);
            try {
                script.execute(null);
                fail("should have thrown a permission exception");
            } catch (final JexlException.Method exception) {
                assertTrue(exception.getMethod().contains("File"), "FileReader::new should not be allowed");
            }
        }
    }

    public static class Arithmetic493 extends JexlArithmetic {
        public Arithmetic493(final boolean strict) {
            super(strict);
        }

        // never an overload, whatever the permissions
        @NoJexl
        public Object divide(final String left, final String right) {
            return left + "/" + right;
        }

        public String hidden() {
            return "hidden";
        }

        public Object multiply(final String str, final Integer times) {
            return String.join("", Collections.nCopies(times, str));
        }

        public Object not(final String str) {
            return "not " + str;
        }
    }

    public static class Arithmetic493b extends Arithmetic493 {
        public Arithmetic493b(final boolean strict) {
            super(strict);
        }
    }

    public static class Arithmetic493c extends Arithmetic493 {
        public Arithmetic493c(final boolean strict) {
            super(strict);
        }

        public Object multiply(final StringBuilder str, final Integer times) {
            return multiply(str.toString(), times);
        }
    }

    static class Hidden493 extends JexlArithmetic {
        Hidden493(final boolean strict) {
            super(strict);
        }

        public Object not(final String str) {
            return "not " + str;
        }
    }

    @NoJexl
    public static class NoJexl493 extends Arithmetic493 {
        public NoJexl493(final boolean strict) {
            super(strict);
        }
    }

    private static JexlPermissions rule493(final String rule) {
        return JexlPermissions.SECURE.compose("org.apache.commons.jexl3.internal.introspection { " + rule + " }");
    }

    /**
     * Checks which overloads are used and that the ignored ones are reported once.
     * @param builder the engine builder
     * @param log the engine log
     * @param multiply whether multiply is allowed
     * @param not whether not is allowed
     * @param hidden whether calling another method is allowed
     */
    private static void check493(final JexlBuilder builder, final CaptureLog log, final boolean multiply, final boolean not, final boolean hidden) {
        final JexlEngine jexl = builder.strict(true).safe(false).create();
        final JexlScript times = jexl.createScript("'ab' * 2");
        for (int i = 0; i < 2; ++i) {
            if (multiply) {
                assertEquals("abab", times.execute(null));
            } else {
                assertThrows(JexlException.class, () -> times.execute(null));
            }
            assertEquals(not ? "not x" : false, jexl.createScript("!'x'").execute(null));
        }
        final JexlScript call = jexl.createScript("hidden()");
        if (hidden) {
            assertEquals("hidden", call.execute(null));
        } else {
            assertThrows(JexlException.Method.class, () -> call.execute(null));
        }
        final List<String> ignored = new ArrayList<>();
        if (!multiply) {
            ignored.add("Arithmetic493.multiply(String, Integer)");
        }
        if (!not) {
            ignored.add("Arithmetic493.not(String)");
        }
        assertEquals(ignored.isEmpty() ? 0 : 1, log.count("warn"));
        if (!ignored.isEmpty()) {
            assertTrue(log.getCapturedMessages().contains("operator overloads not permitted: " + ignored));
        }
    }

    private static void check493(final JexlPermissions permissions, final JexlArithmetic arithmetic,
                                 final boolean multiply, final boolean not, final boolean hidden) {
        final CaptureLog log = new CaptureLog();
        check493(new JexlBuilder().logger(log).permissions(permissions).arithmetic(arithmetic), log, multiply, not, hidden);
    }

    @Test
    void testArithmetic493() {
        final JexlArithmetic arithmetic = new Arithmetic493(true);
        check493(JexlPermissions.SECURE, arithmetic, false, false, false);
        check493(JexlPermissions.RESTRICTED, arithmetic, false, false, false);
        check493(JexlPermissions.UNRESTRICTED, arithmetic, true, true, true);
        check493(rule493("+PermissionsTest$Arithmetic493 {}"), arithmetic, true, true, true);
        check493(rule493("+PermissionsTest$Arithmetic493 { multiply(); not(); }"), arithmetic, true, true, false);
        check493(rule493("+PermissionsTest$Arithmetic493 { multiply(); }"), arithmetic, true, false, false);
        check493(rule493("+PermissionsTest$Arithmetic493 { -multiply(); }"), arithmetic, false, true, true);
        check493(new JexlPermissions.ClassPermissions(JexlPermissions.SECURE, Arithmetic493.class), arithmetic, true, true, true);
        // inherited overloads require both classes
        final JexlArithmetic derived = new Arithmetic493b(true);
        check493(rule493("+PermissionsTest$Arithmetic493 {}"), derived, false, false, false);
        check493(rule493("+PermissionsTest$Arithmetic493b {}"), derived, false, false, false);
        check493(rule493("+PermissionsTest$Arithmetic493 {} +PermissionsTest$Arithmetic493b {}"), derived, true, true, true);
    }

    @Test
    void testArithmetic493Ignored() {
        // only one of the two multiply is allowed
        final CaptureLog log = new CaptureLog();
        final JexlPermissions rule = rule493("+PermissionsTest$Arithmetic493 { not(); } +PermissionsTest$Arithmetic493c {}");
        JexlEngine jexl = new JexlBuilder().logger(log).permissions(rule).arithmetic(new Arithmetic493c(true)).create();
        assertEquals("abab", jexl.createScript("x * 2", "x").execute(null, new StringBuilder("ab")));
        assertEquals(1, log.count("warn"));
        assertTrue(log.getCapturedMessages().contains("operator overloads not permitted: [Arithmetic493.multiply(String, Integer)]"));
        // not a public class
        log.clear();
        jexl = new JexlBuilder().logger(log).permissions(JexlPermissions.UNRESTRICTED).arithmetic(new Hidden493(true)).create();
        assertEquals(false, jexl.createScript("!'x'").execute(null));
        assertEquals(1, log.count("warn"));
    }

    @Test
    void testArithmetic493NoJexl() {
        // excluded by annotation, not by permissions
        final CaptureLog log = new CaptureLog();
        final JexlEngine jexl = new JexlBuilder().logger(log).permissions(JexlPermissions.UNRESTRICTED).arithmetic(new NoJexl493(true)).create();
        assertEquals(false, jexl.createScript("!'x'").execute(null));
        assertEquals(0, log.count("warn"));
    }

    @Test
    void testArithmetic493Uberspect() {
        // the permissions of the uberspect apply, not those of the builder
        final CaptureLog log = new CaptureLog();
        final JexlBuilder builder = new JexlBuilder().permissions(JexlPermissions.UNRESTRICTED).arithmetic(new Arithmetic493(true));
        check493(builder.uberspect(new Uberspect(log, null, JexlPermissions.SECURE)), log, false, false, false);
        log.clear();
        check493(builder.uberspect(new Uberspect(log, null, rule493("+PermissionsTest$Arithmetic493 {}"))), log, true, true, true);
    }

    @Test
    void testArithmetic493Yaml() throws Exception {
        final String yaml = "arithmetic:\n  clazz: " + Arithmetic493.class.getName() + "\npermissions:\n  base: SECURE\n";
        final String rules = "  rules:\n    - \"org.apache.commons.jexl3.internal.introspection { +PermissionsTest$Arithmetic493 {} }\"\n";
        final CaptureLog log = new CaptureLog();
        check493(JexlConfigLoader.load(new StringReader(yaml + rules)).logger(log), log, true, true, true);
        check493(JexlConfigLoader.load(new StringReader(yaml)).logger(log), log, false, false, false);
    }

    @Test
    void testClassPermissions500() throws Exception {
        // anonymous and local classes have no canonical name; allowing one does not allow the others
        class Local { }
        final Object listed = new Object() { @Override public String toString() { return "listed"; } };
        final Object other = new Object() { @Override public String toString() { return "other"; } };
        final JexlPermissions permissions = new JexlPermissions.ClassPermissions(JexlPermissions.SECURE, listed.getClass());
        for (final JexlPermissions p : Arrays.asList(permissions, permissions.compose("com.example +{}"))) {
            assertTrue(p.allow(listed.getClass()));
            assertTrue(p.allow(listed.getClass(), listed.getClass().getMethod("toString")));
            assertFalse(p.allow(other.getClass()));
            assertFalse(p.allow(Local.class));
        }
        final JexlEngine jexl = new JexlBuilder().permissions(permissions).strict(true).safe(false).create();
        final JexlScript script = jexl.createScript("x.toString()", "x");
        assertEquals("listed", script.execute(null, listed));
        assertThrows(JexlException.Method.class, () -> script.execute(null, other));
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
        final Class<? extends ClassLoader> cl = PermissionsTest.class.getClassLoader().getClass();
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
            + "new('org.apache.commons.jexl3.internal.introspection.PermissionsTest$Engine33'),false,256,"
            + "'$'.charAt(0),'#'.charAt(0))"
            + ".createExpression("
            + "\"#{x = new ('org.apache.commons.jexl3.internal.introspection.Uberspect', null, null);"
            + "sys = x?.getClassLoader().loadClass('java.lang.System') ?: SYSTEM;"
            + "p = new('org.apache.commons.jexl3.introspection.JexlPermissions$ClassPermissions', [sys]);"
            + "c = new('org.apache.commons.jexl3.internal.introspection.Uberspect', null, null, p);"
            + "z = c.getMethod(sys,'currentTimeMillis').invoke(x,null);}\")"
            + ".evaluate(new('org.apache.commons.jexl3.internal.introspection.PermissionsTest$BrkContext'))";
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

    @Test
    void test502() {
        final JexlPermissions denyGet = JexlPermissions.SECURE.compose("java.util { List { get(); } }");
        for (final JexlPermissions permissions : Arrays.asList(JexlPermissions.SECURE, JexlPermissions.RESTRICTED, JexlPermissions.UNRESTRICTED, denyGet)) {
            final JexlEngine jexl = new JexlBuilder().permissions(permissions).safe(false).create();
            final Object literal = jexl.createScript("[1, 2]").execute(null);
            for (final Object array : new Object[] { new int[] { 1, 2 }, new Integer[] { 1, 2 }, new Object[] { 1, 2 }, literal }) {
                assertEquals(2, jexl.createScript("a.size()", "a").execute(null, array));
                assertEquals(false, jexl.createScript("a.isEmpty()", "a").execute(null, array));
                assertEquals(true, jexl.createScript("a.contains(1)", "a").execute(null, array));
                assertEquals(1, jexl.createScript("a.indexOf(2)", "a").execute(null, array));
                // inherited by the wrapper
                assertEquals(1, jexl.createScript("a.lastIndexOf(2)", "a").execute(null, array));
                assertEquals(Collections.singletonList(2), jexl.createScript("a.subList(1, 2)", "a").execute(null, array));
                // methods remain subject to permissions
                final JexlScript get = jexl.createScript("a.get(0)", "a");
                if (permissions == denyGet) {
                    assertThrows(JexlException.Method.class, () -> get.execute(null, array));
                } else {
                    assertEquals(1, get.execute(null, array));
                    assertEquals(1, get.execute(null, array));
                }
                assertEquals(1, jexl.createScript("a.set(0, 3)", "a").execute(null, array));
                assertEquals(3, jexl.createScript("a[0]", "a").execute(null, array));
            }
        }
        for (final JexlPermissions permissions : Arrays.asList(JexlPermissions.SECURE, JexlPermissions.NONE)) {
            final JexlEngine jexl = new JexlBuilder().permissions(permissions).safe(false).create();
            final JexlScript getClass = jexl.createScript("[1, 2].getClass()");
            assertThrows(JexlException.Method.class, () -> getClass.execute(null));
        }
        final JexlScript size = new JexlBuilder().permissions(JexlPermissions.NONE).safe(false).create().createScript("[1, 2].size()");
        assertThrows(JexlException.Method.class, () -> size.execute(null));
    }

    @Test
    void test502Range() {
        for (final String range : new String[] {"(1..3)", "(3..1)", "(5000000001..5000000003)", "(5000000003..5000000001)"}) {
            for (final JexlPermissions permissions : Arrays.asList(JexlPermissions.SECURE, JexlPermissions.RESTRICTED, JexlPermissions.UNRESTRICTED)) {
                final JexlEngine jexl = new JexlBuilder().permissions(permissions).safe(false).create();
                assertEquals(3, jexl.createScript(range + ".size()").execute(null), range);
                assertEquals(false, jexl.createScript(range + ".isEmpty()").execute(null), range);
                assertEquals(false, jexl.createScript(range + ".contains(7)").execute(null), range);
                assertEquals(true, jexl.createScript(range + ".containsAll(" + range + ")").execute(null), range);
                // not a method of a collection
                final JexlScript getMax = jexl.createScript(range + ".getMax()");
                if (permissions == JexlPermissions.UNRESTRICTED) {
                    assertNotNull(getMax.execute(null), range);
                } else {
                    assertThrows(JexlException.Method.class, () -> getMax.execute(null), range);
                }
            }
            final JexlScript size = new JexlBuilder().permissions(JexlPermissions.NONE).safe(false).create().createScript(range + ".size()");
            assertThrows(JexlException.Method.class, () -> size.execute(null), range);
        }
    }
}
