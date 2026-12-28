import ai.antigem.build.GenerateStringsTask

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "ai.antigem.i18ncore"
    compileSdk = 37
    compileSdkMinor = 2
    defaultConfig {
        minSdk = 24
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Use the same bounded, duplicate-rejecting reader as desktop and the language build.
abstract class ShareStrictJson : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: RegularFileProperty
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun copyReader() {
        source.get().asFile.copyTo(output.file("StrictJson.kt").get().asFile, overwrite = true)
    }
}

val shareStrictJson = tasks.register<ShareStrictJson>("shareStrictJson") {
    source.set(rootProject.file("buildSrc/src/main/kotlin/ai/antigem/build/StrictJson.kt"))
    output.set(layout.buildDirectory.dir("generated/strictJson"))
}

kotlin {
    jvmToolchain(21)
}

val generateStrings = tasks.register<GenerateStringsTask>("generateStrings") {
    englishJson.set(rootProject.layout.projectDirectory.file("app/src/main/assets/i18n/en.json"))
    outputDir.set(layout.buildDirectory.dir("generated/i18n/kotlin"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.kotlin?.addGeneratedSourceDirectory(shareStrictJson, ShareStrictJson::output)
        variant.sources.kotlin?.addGeneratedSourceDirectory(generateStrings, GenerateStringsTask::outputDir)
    }
}
