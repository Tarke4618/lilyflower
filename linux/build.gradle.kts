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

// Load the shared objects directly from the installation. Extracting them from
// the upstream multi-platform JAR on every launch also requires executable /tmp.
val onnxVersion = "1.23.2"
val onnxRuntime by configurations.creating { isCanBeConsumed = false }
val onnxFiles = provider { zipTree(onnxRuntime.singleFile) }
val linuxNatives by tasks.registering(Sync::class) {
    from(onnxFiles) {
        include("ai/onnxruntime/native/linux-x64/*.so")
        eachFile { path = name }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("runtime/onnx"))
}
val linuxOnnx by tasks.registering(Zip::class) {
    archiveFileName.set("onnxruntime-$onnxVersion-java.jar")
    destinationDirectory.set(layout.buildDirectory.dir("runtime"))
    from(onnxFiles) { exclude("**/*.so", "**/*.dylib", "**/*.dll", "**/*.pdb", "ai/onnxruntime/native/**") }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

// Lucide emits one class per icon. Compile against the same subset that ships,
// so an unresolved icon is a build error rather than a missing class at runtime.
val lucide by configurations.creating { isCanBeConsumed = false }
val linuxIcons by tasks.registering(Zip::class) {
    archiveFileName.set("lilyflower-icons.jar")
    destinationDirectory.set(layout.buildDirectory.dir("runtime"))
    val sources = kotlin.sourceSets.main.get().kotlin
    inputs.files(sources)
    from(provider {
        val pattern = Regex("""\bLucide\.([A-Z][A-Za-z0-9]*)""")
        val icons = sources.files.flatMap { file ->
            pattern.findAll(file.readText()).map { "**/${it.groupValues[1]}Kt.class" }
        }.toSet()
        zipTree(lucide.singleFile).matching {
            include("META-INF/**", "**/Lucide.class")
            include(icons)
        }
    })
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

application {
    applicationName = "lilyflower"
    mainClass.set("lilyflower.DesktopKt")
    // Keep HotSpot's lightweight compiler for the UI. The compute-intensive
    // inference and similarity kernels already run in native code.
    applicationDefaultJvmArgs = listOf("-XX:TieredStopAtLevel=1")
    applicationDistribution.from(rootProject.tasks.named("nativeLinux")) { into("lib") }
    applicationDistribution.from(linuxNatives) { into("lib") }
    applicationDistribution.from(rootProject.tasks.named("prepareModels")) { into("models") }
    applicationDistribution.from("../shared/licenses") { into("licenses") }
    applicationDistribution.from("licenses") { into("licenses") }
    applicationDistribution.from("../LICENSE")
    applicationDistribution.from("../shared/sample") { into("sample") }
}

fun JavaForkOptions.localAssets() {
    systemProperty("java.library.path", rootProject.file("build/native/linux").absolutePath)
    systemProperty("onnxruntime.native.path", layout.buildDirectory.dir("runtime/onnx").get().asFile.absolutePath)
    systemProperty("lilyflower.models", rootProject.file("build/models").absolutePath)
    systemProperty("lilyflower.sample", rootProject.file("shared/sample").absolutePath)
}

tasks.named<JavaExec>("run") {
    dependsOn(":nativeLinux", ":prepareModels", linuxNatives)
    localAssets()
}
tasks.test {
    dependsOn(":nativeLinux", ":prepareModels", linuxNatives)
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

dependencies {
    implementation("org.jetbrains.compose.desktop:desktop-jvm-linux-x64:1.9.3")
    implementation("org.jetbrains.compose.material3:material3-desktop:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    lucide("com.composables:icons-lucide-jvm:1.1.0") { isTransitive = false }
    implementation(files(linuxIcons))
    onnxRuntime("com.microsoft.onnxruntime:onnxruntime:$onnxVersion")
    implementation(files(linuxOnnx))
    implementation("com.drewnoakes:metadata-extractor:2.19.0")
    testImplementation(kotlin("test-junit"))
}
