pluginManagement {
    // The Flutter Gradle plugin is built from the installed
    // Flutter SDK (add-to-app). local.properties must set
    // flutter.sdk (and sdk.dir); see README "Build it yourself".
    val flutterSdkPath = run {
        val properties = java.util.Properties()
        val localProperties = file("local.properties")
        require(localProperties.exists()) {
            "local.properties not found. Create it with sdk.dir " +
                "and flutter.sdk lines (see README)."
        }
        localProperties.inputStream().use { properties.load(it) }
        val path = properties.getProperty("flutter.sdk")
        require(path != null) { "flutter.sdk not set in local.properties" }
        path
    }

    includeBuild("$flutterSdkPath/packages/flutter_tools/gradle")

    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("dev.flutter.flutter-plugin-loader") version "1.0.0"
    id("com.android.application") version "9.3.1" apply false
    id("com.android.library") version "9.3.1" apply false
    id("org.jetbrains.kotlin.android") version "2.4.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
}

rootProject.name = "WiccanSanctuary"
include(":app")

// Embeds the Flutter companion panels module
// (flutter_module/, add-to-app) as the :flutter library
// project. Run `flutter pub get` in flutter_module/ first so
// its generated .android/ library exists.
apply(from = "flutter_module/.android/include_flutter.groovy")
