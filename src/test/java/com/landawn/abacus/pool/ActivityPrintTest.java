package com.landawn.abacus.pool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ActivityPrintTest extends TestBase {

    @Test
    public void testExpirationTimeSaturationBoundaries() {
        final ActivityPrint print = new ActivityPrint(1, 1);
        assertEquals(Long.MAX_VALUE, print.setCreatedTime(Long.MAX_VALUE - 1).getExpirationTime());
        assertEquals(Long.MAX_VALUE, print.setCreatedTime(Long.MAX_VALUE).getExpirationTime());
        assertEquals(Long.MIN_VALUE + 1, print.setCreatedTime(Long.MIN_VALUE).getExpirationTime());
        print.setMaxLiveTime(Long.MAX_VALUE);
        assertEquals(-1, print.getExpirationTime());
        assertEquals(Long.MAX_VALUE, print.setCreatedTime(0).getExpirationTime());
        assertEquals(Long.MAX_VALUE, print.setCreatedTime(1).getExpirationTime());
    }

    @Test
    public void testExpirationTimeDoesNotOverflowDuringConcurrentLifetimeChanges() throws InterruptedException {
        final ActivityPrint print = new ActivityPrint(1, Long.MAX_VALUE).setCreatedTime(1);
        final AtomicBoolean running = new AtomicBoolean(true);
        final CountDownLatch started = new CountDownLatch(1);
        final Thread writer = new Thread(() -> {
            started.countDown();
            while (running.get()) {
                print.setMaxLiveTime(Long.MAX_VALUE);
                print.setMaxLiveTime(1);
            }
        });
        writer.start();
        try {
            started.await();
            for (int i = 0; i < 1_000_000; i++) {
                // Either lifetime is valid, but mixing the guard's short lifetime with the
                // addition's maximum lifetime would wrap the result to Long.MIN_VALUE.
                final long expiration = print.getExpirationTime();
                assertTrue(expiration == 2 || expiration == Long.MAX_VALUE);
            }
        } finally {
            running.set(false);
            writer.join(5_000);
            assertFalse(writer.isAlive());
        }
    }

    @Test
    public void testConstructorWithValidValues() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        assertNotNull(print);
        assertEquals(10000, print.getMaxLiveTime());
        assertEquals(5000, print.getMaxIdleTime());
        assertTrue(print.getCreatedTime() > 0);
        assertTrue(print.getLastAccessTime() > 0);
        assertEquals(0, print.getAccessCount());
    }

    @Test
    public void testConstructorWithMaxValues() {
        ActivityPrint print = new ActivityPrint(Long.MAX_VALUE, Long.MAX_VALUE);

        assertNotNull(print);
        assertEquals(Long.MAX_VALUE, print.getMaxLiveTime());
        assertEquals(Long.MAX_VALUE, print.getMaxIdleTime());
    }

    @Test
    public void testConstructorWithInvalidLiveTime() {
        assertThrows(IllegalArgumentException.class, () -> new ActivityPrint(0, 5000));
        assertThrows(IllegalArgumentException.class, () -> new ActivityPrint(-1, 5000));
        assertThrows(IllegalArgumentException.class, () -> new ActivityPrint(-100, 5000));
    }

    @Test
    public void testConstructorWithInvalidMaxIdleTime() {
        assertThrows(IllegalArgumentException.class, () -> new ActivityPrint(10000, 0));
        assertThrows(IllegalArgumentException.class, () -> new ActivityPrint(10000, -1));
        assertThrows(IllegalArgumentException.class, () -> new ActivityPrint(10000, -100));
    }

    @Test
    public void testConstructorWithBothInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> new ActivityPrint(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ActivityPrint(-1, -1));
    }

    @Test
    public void testValueOfFactoryMethod() {
        ActivityPrint print = ActivityPrint.of(10000, 5000);

        assertNotNull(print);
        assertEquals(10000, print.getMaxLiveTime());
        assertEquals(5000, print.getMaxIdleTime());
    }

    @Test
    public void testValueOfWithInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> ActivityPrint.of(0, 5000));
        assertThrows(IllegalArgumentException.class, () -> ActivityPrint.of(10000, 0));
    }

    @Test
    public void testGetLiveTime() {
        ActivityPrint print = new ActivityPrint(12345, 6789);

        assertEquals(12345, print.getMaxLiveTime());
    }

    @Test
    public void testSetLiveTime() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        ActivityPrint result = print.setMaxLiveTime(15000);

        assertEquals(print, result); // returns this for chaining
        assertEquals(15000, print.getMaxLiveTime());
    }

    @Test
    public void testSetLiveTimeToZero() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        assertThrows(IllegalArgumentException.class, () -> print.setMaxLiveTime(0));
    }

    @Test
    public void testSetLiveTimeWithNegativeValue() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        assertThrows(IllegalArgumentException.class, () -> print.setMaxLiveTime(-1));
        assertThrows(IllegalArgumentException.class, () -> print.setMaxLiveTime(-100));
    }

    @Test
    public void testGetMaxIdleTime() {
        ActivityPrint print = new ActivityPrint(10000, 6789);

        assertEquals(6789, print.getMaxIdleTime());
    }

    @Test
    public void testSetMaxIdleTime() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        ActivityPrint result = print.setMaxIdleTime(7500);

        assertEquals(print, result); // returns this for chaining
        assertEquals(7500, print.getMaxIdleTime());
    }

    @Test
    public void testSetMaxIdleTimeToZero() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        assertThrows(IllegalArgumentException.class, () -> print.setMaxIdleTime(0));
    }

    @Test
    public void testSetMaxIdleTimeWithNegativeValue() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        assertThrows(IllegalArgumentException.class, () -> print.setMaxIdleTime(-1));
        assertThrows(IllegalArgumentException.class, () -> print.setMaxIdleTime(-100));
    }

    @Test
    public void testGetCreatedTime() {
        long beforeCreation = System.currentTimeMillis();
        ActivityPrint print = new ActivityPrint(10000, 5000);
        long afterCreation = System.currentTimeMillis();

        long createdTime = print.getCreatedTime();

        assertTrue(createdTime >= beforeCreation);
        assertTrue(createdTime <= afterCreation);
    }

    @Test
    public void testSetCreatedTime() {
        ActivityPrint print = new ActivityPrint(10000, 5000);
        long customTime = System.currentTimeMillis() - 100000;

        ActivityPrint result = print.setCreatedTime(customTime);

        assertEquals(customTime, print.getCreatedTime());
        assertEquals(print, result);
    }

    @Test
    public void testGetLastAccessTime() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        long lastAccessTime = print.getLastAccessTime();

        assertTrue(lastAccessTime > 0);
        // Initially, last access time should be equal to created time
        assertEquals(print.getCreatedTime(), lastAccessTime);
    }

    @Test
    public void testUpdateLastAccessTime() throws InterruptedException {
        ActivityPrint print = new ActivityPrint(10000, 5000);
        long initialAccessTime = print.getLastAccessTime();

        Thread.sleep(10);
        print.updateLastAccessTime();

        assertTrue(print.getLastAccessTime() > initialAccessTime);
    }

    @Test
    public void testUpdateLastAccessTimeMultipleTimes() throws InterruptedException {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        long firstAccessTime = print.getLastAccessTime();
        Thread.sleep(5);
        print.updateLastAccessTime();
        long secondAccessTime = print.getLastAccessTime();
        Thread.sleep(5);
        print.updateLastAccessTime();
        long thirdAccessTime = print.getLastAccessTime();

        assertTrue(secondAccessTime >= firstAccessTime);
        assertTrue(thirdAccessTime >= secondAccessTime);
    }

    @Test
    public void testGetAccessCount() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        assertEquals(0, print.getAccessCount());
    }

    @Test
    public void testUpdateAccessCount() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        assertEquals(0, print.getAccessCount());

        print.updateAccessCount();
        assertEquals(1, print.getAccessCount());

        print.updateAccessCount();
        assertEquals(2, print.getAccessCount());

        print.updateAccessCount();
        assertEquals(3, print.getAccessCount());
    }

    @Test
    public void testUpdateAccessCountMultipleTimes() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        for (int i = 0; i < 100; i++) {
            print.updateAccessCount();
        }

        assertEquals(100, print.getAccessCount());
    }

    @Test
    public void testUpdateAccessCountSaturatesInsteadOfOverflowing() throws Exception {
        final ActivityPrint print = new ActivityPrint(10000, 5000);
        final Field accessCount = ActivityPrint.class.getDeclaredField("accessCount");
        accessCount.setAccessible(true);
        accessCount.setInt(print, Integer.MAX_VALUE - 1);

        print.updateAccessCount();
        assertEquals(Integer.MAX_VALUE, print.getAccessCount());

        print.updateAccessCount();
        assertEquals(Integer.MAX_VALUE, print.getAccessCount());
    }

    @Test
    public void testGetExpirationTime() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        long expirationTime = print.getExpirationTime();

        assertTrue(expirationTime > 0);
        assertTrue(expirationTime >= print.getCreatedTime() + 10000);
    }

    @Test
    public void testGetExpirationTimeWithMaxLiveTime() {
        ActivityPrint print = new ActivityPrint(Long.MAX_VALUE, 5000);

        long expirationTime = print.getExpirationTime();

        assertEquals(Long.MAX_VALUE, expirationTime);
    }

    @Test
    public void testGetExpirationTimeWithOverflow() {
        ActivityPrint print = new ActivityPrint(Long.MAX_VALUE, 5000);
        print.setCreatedTime(1000);

        long expirationTime = print.getExpirationTime();

        assertEquals(Long.MAX_VALUE, expirationTime);
    }

    @Test
    public void testGetExpirationTimeBeforeEpochDoesNotFalseSaturate() {
        ActivityPrint print = new ActivityPrint(10, 5000);
        print.setCreatedTime(-1);

        assertEquals(9, print.getExpirationTime());
    }

    @Test
    public void testIsExpiredInitially() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        assertFalse(print.isExpired());
    }

    @Test
    public void testIsExpiredWithOldCreatedTime() {
        ActivityPrint print = new ActivityPrint(1000, 5000);
        print.setCreatedTime(System.currentTimeMillis() - 2000);

        assertTrue(print.isExpired());
    }

    @Test
    public void testIsExpiredHandlesElapsedTimeOverflow() {
        ActivityPrint print = new ActivityPrint(1, Long.MAX_VALUE);
        print.setCreatedTime(Long.MIN_VALUE);

        assertTrue(print.isExpired());
    }

    @Test
    public void testIsExpiredWithVeryShortLiveTime() throws InterruptedException {
        ActivityPrint print = new ActivityPrint(1, 5000);

        Thread.sleep(10);

        assertTrue(print.isExpired());
    }

    @Test
    public void testIsExpiredWithVeryShortMaxIdleTime() throws InterruptedException {
        ActivityPrint print = new ActivityPrint(10000, 1);

        Thread.sleep(10);

        assertTrue(print.isExpired());
    }

    @Test
    public void testIsExpiredAfterIdleTimeExceeded() throws InterruptedException {
        ActivityPrint print = new ActivityPrint(10000, 1);
        print.updateLastAccessTime();

        Thread.sleep(10);

        assertTrue(print.isExpired());
    }

    @Test
    public void testIsExpiredAfterAccessUpdate() throws ReflectiveOperationException {
        final ActivityPrint print = new ActivityPrint(Long.MAX_VALUE, 60_000);
        final Field lastAccess = ActivityPrint.class.getDeclaredField("lastAccessTime");
        lastAccess.setAccessible(true);
        // Simulate an idle entry without depending on how long the scheduler suspends this test.
        lastAccess.setLong(print, print.getCreatedTime() - 120_000);
        assertTrue(print.isExpired());

        print.updateLastAccessTime();
        assertFalse(print.isExpired());
    }

    @Test
    public void testIsExpiredByLiveTime() throws InterruptedException {
        ActivityPrint shortLivedPrint = new ActivityPrint(50, 1000);
        assertFalse(shortLivedPrint.isExpired());
        Thread.sleep(60);
        assertTrue(shortLivedPrint.isExpired());
    }

    @Test
    public void testIsExpiredByIdleTime() throws InterruptedException {
        ActivityPrint shortIdlePrint = new ActivityPrint(1000, 50);
        assertFalse(shortIdlePrint.isExpired());
        Thread.sleep(60);
        assertTrue(shortIdlePrint.isExpired());
    }

    @Test
    public void testCloneIsIndependent() {
        ActivityPrint original = new ActivityPrint(10000, 5000);
        ActivityPrint cloned = original.clone();

        original.updateAccessCount();
        original.setMaxLiveTime(15000);

        assertEquals(1, original.getAccessCount());
        assertEquals(0, cloned.getAccessCount());
        assertEquals(15000, original.getMaxLiveTime());
        assertEquals(10000, cloned.getMaxLiveTime());
    }

    @Test
    public void testClone() {
        ActivityPrint original = new ActivityPrint(10000, 5000);
        original.updateAccessCount();
        original.updateAccessCount();

        ActivityPrint cloned = original.clone();

        assertNotNull(cloned);
        assertEquals(original.getMaxLiveTime(), cloned.getMaxLiveTime());
        assertEquals(original.getMaxIdleTime(), cloned.getMaxIdleTime());
        assertEquals(original.getCreatedTime(), cloned.getCreatedTime());
        assertEquals(original.getLastAccessTime(), cloned.getLastAccessTime());
        assertEquals(original.getAccessCount(), cloned.getAccessCount());
    }

    @Test
    public void testCloneCovariantReturnTypeAndNeverNull() {
        ActivityPrint original = new ActivityPrint(10000, 5000);

        // Covariant return: clone() now returns ActivityPrint directly, no cast needed.
        ActivityPrint cloned = original.clone();

        // clone() must never return null (an impossible CloneNotSupportedException becomes AssertionError).
        assertNotNull(cloned);
        assertNotSame(original, cloned);
        assertEquals(original, cloned);
    }

    @Test
    public void testHashCode() {
        ActivityPrint print1 = new ActivityPrint(10000, 5000);
        ActivityPrint print2 = new ActivityPrint(10000, 5000);

        // Hash codes might be different due to different creation times
        assertNotNull(Integer.valueOf(print1.hashCode()));
        assertNotNull(Integer.valueOf(print2.hashCode()));
    }

    @Test
    public void testEquals() {
        ActivityPrint print1 = new ActivityPrint(10000, 5000);
        ActivityPrint print2 = print1.clone();

        assertTrue(print1.equals(print2));
        assertTrue(print2.equals(print1));
    }

    @Test
    public void testEqualsWithDifferentAccessCount() {
        ActivityPrint print1 = new ActivityPrint(10000, 5000);
        ActivityPrint print2 = print1.clone();

        print2.updateAccessCount();

        assertFalse(print1.equals(print2));
    }

    @Test
    public void testEqualsWithDifferentLiveTime() {
        ActivityPrint print1 = new ActivityPrint(10000, 5000);
        ActivityPrint print2 = print1.clone();

        print2.setMaxLiveTime(15000);

        assertFalse(print1.equals(print2));
    }

    @Test
    public void testEqualsWithDifferentClass() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        assertFalse(print.equals("not an ActivityPrint"));
    }

    @Test
    public void testEqualsSameObject() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        assertTrue(print.equals(print));
    }

    @Test
    public void testEqualsWithNull() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        assertFalse(print.equals(null));
    }

    @Test
    public void testToString() {
        ActivityPrint print = new ActivityPrint(10000, 5000);
        print.updateAccessCount();

        String str = print.toString();

        assertNotNull(str);
        assertTrue(str.contains("createdTime"));
        assertTrue(str.contains("maxLiveTime="), str); // matches getMaxLiveTime(), like maxIdleTime=/getMaxIdleTime()
        assertTrue(str.contains("maxIdleTime"));
        assertTrue(str.contains("lastAccessTime"));
        assertTrue(str.contains("accessCount"));
    }

    @Test
    public void testToStringWithDifferentValues() {
        ActivityPrint print = new ActivityPrint(12345, 6789);
        print.setCreatedTime(1000000);
        print.updateAccessCount();
        print.updateAccessCount();
        print.updateAccessCount();

        String str = print.toString();

        assertNotNull(str);
        assertTrue(str.contains("12345"));
        assertTrue(str.contains("6789"));

        // Every key matches its accessor: maxLiveTime=/getMaxLiveTime() as maxIdleTime=/getMaxIdleTime() does.
        assertTrue(str.contains("maxLiveTime=" + print.getMaxLiveTime()), str);
        assertTrue(str.contains("maxIdleTime=" + print.getMaxIdleTime()), str);
    }

    @Test
    public void testChainingSetter() {
        ActivityPrint print = new ActivityPrint(10000, 5000);

        ActivityPrint result = print.setMaxLiveTime(15000).setMaxIdleTime(7500);

        assertEquals(print, result);
        assertEquals(15000, print.getMaxLiveTime());
        assertEquals(7500, print.getMaxIdleTime());
    }

    @Test
    public void testDeserializationRejectsCorruptedInvariants() throws Exception {
        final ActivityPrint valid = new ActivityPrint(10000, 5000);
        valid.updateAccessCount();
        assertEquals(valid, roundTrip(valid));

        for (final String fieldName : new String[] { "liveTime", "maxIdleTime", "accessCount" }) {
            final ActivityPrint corrupted = new ActivityPrint(10000, 5000);
            final Field field = ActivityPrint.class.getDeclaredField(fieldName);
            field.setAccessible(true);
            if ("accessCount".equals(fieldName)) {
                field.setInt(corrupted, -1);
            } else {
                field.setLong(corrupted, 0L);
            }
            assertThrows(InvalidObjectException.class, () -> roundTrip(corrupted), fieldName);
        }

        // Negative times are rejected like zero.
        for (final String fieldName : new String[] { "liveTime", "maxIdleTime" }) {
            final ActivityPrint corrupted = new ActivityPrint(10000, 5000);
            final Field field = ActivityPrint.class.getDeclaredField(fieldName);
            field.setAccessible(true);
            field.setLong(corrupted, -5L);
            assertThrows(InvalidObjectException.class, () -> roundTrip(corrupted), fieldName + "=-5");
        }
    }

    private static ActivityPrint roundTrip(final ActivityPrint print) throws Exception {
        final ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(print);
        }
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            return (ActivityPrint) ois.readObject();
        }
    }

}
