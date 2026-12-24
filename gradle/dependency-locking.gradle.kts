// Resolve even configurations skipped by NO-SOURCE tasks. Never publish locks as constraints.
val lockedScopes = setOf(
    "compileClasspath", "runtimeClasspath", "annotationProcessor",
    "testCompileClasspath", "testRuntimeClasspath", "testAnnotationProcessor",
) + if (project.name == "web-plus-log") {
    setOf("runtimeConsumerCompileClasspath", "runtimeConsumerRuntimeClasspath", "runtimeConsumerAnnotationProcessor")
} else emptySet()
dependencyLocking {
    lockMode.set(LockMode.STRICT)
}
val verifyLocks = tasks.register("verifyDependencyLocks") {
    group = "verification"
    inputs.files(lockedScopes.map { configurations.named(it) })
    doLast {
        logger.info("Verified dependency locks for {} files", inputs.files.files.size)
    }
}
lockedScopes.forEach { scope ->
    configurations.matching { it.name == scope }.configureEach {
        resolutionStrategy.activateDependencyLocking()
    }
}
tasks.named("check") { dependsOn(verifyLocks) }
