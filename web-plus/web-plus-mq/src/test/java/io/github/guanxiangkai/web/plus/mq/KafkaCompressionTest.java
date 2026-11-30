package io.github.guanxiangkai.web.plus.mq;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.common.compress.Compression;
import org.apache.kafka.common.record.internal.MemoryRecords;
import org.apache.kafka.common.record.internal.SimpleRecord;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaCompressionTest {

    @Test
    void readsLz4CompressedRecords() {
        assertRoundTrip(Compression.lz4().build());
    }

    @Test
    void readsSnappyCompressedRecords() {
        assertRoundTrip(Compression.snappy().build());
    }

    private static void assertRoundTrip(Compression compression) {
        byte[] value = "Kafka 压缩记录".repeat(8).getBytes(StandardCharsets.UTF_8);
        var batch = MemoryRecords.withRecords(compression, new SimpleRecord(value));
        var records = batch.records().iterator();

        assertThat(records.next().value()).isEqualTo(ByteBuffer.wrap(value));
        assertThat(records.hasNext()).isFalse();
    }
}
