plugins { id("com.android.application"); id("org.jetbrains.kotlin.plugin.compose") }
val externalAce=findProject(":ace-vendor-local")!=null
val embeddedFull=providers.gradleProperty("lensflowFullEdition").orNull=="true"
val privateEdition=externalAce && (embeddedFull || providers.gradleProperty("lensflowCanonAdapterDir").isPresent)
val privateResources=providers.gradleProperty("lensflowPrivateResourcesDir").orNull?.let(::file)?.canonicalFile ?: if(embeddedFull)rootProject.file("adapters/ace-secure").canonicalFile else null
require(!privateEdition || (privateResources!=null && privateResources.resolve("AndroidManifest.xml").isFile && (if(embeddedFull)privateResources==rootProject.file("adapters/ace-secure").canonicalFile else !privateResources.toPath().startsWith(rootDir.canonicalFile.toPath())))) { "Private edition resources must be explicitly provisioned" }
val aceLocalHttp=externalAce && providers.gradleProperty("lensflowAceLocalHttp").orNull=="true"
val requestedPlatform = 37
android {
    namespace = "dev.lensflow.app"; compileSdk { version = release(37) { minorApiLevel = 0 } }
    defaultConfig { applicationId = if(privateEdition)"dev.lensflow.app" else "dev.lensflow.app.community"; buildConfigField("boolean","PRIVATE_CAMERA_EDITION",privateEdition.toString());minSdk = 31; targetSdk = 37; versionCode = 7; versionName = "0.3.2"; if(externalAce)ndk { abiFilters += "arm64-v8a" }; manifestPlaceholders["lensflowPolicyResource"]=if(aceLocalHttp)"@xml/ace_camera_network" else "@xml/lensflow_tls_only" }
    buildTypes { getByName("debug") { applicationIdSuffix=".preview"; versionNameSuffix="-debug" } }
    if(externalAce)sourceSets.getByName("main").manifest.srcFile(privateResources!!.resolve("AndroidManifest.xml"))
    if(aceLocalHttp)sourceSets.getByName("main").res.srcDir(privateResources!!.resolve("res"))
    if(externalAce)packaging.jniLibs.useLegacyPackaging=false
    if(!externalAce)sourceSets.getByName("main").kotlin.srcDir("src/ace-off/java")
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    
}
dependencies {
    if(externalAce)implementation(project(":ace-vendor-local"))
    implementation(project(":ace-camera")); implementation(project(":core")); implementation(project(":camera-android"))
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.compose.ui:ui"); implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    testImplementation("junit:junit:4.13.2")
}

// Do not ship compatibility builds assembled against an older local platform.
tasks.configureEach { if(name=="preReleaseBuild") doFirst { require(requestedPlatform>=37){"正式编译要求 Android Platform 37；低平台仅用于 debug 构建验证。"} } }

// Small side-by-side preview. A lost RC3 test key cannot safely update its application.
android {
    buildTypes {
        create("compact") {
            initWith(getByName("release"))
            applicationIdSuffix = if(externalAce)".preview.compact.ace.sdk" else ".preview"
            if(privateEdition) signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            matchingFallbacks += listOf("release")
        }
    }
    sourceSets.getByName("compact") {
        kotlin.srcDir("src/debug/java") // Deliberately include the labelled local synthetic gallery.
        manifest.srcFile("src/debug/AndroidManifest.xml") // Manual, user-selected local updates only.
    }
}
