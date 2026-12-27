plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val supportedAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
val abiPackages = providers.gradleProperty("abiPackages").isPresent
val requestedAbis = providers.environmentVariable("LILY_ABIS").orNull?.takeIf { it.isNotBlank() }

// The APK is already a ZIP. Expose each compressed vocabulary page as an
// asset so Android can read a few pages without unpacking a second archive.
val androidModels by tasks.registering(Sync::class) {
    dependsOn(":prepareModels")
    val models = rootProject.layout.buildDirectory.dir("models")
    from(models) { include("image.onnx", "text.onnx") }
    from(zipTree(models.map { it.file("tokens.zip") })) { into("tokens") }
    into(layout.buildDirectory.dir("runtime/models"))
}

android {
    namespace = "io.github.tarke4618.lilyflower"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = namespace
        minSdk = 24
        targetSdk = 36
        versionCode = providers.gradleProperty("lilyflowerCode").get().toInt()
        versionName = project.version.toString()
        if (!abiPackages) ndk {
            abiFilters += supportedAbis
            requestedAbis?.let {
                abiFilters.retainAll(it.trim().split(Regex("\\s+")).toSet())
                require(abiFilters.isNotEmpty()) { "LILY_ABIS must include a supported Android ABI" }
            }
        }
    }
    // Release CI also builds a smaller, standalone download for ARM64 phones.
    if (abiPackages) splits.abi {
        require(requestedAbis == null) { "Unset LILY_ABIS when building all APKs" }
        isEnable = true
        reset()
        include(*supportedAbis.toTypedArray())
        isUniversalApk = true
    }
    sourceSets.getByName("main") {
        java.srcDir("../shared/src/main/kotlin")
        res.srcDir("../shared/res")
        assets.srcDirs(androidModels, "../shared/licenses", "../shared/sample")
        jniLibs.srcDir("../build/native/android")
    }
    androidResources.noCompress += "z"
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    packaging {
        jniLibs.useLegacyPackaging = true
        // The universal split includes every ABI found in dependencies. The
        // ONNX AAR also carries 32-bit x86, for which there is no Rust engine.
        jniLibs.excludes += "**/x86/**"
        resources.excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1")
    }
}

kotlin.compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
tasks.named("preBuild") { dependsOn(androidModels, ":nativeAndroid") }

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-ui:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.composables:icons-lucide:1.1.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.23.2")
}
