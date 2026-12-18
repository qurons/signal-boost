plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    api(project(":shared:measurement-contracts"))
    api(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
}
