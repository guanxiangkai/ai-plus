package io.github.guanxiangkai.web.plus.core.delivery;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** 按标识精确匹配的不可变渠道索引。渠道实例本身的并发安全由实现方保证。 */
public final class ChannelRegistry<T> {
    private final Map<String, DeliveryChannel<T>> channels;

    /** 在装配时拒绝空标识或重复注册，避免静默覆盖已有渠道。 */
    public ChannelRegistry(Collection<? extends DeliveryChannel<T>> channels) {
        Map<String, DeliveryChannel<T>> index = new HashMap<>();
        for (DeliveryChannel<T> channel : Objects.requireNonNull(channels, "channels")) {
            String id = validateId(Objects.requireNonNull(channel, "channel").id());
            if (index.putIfAbsent(id, channel) != null) {
                throw new IllegalArgumentException("重复的投递渠道: " + id);
            }
        }
        this.channels = Map.copyOf(index);
    }

    /** 获取已注册的渠道，未知标识抛出 IllegalArgumentException。 */
    public DeliveryChannel<T> require(String id) {
        DeliveryChannel<T> channel = channels.get(validateId(id));
        if (channel == null) {
            throw new IllegalArgumentException("未注册的投递渠道: " + id);
        }
        return channel;
    }

    private static String validateId(String id) {
        if (id == null || id.isBlank() || !id.equals(id.strip())) {
            throw new IllegalArgumentException("渠道标识不能为空或包含首尾空白");
        }
        return id;
    }
}
