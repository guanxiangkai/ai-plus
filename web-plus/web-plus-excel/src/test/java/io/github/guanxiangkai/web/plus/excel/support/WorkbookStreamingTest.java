package io.github.guanxiangkai.web.plus.excel.support;

import io.github.guanxiangkai.web.plus.excel.core.DefaultExcelOperations;
import io.github.guanxiangkai.web.plus.excel.model.ExportContext;
import io.github.guanxiangkai.web.plus.excel.strategy.ExcelStyleStrategyFactory;
import io.github.guanxiangkai.web.plus.excel.enums.ExcelStyleType;
import io.github.guanxiangkai.web.plus.excel.strategy.ExcelStyleStrategy;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;

import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WorkbookStreamingTest {
    public static final class Row {
        private String label;

        public String getLabel() { return label; }
        public void setLabel(String label) { this.label = label; }
    }

    @Test
    void customStyleIsLocalToOneFactoryAndSharedByAllLookupModes() {
        var selected = new java.util.concurrent.atomic.AtomicInteger();
        var replacement = new ExcelStyleStrategy() {
            @Override
            public List<cn.idev.excel.write.handler.WriteHandler> getWriteHandlers() {
                selected.incrementAndGet();
                return List.of();
            }

            @Override
            public String getName() { return "custom"; }
        };
        var styles = new java.util.EnumMap<ExcelStyleType, ExcelStyleStrategy>(ExcelStyleType.class);
        styles.put(ExcelStyleType.DEFAULT, replacement);
        var custom = new ExcelStyleStrategyFactory(styles);
        styles.clear();
        assertThat(custom.getStrategyByCode("DEFAULT")).isSameAs(replacement);
        assertThat(custom.getStrategy(null)).isSameAs(replacement);
        assertThat(custom.getStrategy(ExcelStyleType.PRINT)).isNotSameAs(replacement);
        assertThat(new ExcelStyleStrategyFactory().getStrategy(null)).isNotSameAs(replacement);
        new DefaultExcelOperations(custom).export(ExportContext.of("test", Row.class, List.of()));
        assertThat(selected.get()).isOne();
    }

    @Test
    void streamedWorkbookCanBeReadBack() throws Exception {
        var row = new Row();
        row.setLabel("样例");
        var context = ExportContext.of("example", Row.class, List.of(row));
        var ops = new DefaultExcelOperations(new ExcelStyleStrategyFactory());
        var bytes = DataBufferUtils.join(ExcelSupport.exportChunks(ops, context,
                DefaultDataBufferFactory.sharedInstance)).block(Duration.ofSeconds(20));
        assertThat(bytes).isNotNull();
        try (var input = bytes.asInputStream(true); var book = WorkbookFactory.create(input)) {
            assertThat(book.getSheetAt(0).getRow(1).getCell(0).getStringCellValue()).isEqualTo("样例");
        }
    }

    @Test
    void multiSheetWorkbookIsFinalizedBeforeReadingBytes() throws Exception {
        var sheets = new LinkedHashMap<String, List<Row>>();
        sheets.put("甲", List.of());
        sheets.put("乙", List.of());
        var file = ExcelSupport.exportMultiSheet(Row.class, sheets).block(Duration.ofSeconds(20));
        try (var book = WorkbookFactory.create(new ByteArrayInputStream(file))) {
            assertThat(book.getNumberOfSheets()).isEqualTo(2);
            assertThat(book.getSheetName(1)).isEqualTo("乙");
        }
    }
}
