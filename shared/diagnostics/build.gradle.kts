plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}
kotlin { jvmToolchain(21) }
dependencies {
    api(project(":shared:domain"))
    api(project(":shared:ai-contracts"))
    testImplementation(libs.junit)
}
