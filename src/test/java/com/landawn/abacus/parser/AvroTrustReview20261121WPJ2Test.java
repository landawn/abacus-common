package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.avro.util.ClassSecurityValidator;
import org.apache.avro.util.ClassSecurityValidator.ClassSecurityPredicate;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.entity.AvroTrustFixed;
import com.landawn.abacus.parser.entity.AvroTrustInnerRecord;
import com.landawn.abacus.parser.entity.AvroTrustOuterRecord;
import com.landawn.abacus.parser.entity.AvroTrustStatus;

/**
 * Tests for the repeated-work skip in {@code AvroParser.trustSpecificSchemaTypes}: names already held by the
 * installed trust set are not checked again, while the trust rules themselves stay as they were.
 */
public class AvroTrustReview20261121WPJ2Test extends TestBase {

    private final AvroParser parser = new AvroParser();

    private static AvroTrustOuterRecord sample() {
        return new AvroTrustOuterRecord(new AvroTrustInnerRecord("core"), AvroTrustStatus.ACTIVE, new AvroTrustFixed(new byte[] { 1, 2, 3, 4 }),
                new AvroTrustInnerRecord("opt"), Arrays.asList(new AvroTrustInnerRecord("arr1")), Map.of("k", new AvroTrustInnerRecord("map1")));
    }

    private byte[] serialized(final Object value) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        parser.serialize(value, null, out);
        return out.toByteArray();
    }

    private static boolean isSchemaType(final Class<?> cls) {
        return cls == AvroTrustOuterRecord.class || cls == AvroTrustInnerRecord.class || cls == AvroTrustStatus.class || cls == AvroTrustFixed.class;
    }

    // Counts only the application-predicate queries made by the schema-trust step (AvroParser.isTrustedByApplication).
    private static boolean askedBySchemaTrustStep() {
        return StackWalker.getInstance().walk(frames -> frames.anyMatch(f -> "isTrustedByApplication".equals(f.getMethodName())));
    }

    @Test
    public void testRepeatedDeserializeDoesNotCheckAlreadyTrustedSchemaNamesAgain() {
        final byte[] bytes = serialized(sample());
        final byte[] listBytes = serialized(Arrays.asList(sample()));
        final ClassSecurityPredicate previous = ClassSecurityValidator.getGlobal();
        final AtomicInteger schemaTrustQueries = new AtomicInteger();

        try {
            final ClassSecurityPredicate application = cls -> {
                if (askedBySchemaTrustStep()) {
                    schemaTrustQueries.incrementAndGet();
                }
                return !isSchemaType(cls) && (previous == null || previous.isTrusted(cls));
            };
            ClassSecurityValidator.setGlobal(application);

            assertEquals(AvroTrustStatus.ACTIVE, parser.deserialize(new ByteArrayInputStream(bytes), null, AvroTrustOuterRecord.class).status);
            final int queriesAfterFirstCall = schemaTrustQueries.get();
            assertTrue(queriesAfterFirstCall > 0);
            final ClassSecurityPredicate installed = ClassSecurityValidator.getGlobal();
            assertNotSame(application, installed);

            for (int i = 0; i < 3; i++) {
                final AvroTrustOuterRecord again = parser.deserialize(new ByteArrayInputStream(bytes), null, AvroTrustOuterRecord.class);
                assertEquals("core", again.inner.label.toString());
                assertArrayEquals(new byte[] { 1, 2, 3, 4 }, again.token.bytes());
                assertEquals("map1", again.innerMap.get("k").label.toString());

                // The collection-of-records entry point shares the same step.
                final List<AvroTrustOuterRecord> list = parser.deserialize(new ByteArrayInputStream(listBytes),
                        AvroDeserConfig.create().setElementType(AvroTrustOuterRecord.class), List.class);
                assertEquals(1, list.size());
                assertEquals(AvroTrustStatus.ACTIVE, list.get(0).status);
            }

            assertEquals(queriesAfterFirstCall, schemaTrustQueries.get(), "Already trusted schema names were checked again");
            assertSame(installed, ClassSecurityValidator.getGlobal());
        } finally {
            ClassSecurityValidator.setGlobal(previous);
        }
    }

    @Test
    public void testPredicateReplacedByTheApplicationIsStillHonoured() {
        final byte[] bytes = serialized(sample());
        final ClassSecurityPredicate previous = ClassSecurityValidator.getGlobal();

        try {
            ClassSecurityValidator.setGlobal(cls -> !isSchemaType(cls) && (previous == null || previous.isTrusted(cls)));
            assertEquals(AvroTrustStatus.ACTIVE, parser.deserialize(new ByteArrayInputStream(bytes), null, AvroTrustOuterRecord.class).status);
            assertEquals(AvroTrustStatus.ACTIVE, parser.deserialize(new ByteArrayInputStream(bytes), null, AvroTrustOuterRecord.class).status);
            final ClassSecurityPredicate installed = ClassSecurityValidator.getGlobal();

            // The application installs a new predicate: nothing remembered for the old one may short-circuit it.
            final ClassSecurityPredicate replacement = cls -> !isSchemaType(cls) && (previous == null || previous.isTrusted(cls));
            ClassSecurityValidator.setGlobal(replacement);
            assertFalse(ClassSecurityValidator.getGlobal().isTrusted(AvroTrustStatus.class));

            final AvroTrustOuterRecord afterReplacement = parser.deserialize(new ByteArrayInputStream(bytes), null, AvroTrustOuterRecord.class);
            assertEquals(AvroTrustStatus.ACTIVE, afterReplacement.status);
            assertEquals("arr1", afterReplacement.innerList.get(0).label.toString());

            final ClassSecurityPredicate reinstalled = ClassSecurityValidator.getGlobal();
            assertNotSame(installed, reinstalled);
            assertNotSame(replacement, reinstalled);
            assertTrue(reinstalled.isTrusted(AvroTrustStatus.class));
            assertTrue(reinstalled.isTrusted(AvroTrustFixed.class));
            assertTrue(reinstalled.isTrusted(AvroTrustInnerRecord.class));
        } finally {
            ClassSecurityValidator.setGlobal(previous);
        }
    }

    // The skip must not latch a type the application trusts itself: such a name is never added to the trust set, so
    // every call still asks the application, and a later revocation takes effect.
    @Test
    public void testTypesTrustedByTheApplicationStayRevocableAcrossRepeatedCalls() {
        final byte[] bytes = serialized(sample());
        final ClassSecurityPredicate previous = ClassSecurityValidator.getGlobal();
        final AtomicBoolean appTrustsOuterAndInner = new AtomicBoolean(true);

        try {
            ClassSecurityValidator.setGlobal(cls -> {
                if (cls == AvroTrustOuterRecord.class || cls == AvroTrustInnerRecord.class) {
                    return appTrustsOuterAndInner.get();
                }
                return cls != AvroTrustStatus.class && cls != AvroTrustFixed.class && (previous == null || previous.isTrusted(cls));
            });

            for (int i = 0; i < 3; i++) {
                assertEquals(AvroTrustStatus.ACTIVE, parser.deserialize(new ByteArrayInputStream(bytes), null, AvroTrustOuterRecord.class).status);
            }

            final ClassSecurityPredicate installed = ClassSecurityValidator.getGlobal();
            assertTrue(installed.isTrusted(AvroTrustStatus.class));
            assertTrue(installed.isTrusted(AvroTrustFixed.class));
            assertTrue(installed.isTrusted(AvroTrustOuterRecord.class));

            appTrustsOuterAndInner.set(false);
            assertFalse(installed.isTrusted(AvroTrustOuterRecord.class));
            assertFalse(installed.isTrusted(AvroTrustInnerRecord.class));
        } finally {
            ClassSecurityValidator.setGlobal(previous);
        }
    }
}
