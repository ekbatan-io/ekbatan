// Used by the workflows in .github/workflows, which copy it to ~/.gradle/init.d on GitHub's runners.
// Gradle then asks Google's copy of Maven Central for a library or plugin before it asks Maven Central
// itself. Maven Central answers "429 Too Many Requests" when GitHub's runners ask it too often, and
// that failed heavy verification; Google's copy has the same files. When the copy doesn't have a file
// (a release from the last few hours, or a plugin only the Gradle Plugin Portal has), Gradle goes on
// to the next repository as before.
//
// The copy goes right before Maven Central or the Gradle Plugin Portal, whichever comes first in a
// list of repositories: the Portal sends Gradle on to Maven Central for every file Maven Central has.
// A list with neither is left alone, as are publishing repositories. A build that looks in
// mavenLocal() first still does, so the examples keep getting Ekbatan from this commit, not a
// released one from the copy.

val copyName = "GoogleMavenCentral"
val copyUrl = "https://maven-central.storage-download.googleapis.com/maven2/"
val mavenCentralOrPortal = setOf("repo.maven.apache.org", "repo1.maven.org", "plugins.gradle.org")

fun RepositoryHandler.askTheCopyFirst() {
    if (findByName(copyName) != null) return
    val first = firstOrNull { it is MavenArtifactRepository && it.url.host in mavenCentralOrPortal } ?: return
    val copy = maven {
        name = copyName
        setUrl(copyUrl)
    }
    remove(copy)
    add(indexOf(first), copy)
}

settingsEvaluated {
    // No plugin repositories means the Gradle Plugin Portal alone. Naming it changes nothing else,
    // and lets the copy go before it.
    if (pluginManagement.repositories.isEmpty()) {
        pluginManagement.repositories.gradlePluginPortal()
    }
    pluginManagement.repositories.askTheCopyFirst()
    dependencyResolutionManagement.repositories.askTheCopyFirst()
}

// A project's own repositories, once its build file has declared them.
allprojects {
    afterEvaluate { repositories.askTheCopyFirst() }
}
