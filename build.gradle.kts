// Every plugin is declared here with `apply false` so all modules share one build classpath.
// AGP 9 has built-in Kotlin: there is no kotlin-android plugin. Declaring kotlin-jvm here pins
// the Kotlin Gradle Plugin version that built-in Kotlin and the Compose compiler use.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.room) apply false
}
