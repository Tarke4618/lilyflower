plugins {
    kotlin("jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    sourceSets.main { kotlin.srcDir("../shared/src/main/kotlin") }
}
sourceSets.main { resources.srcDir("../shared/res") }

application {
    applicationName = "lilyflower"
    mainClass.set("lilyflower.DesktopKt")
    applicationDistribution.from(rootProject.tasks.named("nativeLinux")) { into("lib") }
    applicationDistribution.from(rootProject.tasks.named("prepareModels")) { into("models") }
    applicationDistribution.from("../shared/licenses") { into("licenses") }
    applicationDistribution.from("../LICENSE")
    applicationDistribution.from("../shared/sample") { into("sample") }
}

fun JavaForkOptions.localAssets() {
    systemProperty("java.library.path", rootProject.file("build/native/linux").absolutePath)
    systemProperty("lilyflower.models", rootProject.file("build/models").absolutePath)
    systemProperty("lilyflower.sample", rootProject.file("shared/sample").absolutePath)
}

tasks.named<JavaExec>("run") {
    dependsOn(":nativeLinux", ":prepareModels")
    localAssets()
}
tasks.test {
    dependsOn(":nativeLinux", ":prepareModels")
    localAssets()
    maxHeapSize = "512m"
}
tasks.jar { manifest.attributes("Implementation-Version" to project.version) }
tasks.distTar {
    compression = Compression.GZIP
    archiveExtension.set("tar.gz")
    archiveBaseName.set("lilyflower")
    archiveClassifier.set("linux-x86_64")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

// The upstream JAR includes Windows, macOS (including debug symbols) and
// ARM binaries. Keep the JVM classes, notices and Linux x86-64 native pair.
val onnxVersion = "1.23.2"
val onnxRuntime by configurations.creating { isCanBeConsumed = false }
val linuxOnnx by tasks.registering(Zip::class) {
    archiveFileName.set("onnxruntime-$onnxVersion-linux-x64.jar")
    destinationDirectory.set(layout.buildDirectory.dir("runtime"))
    from(provider { zipTree(onnxRuntime.singleFile) }) {
        exclude("ai/onnxruntime/native/osx-*/**", "ai/onnxruntime/native/win-*/**",
            "ai/onnxruntime/native/linux-aarch64/**")
    }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

dependencies {
    implementation("org.jetbrains.compose.desktop:desktop-jvm-linux-x64:1.9.3")
    implementation("org.jetbrains.compose.material3:material3-desktop:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("com.composables:icons-lucide:1.1.0")
    onnxRuntime("com.microsoft.onnxruntime:onnxruntime:$onnxVersion")
    implementation(files(linuxOnnx))
    implementation("com.drewnoakes:metadata-extractor:2.19.0")
    testImplementation(kotlin("test-junit"))
}
