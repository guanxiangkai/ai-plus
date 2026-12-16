dependencies {
    api(projects.webPlusCore)
    api(libs.jakarta.persistence.api)
    api(libs.hibernate.core)
    api(plusModule("jpa-plus-field"))
    api(plusModule("jpa-plus-interceptor"))
}
