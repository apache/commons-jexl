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

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Collection;
import java.util.Iterator;
import java.util.NoSuchElementException;

/**
 * An iterator on a long range.
 */
final class AscLongIterator implements Iterator<Long> {

    /** The lower boundary. */
    private final long min;

    /** The upper boundary. */
    private final long max;

    /** The current value. */
    private long cursor;

    /** Whether there is a next element. */
    private boolean hasNext;

    /**
     * Creates a iterator on the range.
     *
     * @param l low boundary
     * @param h high boundary
     */
    AscLongIterator(final long l, final long h) {
        min = l;
        max = h;
        cursor = min;
        hasNext = min <= max;
    }

    @Override
    public boolean hasNext() {
        return hasNext;
    }

    @Override
    public Long next() {
        if (!hasNext) {
            throw new NoSuchElementException();
        }
        final long value = cursor;
        if (cursor < max) {
            cursor++;
        } else {
            hasNext = false;
        }
        return value;
    }
}

/**
 * An iterator on a long range.
 */
final class DescLongIterator implements Iterator<Long> {

    /** The lower boundary. */
    private final long min;

    /** The upper boundary. */
    private final long max;

    /** The current value. */
    private long cursor;

    /** Whether there is a next element. */
    private boolean hasNext;

    /**
     * Creates a iterator on the range.
     *
     * @param l low boundary
     * @param h high boundary
     */
    DescLongIterator(final long l, final long h) {
        min = l;
        max = h;
        cursor = max;
        hasNext = min <= max;
    }

    @Override
    public boolean hasNext() {
        return hasNext;
    }

    @Override
    public Long next() {
        if (!hasNext) {
            throw new NoSuchElementException();
        }
        final long value = cursor;
        if (cursor > min) {
            cursor--;
        } else {
            hasNext = false;
        }
        return value;
    }
}

/**
 * A range of longs.
 * <p>
 * Behaves as a readonly collection of longs.
 */
public abstract class LongRange implements Collection<Long> {

    /**
     * Ascending long range.
     */
    public static class Ascending extends LongRange {

        /**
         * Constructs a new instance.
         *
         * @param from lower boundary
         * @param to upper boundary
         */
        protected Ascending(final long from, final long to) {
            super(from, to);
        }

        @Override
        public Iterator<Long> iterator() {
            return new AscLongIterator(min, max);
        }
    }

    /**
     * Descending long range.
     */
    public static class Descending extends LongRange {

        /**
         * Constructs a new instance.
         *
         * @param from upper boundary
         * @param to lower boundary
         */
        protected Descending(final long from, final long to) {
            super(from, to);
        }

        @Override
        public Iterator<Long> iterator() {
            return new DescLongIterator(min, max);
        }
    }

    /**
     * Checks whether a value is an integral number within boundaries.
     *
     * @param min The lower boundary
     * @param max The upper boundary
     * @param o The value
     * @return true if the value is a number equal to an integer between min and max (inclusive), false otherwise
     */
    static boolean contains(final long min, final long max, final Object o) {
        if (!(o instanceof Number)) {
            return false;
        }
        final long v;
        try {
            if (o instanceof BigInteger) {
                v = ((BigInteger) o).longValueExact();
            } else if (o instanceof BigDecimal) {
                v = ((BigDecimal) o).longValueExact();
            } else if (o instanceof Double || o instanceof Float) {
                v = new BigDecimal(((Number) o).doubleValue()).longValueExact();
            } else {
                v = ((Number) o).longValue();
            }
        } catch (final ArithmeticException | NumberFormatException xnumber) {
            // not an integer, NaN or infinite
            return false;
        }
        return min <= v && v <= max;
    }

    /**
     * Creates a range, ascending or descending depending on boundaries order.
     *
     * @param from The lower inclusive boundary
     * @param to   The higher inclusive boundary
     * @return A range
     */
    public static LongRange create(final long from, final long to) {
        if (from <= to) {
            return new LongRange.Ascending(from, to);
        }
        return new LongRange.Descending(to, from);
    }

    /** The lower boundary. */
    protected final long min;

    /** The upper boundary. */
    protected final long max;

    /**
     * Creates a new range.
     *
     * @param from The lower inclusive boundary
     * @param to   The higher inclusive boundary
     */
    protected LongRange(final long from, final long to) {
        min = from;
        max = to;
    }

    @Override
    public boolean add(final Long e) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean addAll(final Collection<? extends Long> c) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void clear() {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean contains(final Object o) {
        return contains(min, max, o);
    }

    @Override
    public boolean containsAll(final Collection<?> c) {
        for (final Object cc : c) {
            if (!contains(cc)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean equals(final Object obj) {
        if (obj == null) {
            return false;
        }
        if (getClass() != obj.getClass()) {
            return false;
        }
        final LongRange other = (LongRange) obj;
        if (this.min != other.min) {
            return false;
        }
        if (this.max != other.max) {
            return false;
        }
        return true;
    }

    /**
     * Gets the interval maximum value.
     *
     * @return The high boundary
     */
    public long getMax() {
        return max;
    }

    /**
     * Gets the interval minimum value.
     *
     * @return The low boundary
     */
    public long getMin() {
        return min;
    }

    @Override
    public int hashCode() {
        int hash = getClass().hashCode();
        //CSOFF: MagicNumber
        hash = 13 * hash + (int) (this.min ^ this.min >>> 32);
        hash = 13 * hash + (int) (this.max ^ this.max >>> 32);
        //CSON: MagicNumber
        return hash;
    }

    @Override
    public boolean isEmpty() {
        return false;
    }

    @Override
    public abstract Iterator<Long> iterator();

    @Override
    public boolean remove(final Object o) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean removeAll(final Collection<?> c) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean retainAll(final Collection<?> c) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int size() {
        return (int) (max - min + 1);
    }

    @Override
    public Object[] toArray() {
        final int size = size();
        final Object[] array = new Object[size];
        int a = 0;
        for (final Long value : this) {
            array[a++] = value;
        }
        return array;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T[] toArray(final T[] array) {
        final Class<?> ct = array.getClass().getComponentType();
        final int length = size();
        T[] copy = array;
        if (ct.isAssignableFrom(Long.class)) {
            if (array.length < length) {
                copy = (T[]) Array.newInstance(ct, length);
            }
            int a = 0;
            for (final Long value : this) {
                Array.set(copy, a++, value);
            }
            if (length < copy.length) {
                copy[length] = null;
            }
            return copy;
        }
        throw new UnsupportedOperationException();
    }
}
