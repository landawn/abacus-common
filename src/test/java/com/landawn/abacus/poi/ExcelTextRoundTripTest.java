package com.landawn.abacus.poi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.poi.ss.usermodel.Row;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.landawn.abacus.poi.ExcelUtil.ExcelFormat;
import com.landawn.abacus.poi.ExcelUtil.RowExtractors;
import com.landawn.abacus.poi.ExcelUtil.RowMappers;
import com.landawn.abacus.util.Dataset;
import com.landawn.abacus.util.N;

@Tag("unit")
class ExcelTextRoundTripTest {
    @ParameterizedTest
    @EnumSource(ExcelFormat.class)
    void preservesLiteralEscapesAlongsideActualCharacters(final ExcelFormat format) {
        final List<String> headers = List.of("A", "_x0041_", "_x000D_", "_x005F_x0041_");
        final List<String> values = List.of("_x0041_x0042_", "\u0000\u0001\u000B\t\r\n\uFFFE\uFFFF", "_x0ABc_\uD83D\uDE80", "_x0041\u0001");
        final ByteArrayOutputStream out = new ByteArrayOutputStream();

        ExcelUtil.writeRowsToSheet("Data", headers, List.of(values, List.of(new StringBuilder("_x0041_"))), sheet -> {
            assertEquals("_x0041_", sheet.getRow(0).getCell(1).getStringCellValue());
        }, out, format);

        assertEquals(List.of(headers, values, List.of("_x0041_")),
                ExcelUtil.readRowsFromSheet(new ByteArrayInputStream(out.toByteArray()), 0, false, RowMappers.DEFAULT));

        out.reset();
        final Dataset source = N.newDataset(headers, List.of(values));
        ExcelUtil.writeDatasetToSheet("Data", source, sheet -> {
        }, out, format);
        final Dataset actual = ExcelUtil.readDatasetFromSheet(new ByteArrayInputStream(out.toByteArray()), 0, RowExtractors.DEFAULT);
        assertEquals(source, actual);
    }

    @Test
    void cellLimitAppliesToTextBeforeXlsxEscaping() {
        final String text = "z".repeat(32760) + "_x0041_";
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        ExcelUtil.writeRowsToSheet("Data", List.of("column"), List.of(List.of(text)), sheet -> {
        }, out, ExcelFormat.XLSX);
        assertEquals(List.of(List.of(text)), ExcelUtil.readRowsFromSheet(new ByteArrayInputStream(out.toByteArray()), 0, true, RowMappers.DEFAULT));

        out.reset();
        assertThrows(IllegalArgumentException.class, () -> ExcelUtil.writeRowsToSheet("Data", List.of(text + "z"), List.of(), sheet -> {
        }, out, ExcelFormat.XLSX));
        assertEquals(0, out.size());
    }

    @ParameterizedTest
    @EnumSource(ExcelFormat.class)
    void invalidWorkbookTextFailsBeforeReplacingTheDestination(final ExcelFormat format, @TempDir final Path dir) throws IOException {
        final Path file = Files.writeString(dir.resolve("data." + format), "existing");

        for (final String invalid : List.of("a\u0001b", "\u000B", "\uFFFE", "a\uFFFF", "\uD800", "\uDC00b")) {
            assertThrows(IllegalArgumentException.class, () -> ExcelUtil.writeRowsToSheet(invalid, List.of("h"), List.of(), file.toFile()));
        }

        assertThrows(IllegalArgumentException.class, () -> ExcelUtil.writeRowsToSheet("Data", List.of("\uD800"), List.of(), file.toFile()));
        assertThrows(IllegalArgumentException.class,
                () -> ExcelUtil.writeDatasetToSheet("Data", N.newDataset(List.of("h"), List.of(List.of("value\uDC00"))), file.toFile()));
        assertEquals("existing", Files.readString(file));
    }

    @ParameterizedTest
    @EnumSource(ExcelFormat.class)
    void sparseDefaultExtractionMatchesCustomExtraction(final ExcelFormat format) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        ExcelUtil.writeRowsToSheet("Data", List.of("A"), List.of(List.of("left")), sheet -> {
            final Row row = sheet.createRow(3);
            row.createCell(255).setCellValue("right");
            row.createCell(1).setBlank();
            sheet.createRow(6);
        }, out, format);

        final byte[] bytes = out.toByteArray();
        final Dataset actual = ExcelUtil.readDatasetFromSheet(new ByteArrayInputStream(bytes), 0, RowExtractors.DEFAULT);
        final Dataset custom = ExcelUtil.readDatasetFromSheet(new ByteArrayInputStream(bytes), 0, RowExtractors.create(ExcelUtil.CELL_GETTER));
        assertEquals(custom, actual);
        assertEquals(3, actual.size());
        assertNull(actual.get(0, 255));
        assertEquals("", actual.get(1, 1));
        assertEquals("right", actual.get(1, 255));
        assertNull(actual.get(2, 255));
    }
}
