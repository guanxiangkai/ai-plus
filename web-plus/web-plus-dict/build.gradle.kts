dependencies {
    api(projects.webPlusCore)
    api(plusModule("redis-plus-cache-starter"))
    compileOnly(libs.bundles.dict.compileOnly)
    testImplementation(libs.bundles.dict.compileOnly)
    testImplementation(plusModule("redis-plus-cache-starter"))
    annotationProcessor(libs.spring.boot.configuration.processor)
}
