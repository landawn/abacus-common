package com.landawn.abacus.poi;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
public class ExcelWideRowRegressionTest {

    @Test
    void sparsePhysicalCellsMatchIndexedLookupsForAllMissingCellPolicies() throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            final Row row = workbook.createSheet().createRow(0);
            row.createCell(4).setBlank();
            row.createCell(128).setCellValue(5.5);
            row.createCell(200).setCellValue(true);
            row.createCell(256).setCellFormula("A1+1");
            row.createCell(513).setCellValue("last");

            for (final Row.MissingCellPolicy policy : Row.MissingCellPolicy.values()) {
                workbook.setMissingCellPolicy(policy);
                assertEquals(ExcelUtil.RowMappers.toList(ExcelUtil.CELL_GETTER::apply).apply(row), ExcelUtil.RowMappers.DEFAULT.apply(row));
                assertEquals(ExcelUtil.RowMappers.toList(ExcelUtil.CELL_TO_STRING::apply).apply(row),
                        ExcelUtil.RowMappers.toList(ExcelUtil.CELL_TO_STRING).apply(row));

                for (final String delimiter : new String[] { null, "", ",", "::", "\uD83D\uDE00" }) {
                    assertEquals(ExcelUtil.RowMappers.toDelimitedString(delimiter, ExcelUtil.CELL_TO_STRING::apply).apply(row),
                            ExcelUtil.RowMappers.toDelimitedString(delimiter).apply(row));
                }

                for (final int width : new int[] { 4, 256, 257, 514, 520 }) {
                    final String[] header = new String[width];
                    final Object[] expected = new Object[width + 2];
                    Arrays.fill(expected, "old");
                    final Object[] actual = expected.clone();
                    ExcelUtil.RowExtractors.create(ExcelUtil.CELL_GETTER::apply).accept(header, row, expected);
                    ExcelUtil.RowExtractors.DEFAULT.accept(header, row, actual);
                    assertArrayEquals(expected, actual);
                }

                assertEquals(5, row.getPhysicalNumberOfCells());
            }
        }
    }
}
