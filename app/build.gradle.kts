plugins {
    id("com.android.application")
    // Kotlin support is built into AGP 9; only the Compose
    // compiler plugin is applied on top.
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.wiccansanctuary.viewer"
    // Flutter 3.50 defaults (compile/target SDK 36, NDK 28).
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.wiccansanctuary.viewer"
        minSdk = 26
        targetSdk = 36
        versionCode = 13
        versionName = "0.5.1"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-Wall", "-Wextra", "-Werror")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    lint {
        // Versions are pinned deliberately to the Flutter
        // 3.50 toolchain (Gradle 9.5, AGP 9.3.1, target SDK
        // 36). The three "newer version available" checks
        // (GradleDependency, AndroidGradlePluginVersion,
        // OldTargetApi) would only be satisfiable by
        // chasing every release past the pinned toolchain,
        // so they are off; every other lint check stays on.
        // Pinned versions are reviewed at each toolchain
        // upgrade (last: 0.4.0).
        disable += listOf(
            "GradleDependency",
            "AndroidGradlePluginVersion",
            "OldTargetApi",
        )
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
        allWarningsAsErrors = true
    }
}

dependencies {
    // Embedded Flutter companion panels (add-to-app module
    // in flutter_module/, included as :flutter by
    // settings.gradle.kts).
    implementation(project(":flutter"))
    // Pinned to the newest AndroidX releases that compile
    // against SDK 36 (Flutter 3.50's default): later Compose
    // BOMs, core-ktx 1.19+ and activity 1.13.1+ require
    // compileSdk 37+, which this deliberate upgrade does
    // not take. Reviewed at each toolchain upgrade.
    val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    testImplementation("junit:junit:4.13.2")
}
