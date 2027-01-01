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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

import org.apache.commons.jexl3.JexlBuilder;
import org.apache.commons.jexl3.JexlEngine;
import org.apache.commons.jexl3.JexlException;
import org.apache.commons.jexl3.JexlScript;
import org.apache.commons.jexl3.annotations.NoJexl;
import org.apache.commons.jexl3.internal.introspection.nojexlpackage.Invisible;
import org.apache.commons.jexl3.introspection.JexlPermissions;
import org.junit.jupiter.api.Test;

/**
 * Checks the CacheMap.MethodKey implementation
 */

class NoJexlTest {

    public static class A {
        public int i;
        public A() {}
        public int method() { return 0; }
    }

    public static class A0 extends A implements InterNoJexl0 {
        @NoJexl public int i0;
        @NoJexl public A0() {}
        @Override public int method() { return 1; }
    }

    public static class A1 extends A implements InterNoJexl1 {
        private int i1;
        @NoJexl public A1() {}
        @Override public int method() { return 2; }
    }

    @NoJexl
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

    @NoJexl
    public interface InterNoJexl0 {
        int method();
    }

    public interface InterNoJexl1 {
        @NoJexl
        int method();
    }

    @NoJexl
    public interface InterNoJexl5 {
        int method();
    }

    @Test
    void testNoJexlPermissions() throws Exception {
        final JexlPermissions p = JexlPermissions.UNRESTRICTED;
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
        assertTrue(p.allow(A.class, fA));

        final Field fA0 = A0.class.getField("i0");
        assertNotNull(fA0);
        assertFalse(p.allow(fA0));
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

    @NoJexl
    interface ProtectedInterface {
        String protectedOperation();
    }

    interface IntermediateInterface extends ProtectedInterface {
    }

   public static class HostObject implements IntermediateInterface {
        public String protectedOperation() {
            return "protected";
        }
        public String unprotectedOperation() {
            return "unprotected";
        }
    }

    @Test
    void testNoJexlIntermediate() throws Exception {
        final JexlPermissions p = JexlPermissions.RESTRICTED.compose("org.apache.commons.jexl3.internal.introspection { +NoJexlTest$HostObject {} }");
        final Method m0 = HostObject.class.getMethod("unprotectedOperation");
        assertNotNull(m0);
        assertTrue(p.allow(m0));
        final Method m1 = HostObject.class.getMethod("protectedOperation");
        assertNotNull(m1);
        assertFalse(p.allow(m1));
    }

    public static class Account500 {
        public String name = "name";
        @NoJexl public String hidden = "hidden";
        public Account500() { }
        @NoJexl public Account500(final String name) { this.name = name; }
        public String name() { return name; }
        @NoJexl public String secret() { return "secret"; }
        public static String common() { return "common"; }
    }

    /** Overrides an annotated method. */
    public static class Derived500 extends Account500 {
        @Override public String secret() { return "derived"; }
    }

    @NoJexl
    public static class Hidden500 extends Account500 { }

    /** Derives from an annotated class. */
    public static class DerivedHidden500 extends Hidden500 {
        public static final String CONSTANT = "constant";
    }

    /** Derives from a class in an annotated package. */
    public static class DerivedInvisible500 extends Invisible { }

    @Test
    void testPackageNoJexl500() throws Exception {
        // allowing a package or a class does not override the package annotation
        final String pack = Invisible.class.getPackage().getName();
        final String self = NoJexlTest.class.getPackage().getName();
        for (final JexlPermissions permissions : Arrays.asList(
            JexlPermissions.UNRESTRICTED,
            JexlPermissions.RESTRICTED.compose(pack + " +{}", self + " +{}"),
            JexlPermissions.SECURE.compose(pack + " { +Invisible {} }", self + " { +NoJexlTest$DerivedInvisible500 {} }"),
            new JexlPermissions.ClassPermissions(JexlPermissions.SECURE, Invisible.class, DerivedInvisible500.class))) {
            assertFalse(permissions.allow(Invisible.class.getPackage()));
            assertFalse(permissions.allow(Invisible.class));
            assertFalse(permissions.allow(Invisible.class.getConstructor()));
            assertFalse(permissions.allow(DerivedInvisible500.class));
            assertFalse(permissions.allow(DerivedInvisible500.class.getConstructor()));
            final JexlEngine jexl = new JexlBuilder().permissions(permissions).strict(true).safe(false).create();
            final JexlScript script = jexl.createScript("x.uncallable()", "x");
            assertThrows(JexlException.Method.class, () -> script.execute(null, new Invisible()));
            assertThrows(JexlException.Method.class, () -> script.execute(null, new DerivedInvisible500()));
            assertThrows(JexlException.Method.class, () -> jexl.newInstance(DerivedInvisible500.class.getName()));
        }
    }

    @Test
    void testClassPermissions500() throws Exception {
        // allowing a class or its super class does not override annotations
        final JexlPermissions listed = new JexlPermissions.ClassPermissions(JexlPermissions.SECURE,
            Account500.class, Derived500.class, Hidden500.class, DerivedHidden500.class);
        final JexlPermissions inherited = new JexlPermissions.ClassPermissions(JexlPermissions.SECURE, Account500.class);
        for (final JexlPermissions permissions : Arrays.asList(listed, inherited, listed.compose("com.example +{}"))) {
            for (final Class<?> clazz : Arrays.asList(Account500.class, Derived500.class)) {
                assertTrue(permissions.allow(clazz, clazz.getMethod("name")));
                assertFalse(permissions.allow(clazz, clazz.getMethod("secret")));
                assertTrue(permissions.allow(clazz, clazz.getField("name")));
                assertFalse(permissions.allow(clazz, clazz.getField("hidden")));
            }
            assertTrue(permissions.allow(Account500.class));
            assertTrue(permissions.allow(Account500.class.getConstructor()));
            assertFalse(permissions.allow(Account500.class.getConstructor(String.class)));
            assertTrue(permissions.allow(Account500.class, Account500.class.getMethod("common")));
            // the members of a denied class are not reachable from a script
            final JexlEngine jexl = new JexlBuilder().permissions(permissions).strict(true).safe(false).create();
            final JexlScript name = jexl.createScript("x.name()", "x");
            final JexlScript common = jexl.createScript("x.common()", "x");
            final JexlScript field = jexl.createScript("x.name", "x");
            final JexlScript constant = jexl.createScript("x.CONSTANT", "x");
            for (final Class<?> clazz : Arrays.asList(Hidden500.class, DerivedHidden500.class)) {
                assertFalse(permissions.allow(clazz));
                assertFalse(permissions.allow(clazz.getConstructor()));
                final Object hidden = clazz.getConstructor().newInstance();
                assertThrows(JexlException.Method.class, () -> name.execute(null, hidden));
                assertThrows(JexlException.Method.class, () -> common.execute(null, hidden));
                assertThrows(JexlException.Method.class, () -> common.execute(null, clazz));
                assertThrows(JexlException.Property.class, () -> field.execute(null, hidden));
                assertThrows(JexlException.Property.class, () -> constant.execute(null, clazz));
                assertThrows(JexlException.Method.class, () -> jexl.newInstance(clazz.getName()));
            }
        }
        // in a script
        final JexlEngine jexl = new JexlBuilder().permissions(listed).strict(true).safe(false).create();
        assertEquals("name", jexl.createScript("x.name()", "x").execute(null, new Account500()));
        final JexlScript secret = jexl.createScript("x.secret()", "x");
        assertThrows(JexlException.Method.class, () -> secret.execute(null, new Account500()));
        assertThrows(JexlException.Method.class, () -> secret.execute(null, new Derived500()));
    }
}
