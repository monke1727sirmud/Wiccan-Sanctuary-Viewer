// Plugin versions live in settings.gradle.kts (Flutter
// add-to-app layout). Repositories are declared per project
// because the Flutter Gradle plugin adds its engine
// repository to the projects it configures.
allprojects {
    repositories {
        google()
        mavenCentral()
    }
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
