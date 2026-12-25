pluginManagement {
    val flutterSdkPath =
        run {
            val properties = java.util.Properties()
            file("local.properties").inputStream().use { properties.load(it) }
            var flutterSdkPath = properties.getProperty("flutter.sdk")
            if (flutterSdkPath == null) {
                flutterSdkPath = System.getenv("FLUTTER_ROOT")
            }
            requireNotNull(flutterSdkPath) { "flutter.sdk not set in local.properties and FLUTTER_ROOT not set in environment" }
            flutterSdkPath
        }

    includeBuild("$flutterSdkPath/packages/flutter_tools/gradle")

    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

plugins {
    id("dev.flutter.flutter-plugin-loader") version "1.0.0"
    id("com.android.application") version "8.1.3" apply false
    id("org.jetbrains.kotlin.android") version "1.11.0" apply false
}

include(":app")