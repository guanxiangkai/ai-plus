dependencies {
    api(libs.reactor.core)
    implementation(libs.resilience4j.bulkhead)
    implementation(libs.resilience4j.circuitbreaker)
    testImplementation(libs.reactor.test)
}
