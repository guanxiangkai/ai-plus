dependencies {
    api(projects.webPlusWeb)
    api(projects.webPlusEntity)
    api(projects.webPlusLog)
    api(plusModule("jpa-plus-starter"))
    compileOnly(libs.spring.boot.autoconfigure)
    annotationProcessor(libs.spring.boot.configuration.processor)
}
