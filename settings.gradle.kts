pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "LensFlow"
include(":ace-camera", ":app", ":core", ":camera-android")

// Explicit local-only plugin module. No vendor repository, credentials or binaries in this checkout.
val aceVendorDir=providers.gradleProperty("lensflowAceVendorDir").orNull
if(!aceVendorDir.isNullOrBlank()){
    val candidate=file(aceVendorDir).canonicalFile
    require(candidate.isAbsolute && candidate.isDirectory && candidate.resolve("build.gradle.kts").isFile &&
        !candidate.toPath().startsWith(rootDir.canonicalFile.toPath())) { "Expected a separate owner-provisioned Ace vendor module" }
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

val canonPrivate=providers.gradleProperty("lensflowCanonAdapterDir").orNull
if(!canonPrivate.isNullOrBlank()){
    val dir=file(canonPrivate).canonicalFile
    require(dir.isAbsolute && dir.isDirectory && dir.resolve("src/main/kotlin").isDirectory && !dir.toPath().startsWith(rootDir.canonicalFile.toPath())) { "Specify the separate, approved Canon adapter source directory outside the repository" }
}
require((canonPrivate!=null)==(aceVendorDir!=null)) { "Private dual-camera variant requires both adapters; never mix partially provisioned editions" }
