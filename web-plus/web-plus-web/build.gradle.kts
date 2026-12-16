dependencies {
    api(projects.webPlusCore)
    api(projects.webPlusSecurity)
    api(libs.bundles.web.api)
    implementation(libs.hutool.core)
    implementation(libs.hutool.crypto)
    // 嵌套条件配置仅在消费应用显式引入 JPA Plus 时桥接用户与租户。
    compileOnly(plusModule("jpa-plus-field"))
    compileOnly(plusModule("jpa-plus-interceptor"))
    testImplementation(plusModule("jpa-plus-field"))
    testImplementation(plusModule("jpa-plus-interceptor"))
    compileOnly(libs.spring.boot.autoconfigure)
    annotationProcessor(libs.spring.boot.configuration.processor)
}
