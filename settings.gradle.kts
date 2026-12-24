pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "LensFlow"
include(":ace-camera", ":app", ":core", ":camera-android")

// Explicit local-only plugin module. No vendor repository, credentials or binaries in this checkout.
val embeddedFull=providers.gradleProperty("lensflowFullEdition").orNull=="true"
val externalAceDir=providers.gradleProperty("lensflowAceVendorDir").orNull
val externalCanonDir=providers.gradleProperty("lensflowCanonAdapterDir").orNull
require(!embeddedFull || (externalAceDir==null && externalCanonDir==null)) { "Choose embedded full edition or legacy external adapters, not a mix" }
val aceVendorDir=externalAceDir ?: if(embeddedFull)file("adapters/ace-vendor-local").canonicalPath else null
if(!aceVendorDir.isNullOrBlank()){
    val candidate=file(aceVendorDir).canonicalFile
    require(candidate.isAbsolute && candidate.isDirectory && candidate.resolve("build.gradle.kts").isFile &&
        (if(embeddedFull) candidate==file("adapters/ace-vendor-local").canonicalFile else !candidate.toPath().startsWith(rootDir.canonicalFile.toPath()))) { "Expected a separate owner-provisioned Ace vendor module" }
    include(":ace-vendor-local");project(":ace-vendor-local").projectDir=candidate
    dependencyResolutionManagement.repositories {
        maven {
            name="insta360Developer"
            url=uri("https://androidsdk.insta360.com/repository/maven-public/")
            credentials(org.gradle.api.credentials.PasswordCredentials::class)
            content { includeGroupByRegex("com[.]arashivision([.].*)?");includeGroupByRegex("com[.]insta360([.].*)?") }
        }
    }
}

val canonPrivate=externalCanonDir ?: if(embeddedFull)file("adapters/canon").canonicalPath else null
if(!canonPrivate.isNullOrBlank()){
    val dir=file(canonPrivate).canonicalFile
    require(dir.isAbsolute && dir.isDirectory && dir.resolve("src/main/kotlin").isDirectory && (if(embeddedFull) dir==file("adapters/canon").canonicalFile else !dir.toPath().startsWith(rootDir.canonicalFile.toPath()))) { "Specify the separate, approved Canon adapter source directory outside the repository" }
}
require((canonPrivate!=null)==(aceVendorDir!=null)) { "Private dual-camera variant requires both adapters; never mix partially provisioned editions" }
