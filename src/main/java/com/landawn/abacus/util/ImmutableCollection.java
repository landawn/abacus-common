/*
 * Copyright (C) 2016 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.util;

import java.util.AbstractCollection;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.landawn.abacus.annotation.Beta;

/**
 * {@code ImmutableCollection} is a base class for read-only collection implementations.
 * This class extends {@link AbstractCollection} and implements the {@link Immutable} interface,
 * representing a collection that cannot be modified through its own API.
 *
 * <p>All mutating operations ({@code add}, {@code remove}, {@code clear}, etc.) throw
 * {@link UnsupportedOperationException}. The collection provides read-only access to its
 * elements through standard collection methods like {@link #contains(Object)}, {@link #size()},
 * and {@link #iterator()}.</p>
 *
 * <p>{@link #wrap(Collection)} retains the supplied collection as its backing storage. Changes made
 * directly to that collection are therefore visible through the returned view; its thread-safety is
 * the thread-safety of the backing collection.</p>
 *
 * <p>This class serves as the base for other immutable collection types in the framework,
 * such as {@link ImmutableList} and {@link ImmutableSet}. It should generally not be
 * instantiated directly; use the static factory method {@link #wrap(Collection)} or the
 * specific immutable collection types instead.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Collection<String> mutable = Arrays.asList("a", "b", "c");
 * ImmutableCollection<String> immutable = ImmutableCollection.wrap(mutable);
 * System.out.println(immutable.contains("b"));   // returns true
 * // immutable.add("d");   // throws UnsupportedOperationException
 * }</pre>
 *
 * @param <E> the type of elements in this collection
 * @see Immutable
 * @see ImmutableList
 * @see ImmutableSet
 */
@com.landawn.abacus.annotation.Immutable
public class ImmutableCollection<E> extends AbstractCollection<E> implements Immutable {

    final Collection<E> coll;

    /**
     * Whether this instance exclusively owns {@link #coll}, i.e. no other reference to the backing
     * collection (or to any collection it is a view of) escapes to code that could still modify it.
     * Only an owning instance is a stable value; a non-owning one is a read-only <i>view</i> whose
     * contents can still change underneath it.
     *
     * <p>This models the backing collection's <i>stability</i>, not the factory that produced this
     * instance: {@code copyOf} may safely return an owning instance unchanged, derived views such as
     * {@link ImmutableList#subList(int, int)} inherit their parent's ownership, and anything built
     * over caller-supplied storage ({@code wrap} or a builder given a backing collection) is never owning.
     * A consumed builder with private storage can transfer ownership to its result. It is deliberately
     * conservative - a false {@code false} only costs a redundant copy, whereas a false {@code true}
     * would hand out a value that can change.</p>
     */
    final boolean ownsBacking;

    /**
     * Constructs a non-owning {@code ImmutableCollection} backed by the provided collection.
     * The collection reference is stored directly; subclasses that need modification
     * protection should wrap the collection (e.g. via {@link java.util.Collections#unmodifiableCollection})
     * before passing it to this constructor.
     *
     * @param c the backing collection; must not be {@code null}
     * @throws NullPointerException if {@code c} is {@code null}
     */
    protected ImmutableCollection(final Collection<? extends E> c) {
        this(c, false);
    }

    /**
     * Constructs an {@code ImmutableCollection} backed by the provided collection.
     *
     * @param c the backing collection; must not be {@code null}
     * @param ownsBacking {@code true} only if no other live reference to {@code c} (or to a collection
     *        {@code c} is a view of) can still be modified; see {@link #ownsBacking}
     * @throws NullPointerException if {@code c} is {@code null}
     */
    ImmutableCollection(final Collection<? extends E> c, final boolean ownsBacking) {
        coll = (Collection<E>) Objects.requireNonNull(c);
        this.ownsBacking = ownsBacking;
    }

    /**
     * Wraps the given collection into an ImmutableCollection. If the given collection is {@code null},
     * an empty ImmutableList is returned. If the given collection is already an instance of
     * ImmutableCollection, it is directly returned. Otherwise, returns a new ImmutableCollection
     * backed by the provided Collection.
     *
     * <p><b>Warning:</b> Changes to the specified Collection will be reflected in the ImmutableCollection.
     * This method does not create a defensive copy. For a truly independent immutable copy, use the specific
     * immutable collection type's {@code copyOf} method (e.g., {@link ImmutableList#copyOf}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> mutableList = new ArrayList<>();
     * mutableList.add("hello");
     * ImmutableCollection<String> wrapped = ImmutableCollection.wrap(mutableList);
     * mutableList.add("world");            // this change is visible in wrapped!
     * System.out.println(wrapped.size());  // prints 2
     * }</pre>
     *
     * <p><b>Note:</b> when {@code c} is a non-{@code null} collection that is not already an
     * {@code ImmutableCollection}, the returned instance is a plain {@code ImmutableCollection}, which - like
     * {@link AbstractCollection} - uses <i>identity</i> {@code equals}/{@code hashCode}. Two wrappers over the
     * same collection are therefore not equal to each other, and neither is equal to the collection they wrap.
     * The two other cases behave differently: {@code c} already an {@code ImmutableCollection} is returned
     * unchanged, keeping whatever equality that instance has, and a {@code null} {@code c} yields
     * {@link ImmutableList#empty()}, which is a {@code List} and so uses value equality. An empty
     * {@code wrap(null)} result is consequently <i>not</i> equal to a {@code wrap(anEmptyList)} one. Use
     * {@link ImmutableList#wrap(java.util.List)} or {@link ImmutableSet#wrap(Set)} when value equality is
     * wanted.</p>
     *
     * @param <E> the type of elements in the collection
     * @param c the collection to be wrapped into an ImmutableCollection
     * @return an ImmutableCollection that contains the elements of the given collection; an empty
     *         ImmutableList if {@code c} is {@code null}, or {@code c} itself if it is already an ImmutableCollection
     * @see #equals(Object)
     */
    @Beta
    public static <E> ImmutableCollection<E> wrap(final Collection<? extends E> c) {
        if (c == null) {
            return ImmutableList.empty();
        } else if (c instanceof ImmutableCollection) {
            return (ImmutableCollection<E>) c;
        }

        return new ImmutableCollection<>(c, false);
    }

    /**
     * This operation is not supported by ImmutableCollection.
     * Attempting to call this method will always throw an UnsupportedOperationException.
     *
     * @param e the element to add (ignored)
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated ImmutableCollection does not support modification operations
     */
    @Deprecated
    @Override
    public final boolean add(final E e) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * This operation is not supported by ImmutableCollection.
     * Attempting to call this method will always throw an UnsupportedOperationException.
     *
     * @param newElements the collection of elements to add (ignored)
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated ImmutableCollection does not support modification operations
     */
    @Deprecated
    @Override
    public final boolean addAll(final Collection<? extends E> newElements) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * This operation is not supported by ImmutableCollection.
     * Attempting to call this method will always throw an UnsupportedOperationException.
     *
     * @param object the element to remove (ignored)
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated ImmutableCollection does not support modification operations
     */
    @Deprecated
    @Override
    public final boolean remove(final Object object) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * This operation is not supported by ImmutableCollection.
     * Attempting to call this method will always throw an UnsupportedOperationException.
     *
     * @param filter the predicate to use for filtering (ignored, and may be {@code null})
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated ImmutableCollection does not support modification operations
     */
    @Deprecated
    @Override
    public final boolean removeIf(final Predicate<? super E> filter) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * This operation is not supported by ImmutableCollection.
     * Attempting to call this method will always throw an UnsupportedOperationException.
     *
     * @param oldElements the collection of elements to remove (ignored)
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated ImmutableCollection does not support modification operations
     */
    @Deprecated
    @Override
    public final boolean removeAll(final Collection<?> oldElements) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * This operation is not supported by ImmutableCollection.
     * Attempting to call this method will always throw an UnsupportedOperationException.
     *
     * @param elementsToKeep the collection of elements to retain (ignored)
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated ImmutableCollection does not support modification operations
     */
    @Deprecated
    @Override
    public final boolean retainAll(final Collection<?> elementsToKeep) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * This operation is not supported by ImmutableCollection.
     * Attempting to call this method will always throw an UnsupportedOperationException.
     *
     * @throws UnsupportedOperationException always
     * @deprecated ImmutableCollection does not support modification operations
     */
    @Deprecated
    @Override
    public final void clear() throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Returns {@code true} if this collection contains no elements.
     * The check is delegated to the backing collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * System.out.println(ImmutableList.of("a").isEmpty());  // returns false
     * System.out.println(ImmutableList.empty().isEmpty());  // returns true
     * }</pre>
     *
     * @return {@code true} if this collection contains no elements
     */
    @Override
    public boolean isEmpty() {
        return coll.isEmpty();
    }

    /**
     * Returns {@code true} if this collection contains all of the elements in the specified collection.
     * The check is delegated to the backing collection, so elements are matched as its
     * {@link #contains(Object)} matches them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableCollection<String> collection = ImmutableList.of("a", "b", "c");
     * System.out.println(collection.containsAll(List.of("a", "c")));  // returns true
     * System.out.println(collection.containsAll(List.of("a", "d")));  // returns false
     * }</pre>
     *
     * @param c the collection to be checked for containment in this collection
     * @return {@code true} if this collection contains all of the elements in {@code c}
     * @throws NullPointerException if {@code c} is {@code null}, or if {@code c} contains a {@code null}
     *         element and this collection does not permit {@code null} elements (optional)
     * @throws ClassCastException if the type of an element of {@code c} is incompatible with this collection (optional)
     */
    @Override
    public boolean containsAll(final Collection<?> c) {
        Objects.requireNonNull(c);

        return coll.containsAll(N.membershipElements(c));
    }

    /**
     * Returns {@code true} if this collection contains the specified element.
     * Membership follows the backing collection. A wrapped {@link IdentityHashSet} compares
     * references, and a sorted set may use its comparator to determine equivalence.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableCollection<String> collection = ImmutableList.of("a", "b", "c");
     * System.out.println(collection.contains("b"));  // returns true
     * System.out.println(collection.contains("d"));  // returns false
     * }</pre>
     *
     * @param valueToFind element whose presence in this collection is to be tested
     * @return {@code true} if this collection contains the specified element
     * @throws NullPointerException if the specified element is {@code null} and this collection
     *         does not permit {@code null} elements (optional)
     * @throws ClassCastException if the type of the specified element is incompatible with this collection (optional)
     */
    @Override
    public boolean contains(final Object valueToFind) throws NullPointerException, ClassCastException {
        return coll.contains(valueToFind);
    }

    /**
     * Returns an iterator over the elements in this collection.
     * The returned iterator's {@code remove()} method throws {@link UnsupportedOperationException}.
     *
     * For {@link java.util.Collections#nCopies(int, Object)} the iterator can skip or
     * count repeated positions without visiting them individually.
     * <p>The order of elements returned by the iterator depends on the underlying
     * collection type. For ordered collections (like List), the iteration order
     * is predictable. For unordered collections (like Set), the order may vary.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableCollection<Integer> numbers = ImmutableList.of(1, 2, 3);
     * ObjIterator<Integer> iter = numbers.iterator();
     * while (iter.hasNext()) {
     *     System.out.println(iter.next());
     * }
     * }</pre>
     *
     * @return an {@link ObjIterator} over the elements in this collection
     */
    @Override
    public ObjIterator<E> iterator() {
        return ObjIterator.of(coll);
    }

    /**
     * Returns the number of elements in this collection. If this collection
     * contains more than {@code Integer.MAX_VALUE} elements, returns
     * {@code Integer.MAX_VALUE}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableCollection<String> collection = ImmutableList.of("x", "y", "z");
     * System.out.println(collection.size());   // returns 3
     * }</pre>
     *
     * @return the number of elements in this collection
     */
    @Override
    public int size() {
        return coll.size();
    }

    /**
     * Returns a {@link Spliterator} over the elements in this collection, delegating to the backing
     * collection's own spliterator so that its characteristics (for example {@code SIZED} plus
     * {@code ORDERED} for a list, or {@code DISTINCT} for a set) and its split policy are preserved.
     * A {@link java.util.IdentityHashMap} key view can contain different references that compare
     * equal, so its spliterator omits {@link Spliterator#DISTINCT}.
     *
     * <p><b>Note for subclasses:</b> any subclass that presents its backing collection in a different
     * iteration order must override this method (see {@code ImmutableList.ReverseImmutableList}),
     * because the returned spliterator traverses the backing collection directly.</p>
     *
     * @return a {@code Spliterator} over the elements in this collection
     */
    @Override
    public Spliterator<E> spliterator() {
        final Spliterator<E> source = coll.spliterator();
        return IdentityHashSet.IdentitySpliterator.isIdentityKeys(source) ? new IdentityHashSet.IdentitySpliterator<>(source) : source;
    }

    /**
     * Performs the given action for each element of this collection until all elements have been
     * processed or the action throws an exception. Delegates to the backing collection so that its
     * optimized traversal is used instead of a wrapped iterator.
     *
     * <p><b>Note for subclasses:</b> any subclass that presents its backing collection in a different
     * iteration order must override this method (see {@code ImmutableList.ReverseImmutableList}).</p>
     *
     * @param action the action to be performed for each element
     * @throws NullPointerException if {@code action} is {@code null}
     */
    @Override
    public void forEach(final Consumer<? super E> action) throws NullPointerException {
        Objects.requireNonNull(action);

        coll.forEach(action);
    }

    /**
     * Returns an array containing all of the elements in this collection.
     * The returned array will be "safe" in that no references to it are maintained
     * by this collection. The caller is thus free to modify the returned array.
     *
     * <p>This method acts as bridge between array-based and collection-based APIs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableCollection<String> collection = ImmutableList.of("a", "b", "c");
     * Object[] array = collection.toArray();
     * System.out.println(Arrays.toString(array));   // returns [a, b, c]
     * }</pre>
     *
     * @return an array containing all of the elements in this collection
     */
    @Override
    public Object[] toArray() {
        return coll.toArray();
    }

    /**
     * Returns an array containing all of the elements in this collection;
     * the runtime type of the returned array is that of the specified array.
     * If the collection fits in the specified array, it is returned therein.
     * Otherwise, a new array is allocated with the runtime type of the specified
     * array and the size of this collection.
     *
     * <p>If this collection fits in the specified array with room to spare
     * (i.e., the array has more elements than this collection), the element in
     * the array immediately following the end of the collection is set to {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableCollection<String> collection = ImmutableList.of("x", "y", "z");
     * String[] array = collection.toArray(new String[0]);
     * System.out.println(Arrays.toString(array));   // returns [x, y, z]
     * }</pre>
     *
     * @param <T> the runtime type of the array to contain the collection
     * @param a the array into which the elements of this collection are to be
     *        stored, if it is big enough; otherwise, a new array of the same
     *        runtime type is allocated for this purpose
     * @return an array containing all of the elements in this collection
     * @throws NullPointerException if the specified array is {@code null}
     * @throws ArrayStoreException if an element is incompatible with the runtime component type of {@code a}
     */
    @Override
    public <T> T[] toArray(final T[] a) throws NullPointerException, ArrayStoreException {
        return coll.toArray(a);
    }

    /**
     * Compares the specified object with this collection for equality. The base
     * {@code ImmutableCollection} uses identity equality, matching the convention of
     * {@link AbstractCollection}. Concrete {@link List} and {@link Set} implementations use
     * their interface-defined value equality.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> source = Arrays.asList(1, 2, 3);
     *
     * // A plain ImmutableCollection compares by identity:
     * ImmutableCollection<Integer> base1 = ImmutableCollection.wrap(source);
     * ImmutableCollection<Integer> base2 = ImmutableCollection.wrap(source);
     * System.out.println(base1.equals(base1));  // returns true
     * System.out.println(base1.equals(base2));  // returns false
     *
     * // A List or Set implementation compares by value:
     * ImmutableCollection<Integer> list1 = ImmutableList.of(1, 2, 3);
     * ImmutableCollection<Integer> list2 = ImmutableList.of(1, 2, 3);
     * System.out.println(list1.equals(list2));   // returns true
     * }</pre>
     *
     * @param obj the object to be compared for equality with this collection
     * @return {@code true} if the specified object is equal to this collection
     */
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        // Collection itself has no value-equality contract. Delegating a list-backed base
        // wrapper to List.equals would make wrapper.equals(list) true while
        // list.equals(wrapper) is false because the wrapper is not a List.
        if (!(this instanceof List<?>) && !(this instanceof Set<?>)) {
            return false;
        }

        // The backing-collection shortcut is only valid when the other side is also a List/Set
        // (same equality category) and presents its backing collection in its natural order.
        // Unwrapping a base wrap() instance (identity-equals) would make
        // list.equals(wrap) true while wrap.equals(list) is false.
        // A reordered view (e.g. ImmutableList.reversed()) shares the FORWARD collection as
        // its backing, so unwrapping would compare the wrong order.
        if (obj instanceof ImmutableCollection ic && !ic.isReorderedView() && (ic instanceof List<?> || ic instanceof Set<?>)) {
            return coll.equals(ic.coll);
        }

        return coll.equals(obj);
    }

    /**
     * Whether this collection presents its backing collection in a different iteration order
     * (e.g. a reversed view). Such instances must not be compared via the backing-collection
     * shortcut in {@link #equals(Object)}.
     *
     * <p>The flag only protects such an instance when it is the <i>argument</i> to another
     * {@code ImmutableCollection}'s {@code equals}. A subclass that returns {@code true} must therefore
     * also override {@link #equals(Object)} and {@link #hashCode()}: both implementations here read the
     * backing collection directly, which for a reordered view is in the wrong order.</p>
     *
     * @return {@code true} if this is a reordered view of its backing collection
     */
    boolean isReorderedView() {
        return false;
    }

    /**
     * Returns the hash code value for this collection. The base
     * {@code ImmutableCollection} uses an identity hash code; concrete {@link List} and
     * {@link Set} implementations use their interface-defined value hash code.
     *
     * @return the hash code value for this collection
     */
    @Override
    public int hashCode() {
        return this instanceof List<?> || this instanceof Set<?> ? coll.hashCode() : System.identityHashCode(this);
    }

    /**
     * Returns a string representation of this collection, formatted by {@link AbstractCollection#toString()}
     * as a comma-separated list of its elements in iteration order enclosed in square brackets ({@code "[]"}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableCollection<Integer> collection = ImmutableList.of(1, 2, 3);
     * System.out.println(collection.toString());   // returns [1, 2, 3]
     * }</pre>
     *
     * <p>Direct self-references are rendered with the standard collection marker; indirect cycles are not detected.</p>
     *
     * @return a string representation of this collection
     */
    @Override
    public String toString() {
        // Format through this wrapper so direct self-references use the standard marker.
        return super.toString();
    }

    /**
     * Shared by the list, set and map builders, which publish their storage without copying it.
     * An input iterator, hash function or other callback can call back into the same builder.
     * Publishing during such a callback would let the outer operation modify an already built result.
     */
    static abstract class BuilderSupport {
        private boolean built;
        private boolean mutating;

        final void beginMutation() {
            if (built) {
                throw new IllegalStateException("This builder has already been consumed by build() and cannot be modified");
            }

            checkIdle();
            mutating = true;
        }

        final void endMutation() {
            mutating = false;
        }

        final void markBuilt() {
            checkIdle();
            built = true;
        }

        private void checkIdle() {
            if (mutating) {
                throw new IllegalStateException("This builder is already being modified");
            }
        }
    }
}
