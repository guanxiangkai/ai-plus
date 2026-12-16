package io.github.guanxiangkai.web.plus.core.delivery;

/**
 * 一种同步投递方式。由调用方选择渠道并管理重试、存储和事务边界。
 *
 * @param <T> 渠道接受的消息类型
 */
public interface DeliveryChannel<T> {
    /** 稳定且在当前注册表内唯一的非空标识。 */
    String id();

    /** 尝试投递一次，失败时抛出异常。同一事件的重复投递须使用同一 eventId。 */
    void deliver(String eventId, T payload);
}
