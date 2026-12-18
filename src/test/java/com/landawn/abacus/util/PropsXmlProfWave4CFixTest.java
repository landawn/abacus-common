package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Filter;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import javax.sql.DataSource;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.SAXParser;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import javax.xml.stream.util.StreamReaderDelegate;

import org.json.JSONException;
import org.json.JSONPropertyName;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.ThrowingConsumer;
import org.junit.jupiter.api.io.TempDir;

import com.alibaba.fastjson2.JSONReader;
import com.alibaba.fastjson2.reader.ObjectReaderProvider;
import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.UncheckedIOException;

import jakarta.xml.bind.annotation.XmlRootElement;
import testfixtures.entity.ObjectFactory;
import testfixtures.entity.PersonsType;

@Tag("unit")
public class PropsXmlProfWave4CFixTest extends TestBase {

    @TempDir
    Path tempDir;

    @BeforeEach
    public void setUpAutoRefreshState() {
        PropertiesUtil.stopAllAutoRefresh();
    }

    @AfterEach
    public void tearDownAutoRefreshState() {
        PropertiesUtil.stopAllAutoRefresh();
        PausedAutoRefreshProperties.onPut = null;
    }

    // -------------------------------------------------------------------------
    // #111 FastJson.readFloatingPoint preserves fieldType for custom ObjectReaders
    // -------------------------------------------------------------------------

    @Test
    public void testFastJsonCustomFloatingPointReaderReceivesTargetFieldType() {
        for (final Class<?> target : List.of(Double.class, double.class, Float.class, float.class)) {
            final AtomicReference<Type> capturedType = new AtomicReference<>();
            final ObjectReaderProvider provider = new ObjectReaderProvider();
            provider.register(target, (reader, fieldType, fieldName, features) -> {
                capturedType.set(fieldType);
                final Number num = reader.isString() ? Double.valueOf(reader.readString()) : reader.readDouble();
                return (target == Float.class || target == float.class) ? Float.valueOf(num.floatValue()) : Double.valueOf(num.doubleValue());
            });
            final JSONReader.Context context = new JSONReader.Context(provider);

            capturedType.set(null);
            final Object numericResult = FastJson.fromJson("12.5", target, context);
            assertSame(target, capturedType.get(), "numeric input should pass fieldType for " + target);
            assertEquals(12.5d, ((Number) numericResult).doubleValue(), 0.0001d);

            capturedType.set(null);
            final Object stringResult = FastJson.fromJson("\"12.5\"", target, context);
            assertSame(target, capturedType.get(), "quoted input should pass fieldType for " + target);
            assertEquals(12.5d, ((Number) stringResult).doubleValue(), 0.0001d);

            capturedType.set(null);
            final Object readerResult = FastJson.fromJson(new StringReader("7.25"), (Type) target, context);
            assertSame(target, capturedType.get(), "Reader input should pass fieldType for " + target);
            assertEquals(7.25d, ((Number) readerResult).doubleValue(), 0.0001d);
        }
    }

    // -------------------------------------------------------------------------
    // #112 FastJson.checkExponent handles '/' and multiple '.' under IgnoreCheckClose
    // -------------------------------------------------------------------------

    @Test
    public void testFastJsonCheckExponentTrailingSlashAndMultipleDotsUnderIgnoreCheckClose() {
        final JSONReader.Context ignoreCloseCtx = new JSONReader.Context(JSONReader.Feature.IgnoreCheckClose);

        for (final Class<?> target : List.of(Double.class, double.class, Float.class, float.class)) {
            assertEquals(1.0d, ((Number) FastJson.fromJson("1/2", target, JSONReader.Feature.IgnoreCheckClose)).doubleValue(), 0.0001d);
            assertEquals(1.0d, ((Number) FastJson.fromJson("1/", target, JSONReader.Feature.IgnoreCheckClose)).doubleValue(), 0.0001d);
            assertEquals(1.0d, ((Number) FastJson.fromJson(new StringReader("1/2"), target, JSONReader.Feature.IgnoreCheckClose)).doubleValue(), 0.0001d);
            assertEquals(1.0d, ((Number) FastJson.fromJson("1/2", target, ignoreCloseCtx)).doubleValue(), 0.0001d);

            assertEquals(1.2d, ((Number) FastJson.fromJson("1.2.e", target, JSONReader.Feature.IgnoreCheckClose)).doubleValue(), 0.0001d);
            assertEquals(1.0d, ((Number) FastJson.fromJson("1..e", target, JSONReader.Feature.IgnoreCheckClose)).doubleValue(), 0.0001d);
            assertEquals(0.5d, ((Number) FastJson.fromJson(".5.e", target, JSONReader.Feature.IgnoreCheckClose)).doubleValue(), 0.0001d);
            assertEquals(1.2d, ((Number) FastJson.fromJson(new StringReader("1.2.e"), target, JSONReader.Feature.IgnoreCheckClose)).doubleValue(), 0.0001d);

            // Without IgnoreCheckClose, trailing non-whitespace content is still rejected.
            assertThrows(com.alibaba.fastjson2.JSONException.class, () -> FastJson.fromJson("1/2", target));
            assertThrows(com.alibaba.fastjson2.JSONException.class, () -> FastJson.fromJson("1/", target));
            assertThrows(com.alibaba.fastjson2.JSONException.class, () -> FastJson.fromJson("1.2.e", target));
            assertThrows(com.alibaba.fastjson2.JSONException.class, () -> FastJson.fromJson("1..e", target));

            // Real missing exponent digits are still rejected even with IgnoreCheckClose.
            for (final String bad : List.of("1e", "1.2e", ".5e", "1e/", "1e+/")) {
                assertThrows(com.alibaba.fastjson2.JSONException.class, () -> FastJson.fromJson(bad, target, JSONReader.Feature.IgnoreCheckClose),
                        "expected missing-exponent failure for " + bad + " -> " + target);
            }
        }
    }

    // -------------------------------------------------------------------------
    // #119 JsonUtil duplicate key detection for getter vs @JSONPropertyName non-getter
    // -------------------------------------------------------------------------

    public static final class GetterAndAnnotatedValueBean {
        public String getValue() {
            return "fromGetter";
        }

        @JSONPropertyName("value")
        public String value() {
            return "fromAnnotatedMethod";
        }
    }

    public static final class IsGetterAndAnnotatedActiveBean {
        public boolean isActive() {
            return true;
        }

        @JSONPropertyName("active")
        public boolean active() {
            return false;
        }
    }

    public static final class GetAndIsSamePropertyBean {
        public boolean getFlag() {
            return true;
        }

        public boolean isFlag() {
            return true;
        }

        @JSONPropertyName("label")
        public String getName() {
            return "ok";
        }
    }

    @Test
    public void testJsonUtilRejectsGetterCollisionWithAnnotatedSameNamedMethod() {
        assertThrows(JSONException.class, () -> JsonUtil.wrap(List.of(new GetterAndAnnotatedValueBean())));
        assertThrows(JSONException.class, () -> JsonUtil.wrap(Map.of("item", new GetterAndAnnotatedValueBean())));
        assertThrows(JSONException.class, () -> JsonUtil.wrap(List.of(new IsGetterAndAnnotatedActiveBean())));

        // A getX()/isX() pair still describes one property and remains allowed.
        final var wrapped = assertDoesNotThrow(() -> JsonUtil.wrap(List.of(new GetAndIsSamePropertyBean())));
        assertEquals(1, wrapped.length());
        assertEquals("ok", wrapped.getJSONObject(0).getString("label"));
        assertTrue(wrapped.getJSONObject(0).getBoolean("flag"));
    }

    // -------------------------------------------------------------------------
    // #125 Profiler.MultiLoopsStatistics.writeResult throws NPE on null failure entry
    // -------------------------------------------------------------------------

    @Test
    public void testProfilerWriteResultThrowsNpeOnNullFailureEntry() {
        final Profiler.MultiLoopsStatistics subclassWithNullFailure = new Profiler.MultiLoopsStatistics(0, 10, 0, 10_000_000L, 1,
                List.of(singleLoop("op", 1.0))) {
            @Override
            public List<Profiler.MethodStatistics> getAllFailedMethodStatisticsList() {
                return Collections.singletonList(null);
            }
        };

        assertThrows(NullPointerException.class, () -> subclassWithNullFailure.writeResult(new StringWriter()));
        assertThrows(NullPointerException.class, () -> subclassWithNullFailure.writeResult(new ByteArrayOutputStream()));
        assertThrows(NullPointerException.class, () -> subclassWithNullFailure.writeHtmlResult(new StringWriter()));
        assertThrows(NullPointerException.class, () -> subclassWithNullFailure.writeXmlResult(new StringWriter()));

        final Profiler.LoopStatistics customLoopWithNullFailure = new Profiler.SingleLoopStatistics(0, 10, 0, 10_000_000L, List.of(methodSample("op", 1.0))) {
            @Override
            public List<Profiler.MethodStatistics> getAllFailedMethodStatisticsList() {
                return Collections.singletonList(null);
            }
        };
        final Profiler.MultiLoopsStatistics multiWithCustomLoop = new Profiler.MultiLoopsStatistics(0, 10, 0, 10_000_000L, 1,
                List.of(customLoopWithNullFailure));

        assertThrows(NullPointerException.class, () -> multiWithCustomLoop.writeResult(new StringWriter()));
        assertThrows(NullPointerException.class, () -> multiWithCustomLoop.writeHtmlResult(new StringWriter()));
        assertThrows(NullPointerException.class, () -> multiWithCustomLoop.writeXmlResult(new StringWriter()));
    }

    // -------------------------------------------------------------------------
    // #126 PropertiesUtil.validateXmlElementName & XML syntax charset validation
    // -------------------------------------------------------------------------

    @Test
    public void testPropertiesUtilStoreToXmlRejectsCharsetsLackingAsciiNamesOrXmlSyntax() throws IOException {
        final Properties<String, String> props = new Properties<String, String>().set("name", "value");
        final Properties<String, String> empty = new Properties<>();
        int checkedCharsets = 0;

        for (final String charsetName : List.of("x-MacSymbol", "x-MacDingbat", "x-IBM834", "x-IBM300", "x-JIS0208", "JIS_X0212-1990")) {
            if (!Charset.isSupported(charsetName)) {
                continue;
            }
            final Charset charset = Charset.forName(charsetName);
            if (!charset.canEncode()) {
                continue;
            }
            checkedCharsets++;

            final ByteArrayOutputStream rootBytes = new ByteArrayOutputStream();
            try (var writer = new OutputStreamWriter(rootBytes, charset)) {
                assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(props, "config", false, writer),
                        "ASCII root name should be rejected for " + charsetName);
                writer.flush();
                assertEquals(0, rootBytes.size(), "Nothing should be written on rejection for " + charsetName);
            }

            final ByteArrayOutputStream propBytes = new ByteArrayOutputStream();
            try (var writer = new OutputStreamWriter(propBytes, charset)) {
                assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(props, "_1", false, writer),
                        "ASCII property name or XML syntax should be rejected for " + charsetName);
                writer.flush();
                assertEquals(0, propBytes.size(), "Nothing should be written on property rejection for " + charsetName);
            }

            final ByteArrayOutputStream syntaxBytes = new ByteArrayOutputStream();
            try (var writer = new OutputStreamWriter(syntaxBytes, charset)) {
                assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(empty, "_1", false, writer),
                        "XML syntax/prolog should be rejected for " + charsetName);
                writer.flush();
                assertEquals(0, syntaxBytes.size(), "Nothing should be written on syntax rejection for " + charsetName);
            }
        }

        assertTrue(checkedCharsets > 0, "Expected at least one non-ASCII-preserving JDK charset to be available");

        // Legacy encodings that do preserve ASCII XML syntax (e.g. IBM864, Shift_JIS) continue to work.
        for (final String supportedName : List.of("IBM864", "Shift_JIS")) {
            if (!Charset.isSupported(supportedName)) {
                continue;
            }
            final Charset charset = Charset.forName(supportedName);
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (var writer = new OutputStreamWriter(out, charset.newEncoder())) {
                PropertiesUtil.storeToXml(props, "config", true, writer);
            }
            assertEquals(props, PropertiesUtil.loadFromXml(new StringReader(out.toString(charset))), supportedName);
        }
    }

    // -------------------------------------------------------------------------
    // #186 & #315 Properties.toString() holds synchronized backing map lock + Map overrides
    // -------------------------------------------------------------------------

    @Test
    public void testPropertiesToStringHoldsSynchronizedBackingMapLockAndHandlesSelfRef() {
        final Map<String, Object> backing = Collections.synchronizedMap(new LinkedHashMap<>());
        final Properties<String, Object> props = new Properties<>(backing);
        final AtomicBoolean heldLockDuringRender = new AtomicBoolean();
        backing.put("probe", new Object() {
            @Override
            public String toString() {
                heldLockDuringRender.set(Thread.holdsLock(backing));
                return "ok";
            }
        });
        props.put("self", props);

        final String rendered = props.toString();
        assertTrue(heldLockDuringRender.get(), "Properties.toString() must hold the synchronized backing map's mutex");
        assertEquals("{probe=ok, self=(this Map)}", rendered);

        final Properties<String, Object> emptySync = new Properties<>(Collections.synchronizedMap(new LinkedHashMap<>()));
        assertEquals("{}", emptySync.toString());

        // Verify the six newly documented Map overrides preserve backing-map locking too.
        final Map<String, Integer> syncInts = Collections.synchronizedMap(new LinkedHashMap<>());
        syncInts.put("a", 1);
        final Properties<String, Integer> intProps = new Properties<>(syncInts);
        intProps.forEach((k, v) -> assertTrue(Thread.holdsLock(syncInts)));
        intProps.replaceAll((k, v) -> {
            assertTrue(Thread.holdsLock(syncInts));
            return v + 1;
        });
        assertEquals(10, intProps.computeIfAbsent("b", k -> {
            assertTrue(Thread.holdsLock(syncInts));
            return 10;
        }));
        assertEquals(20, intProps.computeIfPresent("b", (k, v) -> {
            assertTrue(Thread.holdsLock(syncInts));
            return v * 2;
        }));
        assertEquals(21, intProps.compute("b", (k, v) -> {
            assertTrue(Thread.holdsLock(syncInts));
            return v + 1;
        }));
        assertEquals(25, intProps.merge("b", 4, (left, right) -> {
            assertTrue(Thread.holdsLock(syncInts));
            return left + right;
        }));
    }

    // -------------------------------------------------------------------------
    // #187 PropertiesUtil.xmlToJava rejects empty type="" on nested elements
    // -------------------------------------------------------------------------

    @Test
    public void testPropertiesUtilXmlToJavaRejectsEmptyTypeAttributeOnNestedElement() {
        final Path srcDir = tempDir.resolve("xml-to-java-empty-type");

        assertThrows(IllegalArgumentException.class,
                () -> PropertiesUtil.xmlToJava("<root><section type=\"\"><k>v</k></section></root>", srcDir.toString(), "testpkg", "EmptyNestedType", false));
        assertFalse(Files.exists(srcDir.resolve("testpkg").resolve("EmptyNestedType.java")));

        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.xmlToJava("<root><section type=\"   \"><k>v</k></section></root>", srcDir.toString(),
                "testpkg", "BlankNestedType", false));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesUtil.xmlToJava("<root><section type=\"\">text</section></root>", srcDir.toString(), "testpkg", "EmptyTextType", false));

        // Absent type attribute on a nested element still generates a nested class.
        assertDoesNotThrow(() -> PropertiesUtil.xmlToJava("<root><section><k>v</k></section></root>", srcDir.toString(), "testpkg", "ValidNestedType", false));
        assertTrue(Files.exists(srcDir.resolve("testpkg").resolve("ValidNestedType.java")));
    }

    // -------------------------------------------------------------------------
    // #210 DataSourceUtil.releaseConnection failing logger on Spring branch
    // -------------------------------------------------------------------------

    @Test
    public void testDataSourceUtilReleaseConnectionFailingLoggerOnSpringBranch() throws Throwable {
        final SQLException closeFailure = new SQLException("spring close failed");

        // 1. RuntimeException from logging backend is swallowed on Spring release failure.
        withFailedLogging(DataSourceUtil.class,
                record -> record.getThrown() == closeFailure && record.getMessage() != null && record.getMessage().contains("Failed to release Connection"),
                new IllegalStateException("logger runtime failure"), isolated -> {
                    final Field isInSpringField = isolated.getDeclaredField("isInSpring");
                    isInSpringField.setAccessible(true);
                    assertTrue((boolean) isInSpringField.get(null), "Spring must be active in isolated loader");

                    final DataSource ds = mock(DataSource.class);
                    final Connection conn = mock(Connection.class);
                    doThrow(closeFailure).when(conn).close();

                    isolated.getMethod("releaseConnection", Connection.class, DataSource.class).invoke(null, conn, ds);
                    verify(conn).close();
                    assertTrue((boolean) isInSpringField.get(null), "SQLException must not disable Spring delegation");
                });

        // 2. Error from logging backend is rethrown on Spring release failure.
        final AssertionError loggerError = new AssertionError("logger fatal error");
        withFailedLogging(DataSourceUtil.class,
                record -> record.getThrown() == closeFailure && record.getMessage() != null && record.getMessage().contains("Failed to release Connection"),
                loggerError, isolated -> {
                    final Field isInSpringField = isolated.getDeclaredField("isInSpring");
                    isInSpringField.setAccessible(true);
                    assertTrue((boolean) isInSpringField.get(null), "Spring must be active in isolated loader");

                    final DataSource ds = mock(DataSource.class);
                    final Connection conn = mock(Connection.class);
                    doThrow(closeFailure).when(conn).close();

                    final Method release = isolated.getMethod("releaseConnection", Connection.class, DataSource.class);
                    assertSame(loggerError, assertThrows(InvocationTargetException.class, () -> release.invoke(null, conn, ds)).getCause());
                    verify(conn).close();
                    assertTrue((boolean) isInSpringField.get(null), "Logging Error must not disable Spring delegation");
                });
    }

    // -------------------------------------------------------------------------
    // #370 DataSourceUtil.closeQuietly(ResultSet, boolean, boolean) deferred lookup logging Error
    // -------------------------------------------------------------------------

    @Test
    public void testDataSourceUtilCloseQuietlyDefersLookupLoggingErrorUntilResourcesClosed() throws Throwable {
        final SQLException stmtLookupFailure = new SQLException("getStatement failed");
        final AssertionError loggerError1 = new AssertionError("stmt lookup logger error");
        final AssertionError rsCloseError1 = new AssertionError("rs close error");

        withFailedLogging(DataSourceUtil.class, record -> record.getThrown() == stmtLookupFailure, loggerError1, isolated -> {
            final ResultSet rs = mock(ResultSet.class);
            when(rs.getStatement()).thenThrow(stmtLookupFailure);
            doThrow(rsCloseError1).when(rs).close();

            final Method closeQuietly = isolated.getMethod("closeQuietly", ResultSet.class, boolean.class, boolean.class);
            final Throwable thrown = assertThrows(InvocationTargetException.class, () -> closeQuietly.invoke(null, rs, true, true)).getCause();
            assertSame(loggerError1, thrown);
            assertArrayEquals(new Throwable[] { rsCloseError1 }, loggerError1.getSuppressed());
            verify(rs).close();
        });

        final SQLException connLookupFailure = new SQLException("getConnection failed");
        final AssertionError loggerError2 = new AssertionError("conn lookup logger error");
        final AssertionError rsCloseError2 = new AssertionError("rs close error 2");
        final AssertionError stmtCloseError2 = new AssertionError("stmt close error 2");

        withFailedLogging(DataSourceUtil.class, record -> record.getThrown() == connLookupFailure, loggerError2, isolated -> {
            final ResultSet rs = mock(ResultSet.class);
            final Statement stmt = mock(Statement.class);
            when(rs.getStatement()).thenReturn(stmt);
            when(stmt.getConnection()).thenThrow(connLookupFailure);
            doThrow(rsCloseError2).when(rs).close();
            doThrow(stmtCloseError2).when(stmt).close();

            final Method closeQuietly = isolated.getMethod("closeQuietly", ResultSet.class, boolean.class, boolean.class);
            final Throwable thrown = assertThrows(InvocationTargetException.class, () -> closeQuietly.invoke(null, rs, true, true)).getCause();
            assertSame(loggerError2, thrown);
            assertArrayEquals(new Throwable[] { rsCloseError2, stmtCloseError2 }, loggerError2.getSuppressed());
            verify(rs).close();
            verify(stmt).close();
        });
    }

    // -------------------------------------------------------------------------
    // #229, #246, #376 Median bugs, throws clauses, and failure paths
    // -------------------------------------------------------------------------

    @Test
    public void testMedianOfRunsThrowsIllegalArgumentWhenEvenLengthRunsEndAtMidpoint() {
        // Single-run midpoint truncation: sumOfOccurrences reports 20 (> 8 * 2 distinct), entrySet yields 10 (= 20 / 2).
        final Map<Integer, MutableInt> singleRunBacking = new LinkedHashMap<>() {
            @Override
            public Set<Map.Entry<Integer, MutableInt>> entrySet() {
                final Map<Integer, MutableInt> shrunk = new LinkedHashMap<>();
                shrunk.put(1, MutableInt.of(10));
                return shrunk.entrySet();
            }
        };
        final Multiset<Integer> singleRunShrunk = new Multiset<>(() -> singleRunBacking);
        singleRunShrunk.add(1, 10);
        singleRunShrunk.add(2, 10);

        final IllegalArgumentException ex1 = assertThrows(IllegalArgumentException.class, () -> Median.of(singleRunShrunk));
        assertTrue(ex1.getMessage().contains("yielded too few occurrences"), ex1.getMessage());

        // Multi-run midpoint truncation: sumOfOccurrences reports 20, entrySet yields 4 + 6 = 10 (= 20 / 2).
        final Map<Integer, MutableInt> multiRunBacking = new LinkedHashMap<>() {
            @Override
            public Set<Map.Entry<Integer, MutableInt>> entrySet() {
                final Map<Integer, MutableInt> shrunk = new LinkedHashMap<>();
                shrunk.put(1, MutableInt.of(4));
                shrunk.put(2, MutableInt.of(6));
                return shrunk.entrySet();
            }
        };
        final Multiset<Integer> multiRunShrunk = new Multiset<>(() -> multiRunBacking);
        multiRunShrunk.add(1, 10);
        multiRunShrunk.add(2, 10);

        final IllegalArgumentException ex2 = assertThrows(IllegalArgumentException.class, () -> Median.of(multiRunShrunk));
        assertTrue(ex2.getMessage().contains("yielded too few occurrences"), ex2.getMessage());
    }

    @Test
    public void testMedianCollectionOverloadsDeclareArithmeticException() throws NoSuchMethodException {
        final Method ofCollection = Median.class.getMethod("of", Collection.class);
        final Method ofCollectionWithComparator = Median.class.getMethod("of", Collection.class, Comparator.class);

        assertTrue(Arrays.asList(ofCollection.getExceptionTypes()).contains(ArithmeticException.class));
        assertTrue(Arrays.asList(ofCollectionWithComparator.getExceptionTypes()).contains(ArithmeticException.class));
    }

    @Test
    public void testMedianInconsistentComparatorAndInsufficientSaturatedOccurrences() {
        final List<Integer> list = new ArrayList<>(1024);
        for (int i = 0; i < 1024; i++) {
            list.add(i);
        }

        // Path 1: skip >= 0 in stableMedianFromPartition (pivot stops comparing equal to itself).
        final AtomicInteger calls1 = new AtomicInteger();
        final Comparator<Integer> nonReflexiveOnSelf = (a, b) -> {
            final int call = calls1.incrementAndGet();
            if (call == 1) {
                return 0; // middleRanksMatch descending = false
            }
            if (call == 2 || call == 3) {
                return 1; // exit middleRanksMatch and increasingSample immediately
            }
            if (a.equals(b)) {
                return -1; // break reflexivity during stableMedianFromPartition second scan
            }
            return Integer.compare(a, b);
        };
        final IllegalArgumentException skipEx = assertThrows(IllegalArgumentException.class, () -> Median.of(list, nonReflexiveOnSelf));
        assertTrue(skipEx.getMessage().contains("Comparator changed the ordering"), skipEx.getMessage());

        // Path 2: !hasUpper in stableMedianFromPartition (elements after pivot flip to < pivot).
        final AtomicInteger calls2 = new AtomicInteger();
        final AtomicBoolean sawPivotSelf = new AtomicBoolean();
        final Comparator<Integer> flipsAfterPivot = (a, b) -> {
            final int call = calls2.incrementAndGet();
            if (call == 1) {
                return 0;
            }
            if (call == 2 || call == 3) {
                return 1;
            }
            if (sawPivotSelf.get()) {
                return -1; // suppress any > pivot element so hasUpper remains false
            }
            if (a.equals(b)) {
                sawPivotSelf.set(true);
                return 0;
            }
            return Integer.compare(a, b);
        };
        final IllegalArgumentException upperEx = assertThrows(IllegalArgumentException.class, () -> Median.of(list, flipsAfterPivot));
        assertTrue(upperEx.getMessage().contains("Comparator changed the ordering"), upperEx.getMessage());

        // Path 3: medianOfRuns on a saturated collection whose iterator yields no elements.
        final Collection<Integer> emptySaturated = new AbstractCollection<>() {
            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public Iterator<Integer> iterator() {
                return Collections.emptyIterator();
            }
        };
        final IllegalArgumentException emptyWhole = assertThrows(IllegalArgumentException.class, () -> Median.of(emptySaturated));
        assertTrue(emptyWhole.getMessage().contains("yielded too few occurrences"), emptyWhole.getMessage());

        final IllegalArgumentException emptyRange = assertThrows(IllegalArgumentException.class, () -> Median.of(emptySaturated, 0, Integer.MAX_VALUE));
        assertTrue(emptyRange.getMessage().contains("yielded too few occurrences"), emptyRange.getMessage());
    }

    // -------------------------------------------------------------------------
    // #231 PropertiesUtil.refreshRegistrations ignores failed/pending initial loads
    // -------------------------------------------------------------------------

    @Test
    public void testPropertiesUtilRefreshRegistrationsDoesNotLogErrorForFailedInitialLoad() throws Throwable {
        final File dummyFile = tempDir.resolve("failed-initial.properties").toFile();
        Files.writeString(dummyFile.toPath(), "k=v\n", StandardCharsets.UTF_8);

        final List<LogRecord> observedRecords = Collections.synchronizedList(new ArrayList<>());
        final URL[] classes = { PropertiesUtil.class.getProtectionDomain().getCodeSource().getLocation() };
        try (URLClassLoader loader = newChildFirstJulLoader(classes)) {
            final Class<?> isolated = Class.forName(PropertiesUtil.class.getName(), true, loader);
            final Logger julLogger = Logger.getLogger(PropertiesUtil.class.getName());
            synchronized (julLogger) {
                final Filter prevFilter = julLogger.getFilter();
                final Level prevLevel = julLogger.getLevel();
                try {
                    julLogger.setLevel(Level.ALL);
                    julLogger.setFilter(record -> {
                        observedRecords.add(record);
                        return false;
                    });

                    final Class<?> resourceClass = Class.forName(PropertiesUtil.class.getName() + "$Resource", true, loader);
                    final Class<?> resourceTypeClass = Class.forName(PropertiesUtil.class.getName() + "$ResourceType", true, loader);
                    final Class<?> registrationClass = Class.forName(PropertiesUtil.class.getName() + "$Registration", true, loader);
                    final Class<?> propertiesClass = Class.forName(Properties.class.getName(), true, loader);

                    final Object propType = resourceTypeClass.getEnumConstants()[0];
                    final Constructor<?> resourceCtor = resourceClass.getDeclaredConstructor(Class.class, File.class, resourceTypeClass);
                    resourceCtor.setAccessible(true);
                    final Object failedResource = resourceCtor.newInstance(propertiesClass, dummyFile, propType);

                    final Constructor<?> regCtor = registrationClass.getDeclaredConstructor(resourceClass);
                    regCtor.setAccessible(true);
                    final Object failedReg = regCtor.newInstance(failedResource);

                    final Field initialField = registrationClass.getDeclaredField("initial");
                    initialField.setAccessible(true);
                    final CompletableFuture<?> failedInitial = (CompletableFuture<?>) initialField.get(failedReg);
                    failedInitial.completeExceptionally(new CompletionException(null, new RuntimeException("initial load failed")));

                    final Field regsField = isolated.getDeclaredField("registrations");
                    regsField.setAccessible(true);
                    @SuppressWarnings("unchecked")
                    final Map<Object, Object> regs = (Map<Object, Object>) regsField.get(null);
                    try {
                        regs.put(failedResource, failedReg);
                        final Method refresh = isolated.getDeclaredMethod("refreshRegistrations");
                        refresh.setAccessible(true);
                        refresh.invoke(null);
                    } finally {
                        regs.clear();
                    }

                    assertTrue(observedRecords.isEmpty(), "Failed initial registration must not emit auto-refresh error logs: " + observedRecords);
                } finally {
                    julLogger.setFilter(prevFilter);
                    julLogger.setLevel(prevLevel);
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // #249, #314, #384 Profiler PrintStream single-flush, cyclic queries, System.out errors
    // -------------------------------------------------------------------------

    @Test
    public void testProfilerReportOutputFlushesPrintStreamOnce() {
        final Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 10, 0, 10_000_000L, 1, List.of(singleLoop("op", 1.0)));

        for (final Consumer<PrintStream> writerAction : List.<Consumer<PrintStream>> of(stats::writeResult, stats::writeHtmlResult, stats::writeXmlResult)) {
            final AtomicInteger flushCount = new AtomicInteger();
            final ByteArrayOutputStream sink = new ByteArrayOutputStream();
            final OutputStream counting = new OutputStream() {
                @Override
                public void write(final int b) {
                    sink.write(b);
                }

                @Override
                public void write(final byte[] b, final int off, final int len) {
                    sink.write(b, off, len);
                }

                @Override
                public void flush() {
                    flushCount.incrementAndGet();
                }
            };
            final PrintStream ps = new PrintStream(counting, false, StandardCharsets.UTF_8);
            writerAction.accept(ps);
            assertEquals(1, flushCount.get(), "PrintStream destination must be flushed exactly once");
            assertTrue(sink.size() > 0);
        }

        // A failing PrintStream still surfaces UncheckedIOException.
        final PrintStream failingPs = new PrintStream(new OutputStream() {
            @Override
            public void write(final int b) throws IOException {
                throw new IOException("broken print stream");
            }
        }, false, StandardCharsets.UTF_8);
        assertThrows(UncheckedIOException.class, () -> stats.writeResult(failingPs));
        assertThrows(UncheckedIOException.class, () -> stats.writeHtmlResult(failingPs));
        assertThrows(UncheckedIOException.class, () -> stats.writeXmlResult(failingPs));
    }

    @Test
    public void testProfilerAllTwelveAggregateQueriesRejectCyclicBuiltInGroups() {
        final Profiler.MultiLoopsStatistics first = new Profiler.MultiLoopsStatistics(0, 10, 0, 10_000_000L, 1);
        final Profiler.MultiLoopsStatistics second = new Profiler.MultiLoopsStatistics(0, 10, 0, 10_000_000L, 1);
        first.addLoopStatistics(second);
        second.addLoopStatistics(first);

        assertThrows(IllegalStateException.class, first::getMethodNameList);
        assertThrows(IllegalStateException.class, first::getMaxElapsedTimeMethod);
        assertThrows(IllegalStateException.class, first::getMinElapsedTimeMethod);
        assertThrows(IllegalStateException.class, () -> first.getMethodTotalElapsedTimeInMillis("op"));
        assertThrows(IllegalStateException.class, () -> first.getMethodMaxElapsedTimeInMillis("op"));
        assertThrows(IllegalStateException.class, () -> first.getMethodMinElapsedTimeInMillis("op"));
        assertThrows(IllegalStateException.class, () -> first.getMethodAverageElapsedTimeInMillis("op"));
        assertThrows(IllegalStateException.class, first::getTotalElapsedTimeInMillis);
        assertThrows(IllegalStateException.class, () -> first.getMethodInvocationCount("op"));
        assertThrows(IllegalStateException.class, () -> first.getMethodStatisticsList("op"));
        assertThrows(IllegalStateException.class, () -> first.getFailedMethodStatisticsList("op"));
        assertThrows(IllegalStateException.class, first::getAllFailedMethodStatisticsList);
    }

    @Test
    public void testProfilerPrintResultAndMultiRoundRunThrowUncheckedIOExceptionOnSystemOutError() {
        final PrintStream originalOut = System.out;
        final boolean wasSuspended = Profiler.isSuspended();
        final PrintStream failingOut = new PrintStream(new OutputStream() {
            @Override
            public void write(final int b) throws IOException {
                throw new IOException("stdout failure");
            }

            @Override
            public void flush() throws IOException {
                throw new IOException("stdout flush failure");
            }
        }, false, StandardCharsets.UTF_8);

        try {
            Profiler.resume();
            System.setOut(failingOut);

            final Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 10, 0, 10_000_000L, 1, List.of(singleLoop("op", 1.0)));
            assertThrows(UncheckedIOException.class, stats::printResult);

            final AtomicInteger invocations = new AtomicInteger();
            assertThrows(UncheckedIOException.class, () -> Profiler.run(1, 1, 3, "work", invocations::incrementAndGet));
            assertEquals(1, invocations.get(), "Remaining rounds must not run after earlier round printResult() fails");
        } finally {
            System.setOut(originalOut);
            if (wasSuspended) {
                Profiler.suspend();
            } else {
                Profiler.resume();
            }
        }
    }

    // -------------------------------------------------------------------------
    // #254 & #323 Stopwatch throws clauses, ticker reentrancy, and negative truncation
    // -------------------------------------------------------------------------

    @Test
    public void testStopwatchThrowsClausesReentrancyAndNegativeTruncationTowardZero() throws NoSuchMethodException {
        assertTrue(Arrays.asList(Stopwatch.class.getMethod("reset").getExceptionTypes()).contains(IllegalStateException.class));
        assertTrue(Arrays.asList(Stopwatch.class.getMethod("elapsed", TimeUnit.class).getExceptionTypes()).contains(IllegalStateException.class));
        assertTrue(Arrays.asList(Stopwatch.class.getMethod("elapsed").getExceptionTypes()).contains(IllegalStateException.class));
        assertTrue(Arrays.asList(Stopwatch.class.getMethod("toString").getExceptionTypes()).contains(IllegalStateException.class));

        // Reentrant calls from inside Ticker.read() throw IllegalStateException.
        for (final Consumer<Stopwatch> action : List.<Consumer<Stopwatch>> of(Stopwatch::reset, sw -> sw.elapsed(TimeUnit.NANOSECONDS), Stopwatch::elapsed,
                Stopwatch::toString)) {
            final AtomicReference<Stopwatch> holder = new AtomicReference<>();
            final AtomicBoolean entered = new AtomicBoolean();
            final Stopwatch sw = Stopwatch.createStarted(new Ticker() {
                @Override
                public long read() {
                    if (entered.compareAndSet(false, true)) {
                        return 100L;
                    }
                    action.accept(holder.get());
                    return 200L;
                }
            });
            holder.set(sw);
            assertThrows(IllegalStateException.class, () -> sw.elapsed(TimeUnit.NANOSECONDS));
        }

        // Backwards ticker: -1.9 seconds truncates toward zero to -1 (not -2).
        final AtomicInteger tickIndex = new AtomicInteger();
        final Stopwatch backwards = Stopwatch.createStarted(new Ticker() {
            @Override
            public long read() {
                return tickIndex.getAndIncrement() == 0 ? 1_900_000_000L : 0L;
            }
        });
        assertEquals(-1L, backwards.elapsed(TimeUnit.SECONDS));
    }

    // -------------------------------------------------------------------------
    // #256 & #396 XmlUtil @MayReturnNull, primary==null Error propagation, lock-free pool logging
    // -------------------------------------------------------------------------

    @XmlRootElement(name = "sample")
    public static class SampleXmlBean {
        public String value;
    }

    @Test
    public void testXmlUtilUnmarshalCarriesMayReturnNullAndHandlesNilElement() throws NoSuchMethodException {
        final Method unmarshal = XmlUtil.class.getMethod("unmarshal", Class.class, String.class);
        assertTrue(unmarshal.isAnnotationPresent(MayReturnNull.class), "XmlUtil.unmarshal must carry @MayReturnNull");

        final String nilXml = XmlUtil.marshal(new ObjectFactory().createPersons(null));
        assertNull(XmlUtil.unmarshal(PersonsType.class, nilXml));
    }

    @Test
    public void testXmlUtilReportCleanupFailurePropagatesErrorsWhenPrimaryIsNullAndLogsPoolResetLockFree() throws Throwable {
        // 1. primary == null and xmlStreamReader.close() throws Error -> rethrown directly.
        final AssertionError closeError = new AssertionError("close fatal error");
        final XMLStreamReader errorOnCloseReader = new StreamReaderDelegate(
                XmlUtil.createXMLStreamReader(new StringReader("<sample><value>ok</value></sample>"))) {
            @Override
            public void close() throws XMLStreamException {
                super.close();
                throw closeError;
            }
        };
        assertSame(closeError, assertThrows(AssertionError.class, () -> XmlUtil.unmarshalAndClose(SampleXmlBean.class, errorOnCloseReader)));

        // 2. primary == null, xmlStreamReader.close() throws XMLStreamException, logger.debug() throws Error -> rethrown.
        final XMLStreamException closeWarning = new XMLStreamException("close warning");
        final AssertionError unmarshalLoggerError = new AssertionError("unmarshal logger error");
        withFailedLogging(XmlUtil.class, record -> record.getThrown() == closeWarning, unmarshalLoggerError, isolated -> {
            final XMLStreamReader warnOnCloseReader = new StreamReaderDelegate(
                    XmlUtil.createXMLStreamReader(new StringReader("<sample><value>ok</value></sample>"))) {
                @Override
                public void close() throws XMLStreamException {
                    super.close();
                    throw closeWarning;
                }
            };
            final Method unmarshalAndClose = isolated.getDeclaredMethod("unmarshalAndClose", Class.class, XMLStreamReader.class);
            unmarshalAndClose.setAccessible(true);
            assertSame(unmarshalLoggerError,
                    assertThrows(InvocationTargetException.class, () -> unmarshalAndClose.invoke(null, SampleXmlBean.class, warnOnCloseReader)).getCause());
        });

        // 3. Pool reset failure logging runs outside pool locks and propagates Error when primary == null.
        final UnsupportedOperationException domResetFailure = new UnsupportedOperationException("dom reset");
        final UnsupportedOperationException saxResetFailure = new UnsupportedOperationException("sax reset");
        final AssertionError domLoggerError = new AssertionError("dom logger error");
        final AssertionError saxLoggerError = new AssertionError("sax logger error");
        final AtomicBoolean domPoolLockHeld = new AtomicBoolean(true);
        final AtomicBoolean saxPoolLockHeld = new AtomicBoolean(true);

        final URL[] classes = { XmlUtil.class.getProtectionDomain().getCodeSource().getLocation() };
        try (URLClassLoader loader = newChildFirstJulLoader(classes)) {
            final Class<?> isolated = Class.forName(XmlUtil.class.getName(), true, loader);
            final Field domPoolField = isolated.getDeclaredField("contentDocBuilderPool");
            domPoolField.setAccessible(true);
            final Object domPool = domPoolField.get(null);
            final Field saxPoolField = isolated.getDeclaredField("saxParserPool");
            saxPoolField.setAccessible(true);
            final Object saxPool = saxPoolField.get(null);

            final Logger julLogger = Logger.getLogger(XmlUtil.class.getName());
            synchronized (julLogger) {
                final Filter prevFilter = julLogger.getFilter();
                final Level prevLevel = julLogger.getLevel();
                final AtomicInteger hits = new AtomicInteger();
                try {
                    julLogger.setLevel(Level.ALL);
                    julLogger.setFilter(record -> {
                        if (record.getThrown() == domResetFailure) {
                            hits.incrementAndGet();
                            domPoolLockHeld.set(Thread.holdsLock(domPool));
                            throw domLoggerError;
                        }
                        if (record.getThrown() == saxResetFailure) {
                            hits.incrementAndGet();
                            saxPoolLockHeld.set(Thread.holdsLock(saxPool));
                            throw saxLoggerError;
                        }
                        return prevFilter == null || prevFilter.isLoggable(record);
                    });

                    final DocumentBuilder mockBuilder = mock(DocumentBuilder.class);
                    doThrow(domResetFailure).when(mockBuilder).reset();
                    final Constructor<?> domCtor = Class.forName(isolated.getName() + "$CachedDocumentBuilder", true, loader)
                            .getDeclaredConstructor(DocumentBuilder.class);
                    domCtor.setAccessible(true);
                    final Object cachedDom = domCtor.newInstance(mockBuilder);
                    final Method recycleDom = isolated.getMethod("recycleContentParser", DocumentBuilder.class);
                    assertSame(domLoggerError, assertThrows(InvocationTargetException.class, () -> recycleDom.invoke(null, cachedDom)).getCause());
                    assertFalse(domPoolLockHeld.get(), "recycleContentParser must not hold contentDocBuilderPool lock while logging");

                    final SAXParser mockSax = mock(SAXParser.class);
                    doThrow(saxResetFailure).when(mockSax).reset();
                    final Constructor<?> saxCtor = Class.forName(isolated.getName() + "$CachedSAXParser", true, loader).getDeclaredConstructor(SAXParser.class);
                    saxCtor.setAccessible(true);
                    final Object cachedSax = saxCtor.newInstance(mockSax);
                    final Method recycleSax = isolated.getMethod("recycleSAXParser", SAXParser.class);
                    assertSame(saxLoggerError, assertThrows(InvocationTargetException.class, () -> recycleSax.invoke(null, cachedSax)).getCause());
                    assertFalse(saxPoolLockHeld.get(), "recycleSAXParser must not hold saxParserPool lock while logging");

                    assertEquals(2, hits.get());
                } finally {
                    julLogger.setFilter(prevFilter);
                    julLogger.setLevel(prevLevel);
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // #347 & #385 Stopping pending initial auto-refresh load + concurrent waiter failures
    // -------------------------------------------------------------------------

    public static class PausedAutoRefreshProperties extends Properties<String, Object> {
        static volatile Consumer<Object> onPut;

        @Override
        public Object put(final String key, final Object value) {
            final Consumer<Object> hook = onPut;
            if (hook != null) {
                hook.accept(value);
            }
            return super.put(key, value);
        }
    }

    @Test
    public void testPropertiesUtilStopPendingInitialAutoRefreshLoadByFileAndStopAll() throws Exception {
        final File xml1 = tempDir.resolve("pending-initial-one.xml").toFile();
        Files.writeString(xml1.toPath(), "<root><mode>first</mode></root>", StandardCharsets.UTF_8);

        // 1. stopAutoRefresh(File) while initial load is paused in readResource.
        final CountDownLatch entered1 = new CountDownLatch(1);
        final CountDownLatch resume1 = new CountDownLatch(1);
        PausedAutoRefreshProperties.onPut = value -> awaitLatch(entered1, resume1);

        final ExecutorService executor1 = Executors.newSingleThreadExecutor();
        try {
            final Future<PausedAutoRefreshProperties> loading = executor1
                    .submit(() -> PropertiesUtil.loadFromXml(xml1, true, PausedAutoRefreshProperties.class));
            assertTrue(entered1.await(15, TimeUnit.SECONDS));

            assertTrue(PropertiesUtil.stopAutoRefresh(xml1), "stopAutoRefresh(File) must remove pending initial registration");
            resume1.countDown();

            final PausedAutoRefreshProperties loaded = loading.get(15, TimeUnit.SECONDS);
            assertNotNull(loaded);
            assertEquals("first", loaded.get("mode"));
            assertNull(readRefreshTaskFuture(), "Stopped pending initial load must not start background polling");
            assertFalse(PropertiesUtil.stopAutoRefresh(xml1), "Stopped pending initial load must not re-register after finishing");
        } finally {
            resume1.countDown();
            PausedAutoRefreshProperties.onPut = null;
            executor1.shutdownNow();
        }

        // 2. stopAllAutoRefresh() includes pending initial loads in its count and prevents polling.
        final File xml2 = tempDir.resolve("pending-initial-all.xml").toFile();
        Files.writeString(xml2.toPath(), "<root><mode>second</mode></root>", StandardCharsets.UTF_8);

        final CountDownLatch entered2 = new CountDownLatch(1);
        final CountDownLatch resume2 = new CountDownLatch(1);
        PausedAutoRefreshProperties.onPut = value -> awaitLatch(entered2, resume2);

        final ExecutorService executor2 = Executors.newSingleThreadExecutor();
        try {
            final Future<PausedAutoRefreshProperties> loading = executor2
                    .submit(() -> PropertiesUtil.loadFromXml(xml2, true, PausedAutoRefreshProperties.class));
            assertTrue(entered2.await(15, TimeUnit.SECONDS));

            assertEquals(1, PropertiesUtil.stopAllAutoRefresh(), "stopAllAutoRefresh() count must include pending initial load");
            resume2.countDown();

            final PausedAutoRefreshProperties loaded = loading.get(15, TimeUnit.SECONDS);
            assertNotNull(loaded);
            assertEquals("second", loaded.get("mode"));
            assertNull(readRefreshTaskFuture(), "Stopped pending initial load must not start background polling");
            assertEquals(0, PropertiesUtil.stopAllAutoRefresh());
        } finally {
            resume2.countDown();
            PausedAutoRefreshProperties.onPut = null;
            executor2.shutdownNow();
        }
    }

    @Test
    public void testPropertiesUtilConcurrentWaitersReceiveErrorAndNullCauseCompletionException() throws Exception {
        final File xml = tempDir.resolve("pending-failure.xml").toFile();
        Files.writeString(xml.toPath(), "<root><mode>fail</mode></root>", StandardCharsets.UTF_8);

        for (final Throwable failure : List.of(new AssertionError("initial error"), new CompletionException("null-cause completion failure", null))) {
            final CountDownLatch entered = new CountDownLatch(1);
            final CountDownLatch resume = new CountDownLatch(1);
            PausedAutoRefreshProperties.onPut = value -> {
                awaitLatch(entered, resume);
                if (failure instanceof Error err) {
                    throw err;
                }
                throw (RuntimeException) failure;
            };

            final ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                final Future<PausedAutoRefreshProperties> loaderFuture = pool
                        .submit(() -> PropertiesUtil.loadFromXml(xml, true, PausedAutoRefreshProperties.class));
                assertTrue(entered.await(15, TimeUnit.SECONDS));

                final Future<PausedAutoRefreshProperties> waiterFuture = pool
                        .submit(() -> PropertiesUtil.loadFromXml(xml, true, PausedAutoRefreshProperties.class));
                awaitConcurrentWaiterRegistered();

                resume.countDown();

                final Throwable loaderCause = assertThrows(ExecutionException.class, () -> loaderFuture.get(15, TimeUnit.SECONDS)).getCause();
                final Throwable waiterCause = assertThrows(ExecutionException.class, () -> waiterFuture.get(15, TimeUnit.SECONDS)).getCause();
                assertSame(failure, loaderCause);
                assertSame(failure, waiterCause, "Concurrent waiter must receive the exact original failure without losing a null-cause CompletionException");
                assertEquals(0, PropertiesUtil.stopAllAutoRefresh());
            } finally {
                resume.countDown();
                PausedAutoRefreshProperties.onPut = null;
                pool.shutdownNow();
            }
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static Profiler.MethodStatistics methodSample(final String name, final double millis) {
        final long nanos = (long) (millis * 1_000_000L);
        return new Profiler.MethodStatistics(name, 0L, (long) millis, 0L, nanos);
    }

    private static Profiler.SingleLoopStatistics singleLoop(final String name, final double millis) {
        final long nanos = (long) (millis * 1_000_000L);
        return new Profiler.SingleLoopStatistics(0L, (long) millis, 0L, nanos, List.of(methodSample(name, millis)));
    }

    private static void awaitLatch(final CountDownLatch entered, final CountDownLatch resume) {
        entered.countDown();
        try {
            if (!resume.await(15, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting to resume paused load");
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static Object readRefreshTaskFuture() throws Exception {
        final Field regsField = PropertiesUtil.class.getDeclaredField("registrations");
        regsField.setAccessible(true);
        final Field taskField = PropertiesUtil.class.getDeclaredField("refreshTaskFuture");
        taskField.setAccessible(true);
        synchronized (regsField.get(null)) {
            return taskField.get(null);
        }
    }

    private static void awaitConcurrentWaiterRegistered() throws Exception {
        final Field regsField = PropertiesUtil.class.getDeclaredField("registrations");
        regsField.setAccessible(true);
        final Object regsLock = regsField.get(null);
        final Field waitingForField = PropertiesUtil.class.getDeclaredField("waitingFor");
        waitingForField.setAccessible(true);
        final Map<?, ?> waitingFor = (Map<?, ?>) waitingForField.get(null);

        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() - deadline < 0) {
            synchronized (regsLock) {
                if (!waitingFor.isEmpty()) {
                    return;
                }
            }
            Thread.sleep(5);
        }
        throw new AssertionError("Timed out waiting for concurrent waiter to register");
    }

    private static URLClassLoader newChildFirstJulLoader(final URL[] classes) {
        return new URLClassLoader(classes, PropsXmlProfWave4CFixTest.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("org.slf4j.") || name.startsWith("org.apache.logging.log4j.")) {
                    throw new ClassNotFoundException(name);
                }
                if (name.startsWith("com.landawn.abacus.")) {
                    synchronized (getClassLoadingLock(name)) {
                        Class<?> loaded = findLoadedClass(name);
                        if (loaded == null) {
                            try {
                                loaded = findClass(name);
                            } catch (final ClassNotFoundException ignored) {
                                return super.loadClass(name, resolve);
                            }
                        }
                        if (resolve) {
                            resolveClass(loaded);
                        }
                        return loaded;
                    }
                }
                return super.loadClass(name, resolve);
            }
        };
    }

    private static void withFailedLogging(final Class<?> owner, final Filter fails, final Throwable loggerFailure, final ThrowingConsumer<Class<?>> test)
            throws Throwable {
        final URL[] classes = { owner.getProtectionDomain().getCodeSource().getLocation() };
        try (URLClassLoader loader = newChildFirstJulLoader(classes)) {
            final Class<?> isolated = Class.forName(owner.getName(), true, loader);
            final Logger julLogger = Logger.getLogger(owner.getName());
            synchronized (julLogger) {
                final Filter previousFilter = julLogger.getFilter();
                final Level previousLevel = julLogger.getLevel();
                final AtomicInteger attempts = new AtomicInteger();
                try {
                    julLogger.setLevel(Level.ALL);
                    julLogger.setFilter(record -> {
                        if (!fails.isLoggable(record)) {
                            return previousFilter == null || previousFilter.isLoggable(record);
                        }
                        attempts.incrementAndGet();
                        if (loggerFailure instanceof Error error) {
                            throw error;
                        }
                        throw (RuntimeException) loggerFailure;
                    });
                    test.accept(isolated);
                    assertTrue(attempts.get() > 0, "The failed diagnostic must have reached the logging backend");
                } finally {
                    julLogger.setFilter(previousFilter);
                    julLogger.setLevel(previousLevel);
                }
            }
        }
    }
}
