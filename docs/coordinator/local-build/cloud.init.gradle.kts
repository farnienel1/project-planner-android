// Gradle init script for building in a cloud container only (build.sh passes it; the app never uses it).
// Maven Central limits the containers' shared address: it answers 429, or 404 for files that exist, and Gradle then
// remembers them as missing. Google's own copy of Maven Central has the same files and no such limit.
val central = "https://maven-central.storage-download.googleapis.com/maven2/"

fun RepositoryHandler.useGooglesCopy() = all {
    if (this is MavenArtifactRepository && url.host == "repo.maven.apache.org") setUrl(central)
}

beforeSettings {
    pluginManagement.repositories.useGooglesCopy()
    dependencyResolutionManagement.repositories.useGooglesCopy()
}

allprojects {
    buildscript.repositories.useGooglesCopy()
    repositories.useGooglesCopy()
}
