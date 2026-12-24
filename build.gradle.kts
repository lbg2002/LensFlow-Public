buildscript { repositories { google(); mavenCentral(); gradlePluginPortal() }; dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.3.20") } }
plugins {
    id("com.android.application") version "9.2.0" apply false
    id("com.android.library") version "9.2.0" apply false
    kotlin("jvm") version "2.3.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.20" apply false
}
