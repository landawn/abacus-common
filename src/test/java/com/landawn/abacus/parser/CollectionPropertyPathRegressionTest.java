package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.DelayQueue;
import java.util.concurrent.Delayed;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.google.common.collect.LinkedHashMultiset;
import com.google.common.collect.MinMaxPriorityQueue;
import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.AccessFieldByMethod;
import com.landawn.abacus.util.Multiset;

@Tag("unit")
class CollectionPropertyPathRegressionTest extends TestBase {
    @Test
    void readsFirstCollectionElementThroughNestedPaths() {
        final Family family = new Family();
        family.setChildren(new ArrayList<>(List.of(new Child("first", 7), new Child("second", 9))));
        family.setMembers(new LinkedHashSet<>(family.getChildren()));
        family.setWaiting(new ArrayDeque<>(family.getChildren()));
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(Family.class);

        assertEquals("first", info.getPropValue(family, "children.name"));
        assertEquals(Integer.valueOf(7), info.getPropValue(family, "members.age"));
        assertEquals("first", info.getPropValue(family, "waiting.name"));
        info.setPropValue(family, "children.name", "updated");
        assertEquals("updated", info.getPropValue(family, "children.name"));
        assertSame(family.getChildren(), info.getPropValue(family, "children"));
    }

    @Test
    void emptyOrNullCollectionPathsReturnFinalPropertyDefault() {
        final Family family = new Family();
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(Family.class);

        assertNull(info.getPropValue(family, "children.name"));
        assertEquals(Integer.valueOf(0), info.getPropValue(family, "children.age"));
        family.setChildren(new ArrayList<>());
        assertNull(info.getPropValue(family, "children.name"));
        assertEquals(Integer.valueOf(0), info.getPropValue(family, "children.age"));
        family.getChildren().add(null);
        assertNull(info.getPropValue(family, "children.name"));
        assertEquals(Integer.valueOf(0), info.getPropValue(family, "children.age"));
    }

    @Test
    void terminalNestedCollectionIsReturnedWithoutUnwrapping() {
        final Family family = new Family();
        final Child child = new Child("parent", 4);
        child.setFriends(new ArrayList<>(List.of(new Child("friend", 5))));
        family.setChildren(new ArrayList<>(List.of(child)));
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(Family.class);

        assertSame(child.getFriends(), info.getPropValue(family, "children.friends"));
        assertEquals("friend", info.getPropValue(family, "children.friends.name"));
    }

    @Test
    void priorityChangesRepositionEveryReferenceButKeepEqualPeers() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(Job.class);
        for (final Queue<Job> queue : List.<Queue<Job>> of(new PriorityQueue<>(), new PriorityBlockingQueue<>(), new DelayQueue<>())) {
            final Job owner = new Job();
            owner.children = queue;
            final Job first = new Job(1);
            final Job middle = new Job(2);
            final Job last = new Job(3);
            queue.addAll(List.of(first, first, middle, last));

            info.setPropValue(owner, "children.rank", 3);

            assertSame(middle, queue.remove());
            assertEquals(3, queue.size());
            assertEquals(2, queue.stream().filter(job -> job == first).count());
            assertEquals(1, queue.stream().filter(job -> job == last).count());
            assertEquals(last, first);

            queue.clear();
            queue.addAll(List.of(middle, last));
            middle.writeFailure = new IllegalStateException("after change");
            assertSame(middle.writeFailure, assertThrows(IllegalStateException.class, () -> info.setPropValue(owner, "children.rank", 4)));
            assertSame(last, queue.remove());
            assertSame(middle, queue.remove());
        }
    }

    @Test
    void priorityRestorationKeepsTheLeafFailureAndDoesNotSuppressItOnItself() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(Job.class);
        final Job owner = new Job();
        for (final boolean same : new boolean[] { false, true }) {
            final Job first = new Job(1);
            final IllegalStateException failure = new IllegalStateException("setter");
            final RuntimeException comparison = same ? failure : new IllegalArgumentException("comparison");
            first.writeFailure = failure;
            owner.children = new PriorityQueue<>((a, b) -> {
                if (a.rank == 3 || b.rank == 3) {
                    throw comparison;
                }
                return a.compareTo(b);
            });
            owner.children.addAll(List.of(first, new Job(2)));

            assertSame(failure, assertThrows(IllegalStateException.class, () -> info.setPropValue(owner, "children.rank", 3)));
            assertArrayEquals(same ? new Throwable[0] : new Throwable[] { comparison }, failure.getSuppressed());
        }
    }

    @Test
    void nestedRepairsDoNotSuppressTheSetterFailureOnThemselves() {
        final Job owner = new Job();
        final Job parent = new Job(1);
        final Job leaf = new Job(1);
        final IllegalStateException primary = new IllegalStateException("setter and outer queue");
        final IllegalStateException nested = new IllegalStateException("inner queue");
        leaf.writeFailure = primary;
        owner.children = new PriorityQueue<>((a, b) -> {
            if (leaf.rank == 3) {
                throw primary;
            }
            return a.compareTo(b);
        });
        parent.children = new PriorityQueue<>((a, b) -> {
            if (leaf.rank == 3) {
                throw nested;
            }
            return a.compareTo(b);
        });
        owner.children.addAll(List.of(parent, new Job(2)));
        parent.children.addAll(List.of(leaf, new Job(2)));

        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(Job.class);
        assertSame(primary, assertThrows(IllegalStateException.class, () -> info.setPropValue(owner, "children.children.rank", 3)));
        assertArrayEquals(new Throwable[] { nested }, primary.getSuppressed());
        assertEquals(0, nested.getSuppressed().length);
    }

    @Test
    void aQueueWithUnverifiedInsertionRulesKeepsTheOriginalMember() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(Job.class);
        final Job owner = new Job();
        final Job first = new Job(1);
        final PriorityQueue<Job> queue = new PriorityQueue<>() {
            @Override
            public boolean add(final Job job) {
                throw new UnsupportedOperationException();
            }
        };
        queue.offer(first);
        owner.children = queue;
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(owner, "children.rank", 3));
        assertSame(first, queue.peek());
        assertEquals(1, first.rank);

        owner.children = MinMaxPriorityQueue.orderedBy(Comparator.comparingInt(Job::getRank)).create(List.of(first, new Job(2)));
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(owner, "children.rank", 3));
        assertEquals(1, first.rank);
    }

    @Test
    void countedKeysAreInsertedAfterTheWriteAndNeverMutatedInPlace() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(Job.class);
        final Job owner = new Job();
        for (final Collection<Job> counts : List.<Collection<Job>> of(new Multiset<>(LinkedHashMap.class), LinkedHashMultiset.create())) {
            owner.children = counts;
            info.setPropValue(owner, "children.rank", 1);
            final Job first = counts.iterator().next();
            assertTrue(counts.contains(first));
            counts.add(first);
            counts.add(new Job(2));
            assertEquals(3, counts.size());

            assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(owner, "children.rank", 2));
            assertEquals(1, first.rank);
            assertEquals(3, counts.size());
            assertEquals(2, Collections.frequency(counts, new Job(1)));
            assertSame(first, counts.iterator().next());
            assertSame(counts, info.getPropValue(owner, "children"));
            assertTrue(counts.contains(first));
        }
    }

    @Test
    void replacingALeadingNullNeverLosesAMappingOrMovesTheFollowingMember() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(Child.class);
        final Child owner = new Child();
        final Child second = new Child("second", 2);
        final LinkedHashMap<Integer, Child> map = new LinkedHashMap<>();
        map.put(1, null);
        map.put(2, second);
        owner.setFriends(map.values());
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(owner, "friends.name", "new"));
        assertEquals(List.of(1, 2), new ArrayList<>(map.keySet()));
        assertNull(map.get(1));

        final List<Child> list = new ArrayList<>();
        list.add(owner);
        list.add(null);
        list.add(second);
        final List<Child> subList = list.subList(1, 3);
        owner.setFriends(Collections.checkedCollection(subList, Child.class));
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(owner, "friends.name", "new"));
        assertNull(list.get(1));
        assertSame(second, list.get(2));

        owner.setFriends(subList);
        info.setPropValue(owner, "friends.name", "new");
        assertEquals("new", list.get(1).getName());
        assertSame(second, list.get(2));
    }

    public static final class Job implements Delayed {
        @AccessFieldByMethod
        private int rank;
        private RuntimeException writeFailure;
        public Collection<Job> children;

        public Job() {
        }

        Job(final int rank) {
            this.rank = rank;
        }

        public int getRank() {
            return rank;
        }

        public void setRank(final int rank) {
            this.rank = rank;
            if (writeFailure != null) {
                throw writeFailure;
            }
        }

        @Override
        public long getDelay(final TimeUnit unit) {
            return 0;
        }

        @Override
        public int compareTo(final Delayed other) {
            return Integer.compare(rank, ((Job) other).rank);
        }

        @Override
        public boolean equals(final Object other) {
            return other instanceof Job job && rank == job.rank;
        }

        @Override
        public int hashCode() {
            return rank;
        }
    }

    public static class Family {
        private List<Child> children;
        private Set<Child> members;
        private Queue<Child> waiting;

        public List<Child> getChildren() {
            return children;
        }

        public void setChildren(final List<Child> children) {
            this.children = children;
        }

        public Set<Child> getMembers() {
            return members;
        }

        public void setMembers(final Set<Child> members) {
            this.members = members;
        }

        public Queue<Child> getWaiting() {
            return waiting;
        }

        public void setWaiting(final Queue<Child> waiting) {
            this.waiting = waiting;
        }
    }

    public static class Child {
        private String name;
        private int age;
        private Collection<Child> friends;

        public Child() {
        }

        Child(final String name, final int age) {
            this.name = name;
            this.age = age;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public int getAge() {
            return age;
        }

        public void setAge(final int age) {
            this.age = age;
        }

        public Collection<Child> getFriends() {
            return friends;
        }

        public void setFriends(final Collection<Child> friends) {
            this.friends = friends;
        }
    }

    // ---- bug review 2026-10-02 final G127 begin ----
    // G127: a write through a Set-typed intermediate goes to its first element and reads back the same way; the public
    // Beans.getPropValue keeps rejecting a path through a collection (its restriction is unchanged by the BeanInfo fix).
    @Test
    void setThroughSetIntermediateReadsBackAndBeansStillRejectsCollectionPath() {
        final Family family = new Family();
        final Child first = new Child("first", 7);
        family.setMembers(new LinkedHashSet<>(List.of(first, new Child("second", 9))));
        family.setChildren(new ArrayList<>(List.of(first)));
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(Family.class);

        info.setPropValue(family, "members.age", 11);
        assertEquals(11, first.getAge());
        assertEquals(Integer.valueOf(11), info.getPropValue(family, "members.age"));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> com.landawn.abacus.util.Beans.getPropValue(family, "children.name"));
    }
    // ---- bug review 2026-10-02 final G127 end ----
}
