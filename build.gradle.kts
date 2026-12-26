plugins {
    id("com.android.application") version "8.13.2" apply false
    kotlin("android") version "2.2.21" apply false
    kotlin("jvm") version "2.2.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21" apply false
}

allprojects {
    version = providers.gradleProperty("lilyflowerVersion").get()
}

tasks.register<Exec>("prepareModels") {
    description = "Verify TinyCLIP and split the two encoders for offline use"
    inputs.files("tools/models.py", "tools/requirements.txt", "core-engine/assets/merges.txt")
    outputs.dir(layout.buildDirectory.dir("models"))
    commandLine(providers.environmentVariable("PYTHON").getOrElse("python3"), "tools/models.py")
}

listOf("Android", "Linux").forEach { target ->
    tasks.register<Exec>("native$target") {
        description = "Compile the Rust gallery engine for $target"
        inputs.files(fileTree("core-engine") { exclude("target/**") }, "tools/native.sh")
        inputs.property("abis", providers.environmentVariable("LILY_ABIS").orElse("all"))
        outputs.dir(layout.buildDirectory.dir("native/${target.lowercase()}"))
        commandLine("bash", "tools/native.sh", target.lowercase())
    }
}
