dependencies {
    compileOnlyApi(projects.viaversionCommon)
    compileOnly(libs.velocity) {
        // Requires Java 17
        exclude("com.velocitypowered", "velocity-brigadier")
    }
    annotationProcessor(libs.velocity)
}

dependencies {
    testImplementation(rootProject.libs.bundles.junit)
    testImplementation(projects.viaversionCommon)
    testImplementation(rootProject.libs.guava)
    testImplementation(rootProject.libs.velocity)
    testRuntimeOnly(rootProject.libs.platformLauncher)
}
