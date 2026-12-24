plugins { id("com.android.library") }
android {
    namespace = "dev.lensflow.ace"
    compileSdk { version = release(37) { minorApiLevel = 0 } }
    defaultConfig { minSdk = 31 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    
}
dependencies { implementation(project(":core")); testImplementation("junit:junit:4.13.2") }
