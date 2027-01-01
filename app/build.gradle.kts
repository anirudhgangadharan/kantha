import java.security.MessageDigest

plugins {
    id("com.android.application") version "8.10.1"
    id("org.jetbrains.kotlin.android") version "2.1.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
}

android {
    namespace = "com.pocketflow.dictation"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.pocketflow.dictation"
        minSdk = 26
        targetSdk = 36
        versionCode = 17
        versionName = "1.1.4"

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        create("developer") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".developer"
            versionNameSuffix = "-developer"
        }
    }

    flavorDimensions += "connectivity"
    productFlavors {
        create("offline") { dimension = "connectivity" }
        create("connected") {
            dimension = "connectivity"
            applicationIdSuffix = ".connected"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.15.1")
}

abstract class BuildTinyAsr : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val nativeSources: DirectoryProperty

    @get:Input
    abstract val toolchainVersion: Property<String>

    @get:Internal
    abstract val ndkDirectory: DirectoryProperty

    @get:LocalState
    abstract val cargoTarget: DirectoryProperty

    @get:OutputDirectory
    abstract val jniLibraries: DirectoryProperty

    @get:javax.inject.Inject
    abstract val execOperations: org.gradle.process.ExecOperations

    @TaskAction
    fun build() {
        val sources = nativeSources.get().asFile
        execOperations.exec {
            commandLine(
                "bash", sources.resolve("build-android.sh"), sources, ndkDirectory.get().asFile,
                jniLibraries.get().asFile, cargoTarget.get().asFile,
            )
        }
    }
}

val buildTinyAsr by tasks.registering(BuildTinyAsr::class) {
    nativeSources.set(rootProject.layout.projectDirectory.dir("native"))
    toolchainVersion.set("rust-1.92.0-ndk-28.2.13676358")
    ndkDirectory.set(androidComponents.sdkComponents.ndkDirectory)
    jniLibraries.set(layout.buildDirectory.dir("generated/tinyasr/jniLibs"))
    cargoTarget.set(layout.buildDirectory.dir("intermediates/tinyasr/cargo"))
}

abstract class BundleOfflineModels : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: DirectoryProperty

    @get:OutputDirectory
    abstract val destination: DirectoryProperty

    @TaskAction
    fun bundle() {
        val expected = mapOf(
            "en-ru-uk.tzf.gz" to "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53",
            "silero_vad.onnx.gz" to "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
        )
        val models = destination.dir("models").get().asFile
        models.mkdirs()
        for ((name, hash) in expected) {
            val archive = source.file(name).get().asFile
            check(archive.isFile) { "Place the pinned TinyASR archive at model-bundle/models/$name." }
            val digest = MessageDigest.getInstance("SHA-256")
            archive.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } == hash) {
                "Pinned SHA-256 mismatch for $name."
            }
            // The Android asset merger expands files ending in .gz. Keep the archive bytes.
            archive.copyTo(models.resolve("$name.pack"), overwrite = true)
        }
    }
}

val bundleOfflineModels by tasks.registering(BundleOfflineModels::class) {
    source.set(rootProject.layout.projectDirectory.dir("model-bundle/models"))
    destination.set(layout.buildDirectory.dir("generated/offlineModelAssets"))
}

androidComponents.onVariants { variant ->
    variant.sources.jniLibs?.addGeneratedSourceDirectory(buildTinyAsr, BuildTinyAsr::jniLibraries)
    if (variant.flavorName == "offline" && variant.buildType != "developer") {
        variant.sources.assets?.addGeneratedSourceDirectory(bundleOfflineModels, BundleOfflineModels::destination)
    }
}
