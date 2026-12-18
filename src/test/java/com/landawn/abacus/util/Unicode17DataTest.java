package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class Unicode17DataTest extends TestBase {

    @Test
    public void testVersionAndConstants() {
        assertEquals("17.0.0", Unicode17Data.UNICODE_VERSION);
        assertEquals(0, Unicode17Data.GCB_OTHER);
        assertEquals(1, Unicode17Data.GCB_CR);
        assertEquals(2, Unicode17Data.GCB_LF);
        assertEquals(3, Unicode17Data.GCB_CONTROL);
        assertEquals(4, Unicode17Data.GCB_EXTEND);
        assertEquals(5, Unicode17Data.GCB_ZWJ);
        assertEquals(6, Unicode17Data.GCB_REGIONAL_INDICATOR);
        assertEquals(7, Unicode17Data.GCB_PREPEND);
        assertEquals(8, Unicode17Data.GCB_SPACING_MARK);
        assertEquals(9, Unicode17Data.GCB_L);
        assertEquals(10, Unicode17Data.GCB_V);
        assertEquals(11, Unicode17Data.GCB_T);
        assertEquals(12, Unicode17Data.GCB_LV);
        assertEquals(13, Unicode17Data.GCB_LVT);

        assertEquals(0, Unicode17Data.INCB_NONE);
        assertEquals(1, Unicode17Data.INCB_CONSONANT);
        assertEquals(2, Unicode17Data.INCB_EXTEND);
        assertEquals(3, Unicode17Data.INCB_LINKER);
    }

    @Test
    public void testTitleCaseMappings() {
        for (char c = 'a'; c <= 'z'; c++) {
            assertEquals(String.valueOf((char) (c - ('a' - 'A'))), Unicode17Data.TitleCaseData.titleCaseMapping(c));
        }
        for (char c = 'A'; c <= 'Z'; c++) {
            assertNull(Unicode17Data.TitleCaseData.titleCaseMapping(c));
        }
        assertNull(Unicode17Data.TitleCaseData.titleCaseMapping('0'));
        assertNull(Unicode17Data.TitleCaseData.titleCaseMapping(' '));

        // Multi-character SpecialCasing full titlecase mappings
        assertEquals("Ss", Unicode17Data.TitleCaseData.titleCaseMapping(0x00DF));
        assertEquals("\u02BCN", Unicode17Data.TitleCaseData.titleCaseMapping(0x0149));
        assertEquals("Ff", Unicode17Data.TitleCaseData.titleCaseMapping(0xFB00));
        assertEquals("Ffi", Unicode17Data.TitleCaseData.titleCaseMapping(0xFB03));
        assertEquals("\u0544\u056D", Unicode17Data.TitleCaseData.titleCaseMapping(0xFB17));

        // Digraphs with distinct Lt forms (DZ/Dz/dz)
        assertEquals("\u01C5", Unicode17Data.TitleCaseData.titleCaseMapping(0x01C4));
        assertNull(Unicode17Data.TitleCaseData.titleCaseMapping(0x01C5));
        assertEquals("\u01C5", Unicode17Data.TitleCaseData.titleCaseMapping(0x01C6));

        // Non-ASCII simple mappings including supplementary plane boundaries
        assertNull(Unicode17Data.TitleCaseData.titleCaseMapping(0x00B4));
        assertEquals("\u039C", Unicode17Data.TitleCaseData.titleCaseMapping(0x00B5));
        assertEquals(Character.toString(0x10400), Unicode17Data.TitleCaseData.titleCaseMapping(0x10428));
        assertEquals(Character.toString(0x1E921), Unicode17Data.TitleCaseData.titleCaseMapping(0x1E943));
        assertNull(Unicode17Data.TitleCaseData.titleCaseMapping(0x1E944));

        // Surrogates and out-of-range code points
        assertNull(Unicode17Data.TitleCaseData.titleCaseMapping(Integer.MIN_VALUE));
        assertNull(Unicode17Data.TitleCaseData.titleCaseMapping(-1));
        assertNull(Unicode17Data.TitleCaseData.titleCaseMapping(0xD800));
        assertNull(Unicode17Data.TitleCaseData.titleCaseMapping(0xDFFF));
        assertNull(Unicode17Data.TitleCaseData.titleCaseMapping(0x110000));
        assertNull(Unicode17Data.TitleCaseData.titleCaseMapping(Integer.MAX_VALUE));
    }

    @Test
    public void testBooleanAndEnumeratedPropertiesAcrossBoundariesAndInvalidCodePoints() {
        // Zero-width category boundaries (0xAD..0xE01EF)
        assertFalse(Unicode17Data.isZeroWidthCategory(0xAC));
        assertTrue(Unicode17Data.isZeroWidthCategory(0xAD));
        assertFalse(Unicode17Data.isZeroWidthCategory(0xAE));
        assertTrue(Unicode17Data.isZeroWidthCategory(0x0300));
        assertTrue(Unicode17Data.isZeroWidthCategory(0xE01EF));
        assertFalse(Unicode17Data.isZeroWidthCategory(0xE01F0));

        // Mark boundaries (0x0300..0xE01EF)
        assertFalse(Unicode17Data.isMark(0x02FF));
        assertTrue(Unicode17Data.isMark(0x0300));
        assertTrue(Unicode17Data.isMark(0x0903)); // Mc spacing mark
        assertTrue(Unicode17Data.isMark(0xE01EF));
        assertFalse(Unicode17Data.isMark(0xE01F0));

        // Cased and Case_Ignorable
        assertFalse(Unicode17Data.isCased('0'));
        assertTrue(Unicode17Data.isCased('A'));
        assertTrue(Unicode17Data.isCased('z'));
        assertTrue(Unicode17Data.isCased(0x1F189));
        assertFalse(Unicode17Data.isCased(0x1F18A));

        assertFalse(Unicode17Data.isCaseIgnorable('A'));
        assertTrue(Unicode17Data.isCaseIgnorable('\''));
        assertTrue(Unicode17Data.isCaseIgnorable(0x0300));
        assertTrue(Unicode17Data.isCaseIgnorable(0xE01EF));
        assertFalse(Unicode17Data.isCaseIgnorable(0xE01F0));

        // Grapheme_Cluster_Break and Indic_Conjunct_Break
        assertEquals(Unicode17Data.GCB_CONTROL, Unicode17Data.graphemeBreakProperty(0x0000));
        assertEquals(Unicode17Data.GCB_LF, Unicode17Data.graphemeBreakProperty('\n'));
        assertEquals(Unicode17Data.GCB_CR, Unicode17Data.graphemeBreakProperty('\r'));
        assertEquals(Unicode17Data.GCB_OTHER, Unicode17Data.graphemeBreakProperty('A'));
        assertEquals(Unicode17Data.GCB_ZWJ, Unicode17Data.graphemeBreakProperty(0x200D));
        assertEquals(Unicode17Data.GCB_REGIONAL_INDICATOR, Unicode17Data.graphemeBreakProperty(0x1F1FA));
        assertEquals(Unicode17Data.GCB_CONTROL, Unicode17Data.graphemeBreakProperty(0xE0FFF));
        assertEquals(Unicode17Data.GCB_OTHER, Unicode17Data.graphemeBreakProperty(0xE1000));

        assertEquals(Unicode17Data.INCB_NONE, Unicode17Data.indicConjunctBreakProperty('A'));
        assertEquals(Unicode17Data.INCB_CONSONANT, Unicode17Data.indicConjunctBreakProperty(0x0915));
        assertEquals(Unicode17Data.INCB_LINKER, Unicode17Data.indicConjunctBreakProperty(0x094D));
        assertEquals(Unicode17Data.INCB_EXTEND, Unicode17Data.indicConjunctBreakProperty(0x0300));
        assertEquals(Unicode17Data.INCB_EXTEND, Unicode17Data.indicConjunctBreakProperty(0xE01EF));
        assertEquals(Unicode17Data.INCB_NONE, Unicode17Data.indicConjunctBreakProperty(0xE01F0));

        // East Asian width and Emoji properties
        assertFalse(Unicode17Data.isEastAsianWideOrFullwidth(0x10FF));
        assertTrue(Unicode17Data.isEastAsianWideOrFullwidth(0x1100));
        assertTrue(Unicode17Data.isEastAsianWideOrFullwidth(0x4E2D));
        assertTrue(Unicode17Data.isEastAsianWideOrFullwidth(0x3FFFD));
        assertFalse(Unicode17Data.isEastAsianWideOrFullwidth(0x3FFFE));

        assertFalse(Unicode17Data.isEastAsianAmbiguous('A'));
        assertTrue(Unicode17Data.isEastAsianAmbiguous(0x00A1));
        assertTrue(Unicode17Data.isEastAsianAmbiguous(0x10FFFD));
        assertFalse(Unicode17Data.isEastAsianAmbiguous(0x10FFFE));

        assertFalse(Unicode17Data.isEmojiPresentation('A'));
        assertTrue(Unicode17Data.isEmojiPresentation(0x231A));
        assertTrue(Unicode17Data.isEmojiPresentation(0x1FAF8));
        assertFalse(Unicode17Data.isEmojiPresentation(0x1FAF9));

        assertTrue(Unicode17Data.isEmojiVariationBase('#'));
        assertTrue(Unicode17Data.isEmojiVariationBase(0x2764));
        assertTrue(Unicode17Data.isEmojiVariationBase(0x1F6F3));
        assertFalse(Unicode17Data.isEmojiVariationBase(0x1F6F4));

        assertFalse(Unicode17Data.isExtendedPictographic('#'));
        assertTrue(Unicode17Data.isExtendedPictographic(0x00A9));
        assertTrue(Unicode17Data.isExtendedPictographic(0x1FFFD));
        assertFalse(Unicode17Data.isExtendedPictographic(0x1FFFE));

        // Surrogate and out-of-range guards across all lookup methods
        for (final int cp : new int[] { Integer.MIN_VALUE, -1, 0xD800, 0xDBFF, 0xDC00, 0xDFFF, 0x110000, Integer.MAX_VALUE }) {
            assertFalse(Unicode17Data.isZeroWidthCategory(cp));
            assertFalse(Unicode17Data.isMark(cp));
            assertFalse(Unicode17Data.isCased(cp));
            assertFalse(Unicode17Data.isCaseIgnorable(cp));
            assertEquals(Unicode17Data.GCB_OTHER, Unicode17Data.graphemeBreakProperty(cp));
            assertEquals(Unicode17Data.INCB_NONE, Unicode17Data.indicConjunctBreakProperty(cp));
            assertFalse(Unicode17Data.isEastAsianWideOrFullwidth(cp));
            assertFalse(Unicode17Data.isEastAsianAmbiguous(cp));
            assertFalse(Unicode17Data.isEmojiPresentation(cp));
            assertFalse(Unicode17Data.isEmojiVariationBase(cp));
            assertFalse(Unicode17Data.isExtendedPictographic(cp));
        }
    }

    @Test
    public void testInternalArrayEncapsulationAndOrdering() throws ReflectiveOperationException {
        final Class<?>[] holderClasses = Unicode17Data.class.getDeclaredClasses();
        assertTrue(holderClasses.length >= 4, "Expected nested holder classes in Unicode17Data");

        int checkedArrayFields = 0;
        for (final Class<?> holder : N.concat(new Class<?>[] { Unicode17Data.class }, holderClasses)) {
            for (final Field field : holder.getDeclaredFields()) {
                if (field.getType().isArray()) {
                    checkedArrayFields++;
                    assertTrue(Modifier.isPrivate(field.getModifiers()), "Array field should be private: " + holder.getSimpleName() + "." + field.getName());
                    assertTrue(Modifier.isStatic(field.getModifiers()), "Array field should be static: " + holder.getSimpleName() + "." + field.getName());
                    assertTrue(Modifier.isFinal(field.getModifiers()), "Array field should be final: " + holder.getSimpleName() + "." + field.getName());

                    if (field.getType() == int[].class && field.getName().endsWith("_RANGES")) {
                        field.setAccessible(true);
                        final int[] arr = (int[]) field.get(null);
                        final int stride = (field.getName().equals("GRAPHEME_BREAK_RANGES") || field.getName().equals("INDIC_CONJUNCT_BREAK_RANGES")) ? 3 : 2;
                        assertEquals(0, arr.length % stride, field.getName());
                        int prevEnd = -1;
                        for (int i = 0; i < arr.length; i += stride) {
                            final int start = arr[i];
                            final int end = arr[i + 1];
                            assertTrue(Character.isValidCodePoint(start), field.getName());
                            assertTrue(Character.isValidCodePoint(end), field.getName());
                            assertTrue(start <= end, field.getName());
                            assertTrue(start > prevEnd, "Unsorted or overlapping range in " + field.getName());
                            prevEnd = end;
                        }
                    }
                }
            }
        }
        assertTrue(checkedArrayFields >= 11, "Expected all nested Unicode17Data array tables to be inspected");

        final Field simpleMappingsField = Unicode17Data.TitleCaseData.class.getDeclaredField("SIMPLE_MAPPINGS");
        simpleMappingsField.setAccessible(true);
        final int[] simpleMappings = (int[]) simpleMappingsField.get(null);
        assertEquals(0, simpleMappings.length % 2);
        int prevSource = -1;
        for (int i = 0; i < simpleMappings.length; i += 2) {
            final int src = simpleMappings[i];
            final int dst = simpleMappings[i + 1];
            assertTrue(Character.isValidCodePoint(src));
            assertTrue(Character.isValidCodePoint(dst));
            assertTrue(src > prevSource);
            prevSource = src;
        }
    }
}
