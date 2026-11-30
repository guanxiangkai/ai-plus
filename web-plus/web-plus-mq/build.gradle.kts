dependencies {
    api(libs.spring.cloud.starter.stream.kafka)
    api(libs.reactor.core.micrometer)
    implementation(projects.webPlusCore)
    // 使 Kafka 压缩库的安全版本同时进入 Gradle 和 Maven 的消费运行时。
    runtimeOnly(libs.kafka.lz4)
    runtimeOnly(libs.kafka.snappy)
}
