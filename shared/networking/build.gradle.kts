plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    api(project(":shared:measurement-contracts"))
    api(project(":shared:domain"))
    api(project(":shared:ai-contracts"))
    api(project(":shared:consent"))
    api(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
}
