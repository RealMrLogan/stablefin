plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
}

val ktlint by configurations.creating

dependencies {
    ktlint(libs.ktlint) {
        attributes { attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL)) }
    }
}

tasks.register<JavaExec>("style") {
    group = "verification"
    description = "Checks the Kotlin code style. Add --args=--format to fix it."
    classpath = ktlint
    mainClass = "com.pinterest.ktlint.Main"
    // Newer Java versions warn about access that the Kotlin compiler inside ktlint needs.
    jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED")
    val kotlin = fileTree(rootDir) {
        include("*/src/**/*.kt", "*.kts", "*/*.kts")
    }
    inputs.files(kotlin, ".editorconfig")
    argumentProviders.add { listOf("--relative", "**/src/**/*.kt", "*.kts", "*/*.kts") }
}
