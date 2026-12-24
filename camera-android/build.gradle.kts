plugins { id("com.android.library") }
val privateCanon=providers.gradleProperty("lensflowCanonAdapterDir").orNull?.let(::file) ?: if(providers.gradleProperty("lensflowFullEdition").orNull=="true")rootProject.file("adapters/canon") else null
android {
    namespace = "dev.lensflow.camera"; compileSdk { version = release(37) { minorApiLevel = 0 } }
    defaultConfig { minSdk = 31 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
androidComponents.onVariants { variant ->
    val mainDir = privateCanon?.resolve("src/main/kotlin") ?: file("src/publicWireless/kotlin")
    require(mainDir.isDirectory)
    checkNotNull(variant.sources.kotlin).addStaticSourceDirectory(mainDir.absolutePath)
    if (privateCanon != null) {
        val testDir = privateCanon.resolve("src/test/kotlin")
        if (testDir.isDirectory) variant.hostTests.values.forEach { it.sources.kotlin?.addStaticSourceDirectory(testDir.absolutePath) }
    }
}
dependencies { implementation(project(":core")); testImplementation("junit:junit:4.13.2"); testImplementation("org.json:json:20240303") }
