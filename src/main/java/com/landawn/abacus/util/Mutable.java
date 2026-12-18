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

package com.landawn.abacus.util;

/**
 * A marker interface for value holders whose contents can be changed after construction.
 *
 * <p>A lambda can capture a holder and update its contents while the reference to
 * the holder stays fixed. A method can also use a holder to pass a result back to
 * the caller.</p>
 *
 * <p>The primitive wrapper implementations are:</p>
 * <ul>
 *   <li>{@link MutableBoolean} - for boolean values</li>
 *   <li>{@link MutableByte} - for byte values</li>
 *   <li>{@link MutableShort} - for short values</li>
 *   <li>{@link MutableInt} - for int values</li>
 *   <li>{@link MutableLong} - for long values</li>
 *   <li>{@link MutableFloat} - for float values</li>
 *   <li>{@link MutableDouble} - for double values</li>
 *   <li>{@link MutableChar} - for char values</li>
 * </ul>
 *
 * <p>{@link Holder}, {@link Pair} and {@link Triple} hold object references that
 * can be reassigned after construction.</p>
 *
 * <p>A counter can track the number of positive values in a sequential loop.</p>
 * <pre>{@code
 * MutableInt counter = MutableInt.of(0);
 * List.of(-1, 0, 2, 3).forEach(value -> {
 *     if (value > 0) {
 *         counter.increment();
 *     }
 * });
 * System.out.println(counter.value());   // 2
 * }</pre>
 *
 * <p>Two holders can collect different results from the same traversal.</p>
 * <pre>{@code
 * MutableLong sum = MutableLong.of(0);
 * MutableInt count = MutableInt.of(0);
 * List.of(3, 5, 7).forEach(value -> {
 *     sum.add(value);
 *     count.increment();
 * });
 * System.out.println(sum.value() / (double) count.value());   // 5.0
 * }</pre>
 *
 * <p><strong>Concurrency.</strong> This marker provides no synchronization.
 * Check the implementation before sharing a holder between threads.</p>
 *
 * <p><strong>Keys and set members.</strong> Changing a value that affects
 * {@code equals}, {@code hashCode}, or the sort order may make an entry
 * unreachable. Remove it from the map or set before changing it.</p>
 *
 * <p>Note: This interface is adapted from Apache Commons Lang.</p>
 */
public interface Mutable {

}
