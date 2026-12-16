package io.github.guanxiangkai.web.plus.excel.strategy;

import io.github.guanxiangkai.web.plus.excel.enums.ExcelStyleType;

import java.util.EnumMap;
import java.util.Map;

/**
 * Excel 样式策略工厂
 *
 * @author guanxiangkai
 * @since 1.0.0
 */
public class ExcelStyleStrategyFactory {

    private final Map<ExcelStyleType, ExcelStyleStrategy> strategies;

    /** 使用内置的五种样式。 */
    public ExcelStyleStrategyFactory() {
        this(Map.of());
    }

    /** 仅替换指定场景的策略。配置按实例隔离，构造后不会受原集合变更影响。 */
    public ExcelStyleStrategyFactory(Map<ExcelStyleType, ExcelStyleStrategy> overrides) {
        var registry = new EnumMap<ExcelStyleType, ExcelStyleStrategy>(ExcelStyleType.class);
        registry.put(ExcelStyleType.DEFAULT, DefaultStyleStrategy.INSTANCE);
        registry.put(ExcelStyleType.PROFESSIONAL, ProfessionalStyleStrategy.INSTANCE);
        registry.put(ExcelStyleType.MINIMAL, MinimalStyleStrategy.INSTANCE);
        registry.put(ExcelStyleType.COLORFUL, ColorfulStyleStrategy.INSTANCE);
        registry.put(ExcelStyleType.PRINT, PrintStyleStrategy.INSTANCE);
        registry.putAll(overrides);
        this.strategies = Map.copyOf(registry);
    }

    /** 空值使用当前实例的默认策略。 */
    public ExcelStyleStrategy getStrategy(ExcelStyleType styleType) {
        return strategies.get(styleType == null ? ExcelStyleType.DEFAULT : styleType);
    }

    /** 通过样式编码查找同一注册表中的策略。 */
    public ExcelStyleStrategy getStrategyByCode(String code) {
        return getStrategy(code == null ? null : ExcelStyleType.fromCode(code));
    }
}
