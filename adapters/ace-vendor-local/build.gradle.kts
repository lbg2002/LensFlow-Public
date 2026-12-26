plugins { id("com.android.library") }
android {
    namespace = "dev.lensflow.ace.binding"
    compileSdk { version = release(37) { minorApiLevel = 0 } }
    defaultConfig { minSdk=31; ndk { abiFilters += "arm64-v8a" } }
    compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
    
}
dependencies {
    implementation(project(":ace-camera"))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation(project(":core"))
    implementation("com.arashivision.sdk:sdk-camera:2.3.2")
    runtimeOnly("org.slf4j:slf4j-nop:1.7.36") // SDK uses SLF4J 1.7; concrete quiet binder, no suppression.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
