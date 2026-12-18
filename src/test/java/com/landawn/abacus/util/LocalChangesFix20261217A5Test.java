package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class LocalChangesFix20261217A5Test extends TestBase {

    // A ByteArrayInputStream whose offset lies beyond the array reports a negative available().
    // updateDigest must not size its buffer from that count; read() then reports end of stream.
    @Test
    public void updateDigestTreatsNegativeAvailableSliceAsEmpty() throws Exception {
        final byte[] data = { 1, 2, 3, 4, 5, 6, 7, 8 };
        final ByteArrayInputStream malformed = new ByteArrayInputStream(data, data.length + 5, 3);
        assertTrue(malformed.available() < 0);

        final MessageDigest digest = DigestUtil.getMd5Digest();
        final MessageDigest returned = DigestUtil.updateDigest(digest, malformed);

        assertTrue(returned == digest);
        assertArrayEquals(DigestUtil.getMd5Digest().digest(), digest.digest());
        assertEquals(DigestUtil.sha256Hex(new byte[0]), DigestUtil.sha256Hex(new ByteArrayInputStream(data, data.length + 1, 4)));
    }

    @Test
    public void updateDigestReadsValidSlices() throws Exception {
        final byte[] data = { 1, 2, 3, 4, 5, 6, 7, 8 };
        final MessageDigest digest = DigestUtil.updateDigest(DigestUtil.getMd5Digest(), new ByteArrayInputStream(data, 2, 3));
        assertArrayEquals(DigestUtil.md5(new byte[] { 3, 4, 5 }), digest.digest());

        // An offset exactly at the end gives available() == 0: the early return.
        assertArrayEquals(DigestUtil.getMd5Digest().digest(),
                DigestUtil.updateDigest(DigestUtil.getMd5Digest(), new ByteArrayInputStream(data, data.length, 3)).digest());
    }

    // a covers all 64 residues of (char & 63) within its first 64 chars, so mayShareChar stops at the
    // saturated mask; b's first char is absent from a, so the indexOf shortcut does not decide it first.
    // Both inputs are long enough for the suffix-array path that calls mayShareChar.
    private static String saturatingAlphabet(final int length) {
        final StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append((char) (0x40 + (i & 63)));
        }
        return sb.toString();
    }

    private static String punctuationAndDigits(final int length) {
        final StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append((char) (0x20 + (i & 31)));
        }
        return sb.toString();
    }

    @Test
    public void longestCommonSubstringWithSaturatedCharMaskAndNoSharedChar() {
        final String a = saturatingAlphabet(1024);
        final String b = punctuationAndDigits(1000);

        assertEquals("", Strings.longestCommonSubstring(a, b));
        assertEquals("", Strings.longestCommonSubstring(b, a));
    }

    @Test
    public void longestCommonSubstringWithSaturatedCharMaskFindsSharedRun() {
        final String a = saturatingAlphabet(1024);
        final String filler = punctuationAndDigits(500);
        final String b = filler + "QRSTU" + filler;

        assertEquals("QRSTU", Strings.longestCommonSubstring(a, b));
        assertEquals("QRSTU", Strings.longestCommonSubstring(b, a));

        final String wrapped = filler + "z{|}~\u007F@ABC" + filler;
        assertEquals("z{|}~\u007F@ABC", Strings.longestCommonSubstring(a, wrapped));
    }

    @Test
    public void stripAccentsLatin1SupplementTable() {
        final StringBuilder source = new StringBuilder();
        for (char ch = '\u00C0'; ch <= '\u00FF'; ch++) {
            source.append(ch);
        }

        assertEquals("AAAAAA\u00C6CEEEEIIII\u00D0NOOOOO\u00D7\u00D8UUUUY\u00DE\u00DFaaaaaa\u00E6ceeeeiiii\u00F0nooooo\u00F7\u00F8uuuuy\u00FEy",
                Strings.stripAccents(source.toString()));
    }

    @Test
    public void joinerBooleanArrayKeepsContent() {
        final boolean[] values = new boolean[1000];
        java.util.Arrays.fill(values, true);
        final String joined = Joiner.with(",").appendAll(values).toString();
        assertEquals(4999, joined.length());
        assertTrue(joined.startsWith("true,true"));

        assertEquals("[true, false]", Joiner.with(", ", "[", "]").appendAll(new boolean[] { true, false }).toString());
    }

    @Test
    public void cancellationOfCompletedLeafAndChains() throws Exception {
        final ContinuableFuture<String> completed = ContinuableFuture.completed("x");
        assertFalse(completed.cancelAll(true));
        assertFalse(completed.isAllCancelled());
        assertEquals("x", completed.get());

        final FutureTask<String> pending = new FutureTask<>(() -> "never");
        final ContinuableFuture<String> leaf = ContinuableFuture.wrap(pending);
        assertFalse(leaf.isAllCancelled());
        assertTrue(leaf.cancelAll(false));
        assertTrue(leaf.isAllCancelled());
        assertTrue(pending.isCancelled());

        final FutureTask<String> upstream = new FutureTask<>(() -> "never");
        final ContinuableFuture<String> delayed = ContinuableFuture.wrap(upstream).thenDelay(1, TimeUnit.HOURS);
        assertFalse(delayed.isAllCancelled());
        assertTrue(delayed.cancelAll(false));
        assertTrue(delayed.isAllCancelled());
        assertTrue(upstream.isCancelled());
    }

    @Test
    public void thenUseKeepsMappingOrderAcrossRepeatedExecutorSwitches() throws Exception {
        final Executor inline = Runnable::run;
        final ContinuableFuture<String> base = ContinuableFuture.completed("a");

        assertEquals("a", base.thenUse(inline).thenUse(inline).get());
        assertEquals("ab", base.map(s -> s + "b").thenUse(inline).thenUse(inline).get());
        assertEquals("abc", base.map(s -> s + "b").thenUse(inline).map(s -> s + "c").thenUse(inline).get());
        assertEquals("abcd", base.map(s -> s + "b").map(s -> s + "c").thenUse(inline).thenUse(inline).map(s -> s + "d").get());
        assertEquals("abcde", base.map(s -> s + "b").map(s -> s + "c").map(s -> s + "d").thenUse(inline).map(s -> s + "e").get(1, TimeUnit.SECONDS));
        assertEquals("ab", base.thenUse(inline).thenUse(inline).map(s -> s + "b").get(-1, TimeUnit.SECONDS));
    }
}
