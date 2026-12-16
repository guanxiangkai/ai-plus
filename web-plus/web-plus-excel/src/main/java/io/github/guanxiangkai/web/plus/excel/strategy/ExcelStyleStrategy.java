package io.github.guanxiangkai.web.plus.excel.strategy;

import cn.idev.excel.write.handler.WriteHandler;

import java.util.List;

/**
 * Excel 样式策略。自定义实现应在每次导出时创建独立的有状态处理器。
 *
 * @author guanxiangkai
 * @since 1.0.0
 */
public interface ExcelStyleStrategy {

    List<WriteHandler> getWriteHandlers();

    String getName();
}

