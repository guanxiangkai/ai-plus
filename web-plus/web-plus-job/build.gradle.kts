dependencies {
    api(libs.powerjob.worker.starter)
    implementation(projects.webPlusCore)
    // PowerJob 对外公开两种传输实现，消费端编译和运行均须解析到相同的协议依赖。
    api(libs.vertx.core)
    api(libs.vertx.web)
    api(libs.powerjob.guava)
    api(libs.powerjob.io)
    api(libs.powerjob.scala)
}
