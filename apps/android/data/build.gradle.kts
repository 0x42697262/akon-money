import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.library)
}

val repoRoot: File = rootDir.resolve("../..").canonicalFile
val fixtureAssetsDir = layout.buildDirectory.dir("generated/fixtureAssets")

val syncFixtureAssets =
    tasks.register<Sync>("syncFixtureAssets") {
        from(repoRoot.resolve("tests/fixtures")) {
            include("synthetic-v6.db")
        }
        into(fixtureAssetsDir.map { it.dir("fixtures") })
    }

val syncServerUrl: String = providers.gradleProperty("akon.syncServerUrl").orElse("").get()
val syncServerKey: String = providers.gradleProperty("akon.syncServerKey").orElse("").get()

fun quoted(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

abstract class DownloadOcrModels : DefaultTask() {
    @get:Input
    abstract val files: MapProperty<String, String>

    @get:Input
    abstract val sha256: MapProperty<String, String>

    @get:Input
    abstract val dictionaries: MapProperty<String, String>

    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun download() {
        val cache = cacheDir.get().asFile.apply { mkdirs() }
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val modelDir = out.resolve(OCR_ASSET_DIR).apply { mkdirs() }
        files.get().forEach { (name, url) ->
            val expected = sha256.get().getValue(name)
            val cached = cache.resolve(expected)
            if (!cached.isFile || digest(cached) != expected) fetch(url, cached, expected)
            cached.copyTo(modelDir.resolve(name), overwrite = true)
            check(digest(modelDir.resolve(name)) == expected) { "$name changed while copying" }
        }
        dictionaries.get().forEach { (dictionary, source) ->
            modelDir.resolve(dictionary).writeText(dictionaryOf(modelDir.resolve(source).readText()))
            modelDir.resolve(source).delete()
        }
    }

    private fun fetch(
        url: String,
        target: File,
        expected: String,
    ) {
        val partial = File(target.path + PARTIAL_SUFFIX)
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = TIMEOUT_MILLIS
        connection.readTimeout = TIMEOUT_MILLIS
        connection.inputStream.use { input -> partial.outputStream().use { input.copyTo(it) } }
        val actual = digest(partial)
        if (actual != expected) {
            partial.delete()
            throw GradleException("OCR model $url: sha256 $actual, expected $expected")
        }
        check(partial.renameTo(target)) { "could not move $partial" }
    }

    private fun digest(file: File): String {
        val sha = MessageDigest.getInstance(SHA_256)
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                sha.update(buffer, 0, read)
            }
        }
        return sha.digest().joinToString("") { "%02x".format(it) }
    }

    private fun dictionaryOf(yaml: String): String {
        val lines = yaml.lines()
        val start = lines.indexOf(DICT_KEY)
        check(start >= 0) { "no character_dict in the recognizer's inference.yml" }
        val entries =
            lines
                .drop(start + 1)
                .takeWhile { it.startsWith(DICT_ITEM) }
                .map { it.removePrefix(DICT_ITEM) }
                .map(::unquoted)
        check(entries.isNotEmpty() && entries.all { it.codePointCount(0, it.length) == 1 }) { "unexpected dictionary entries" }
        return entries.joinToString("\n", postfix = "\n")
    }

    private fun unquoted(entry: String): String =
        if (entry.length >= 2 && entry.startsWith(QUOTE) && entry.endsWith(QUOTE)) {
            entry.substring(1, entry.length - 1).replace(QUOTE + QUOTE, QUOTE)
        } else {
            entry
        }

    private companion object {
        const val QUOTE = "'"
        const val OCR_ASSET_DIR = "ocr"
        const val PARTIAL_SUFFIX = ".part"
        const val TIMEOUT_MILLIS = 60_000
        const val SHA_256 = "SHA-256"
        const val BUFFER_BYTES = 1 shl 16
        const val DICT_KEY = "  character_dict:"
        const val DICT_ITEM = "  - "
    }
}

val huggingFace = "https://huggingface.co/PaddlePaddle"
val ocrModels =
    mapOf(
        "det-small.onnx" to
            (
                "$huggingFace/PP-OCRv6_small_det_onnx/resolve/28fe5895c24fd108c19eb3e8479f4ab385fbfc62/inference.onnx" to
                    "d73e0058b7a8086bbd57f3d10b8bcd4ff95363f67e06e2762b5e814fe9c9410e"
            ),
        "rec-small.onnx" to
            (
                "$huggingFace/PP-OCRv6_small_rec_onnx/resolve/b8f84f0b80c529de40b4fbb3544b84fa7233a513/inference.onnx" to
                    "5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634"
            ),
        "rec-small.yml" to
            (
                "$huggingFace/PP-OCRv6_small_rec_onnx/resolve/b8f84f0b80c529de40b4fbb3544b84fa7233a513/inference.yml" to
                    "ab078671bb49f06228eadccd34f1bb501e157f7a047095ffb943ba81512c77d1"
            ),
        "det-tiny.onnx" to
            (
                "$huggingFace/PP-OCRv6_tiny_det_onnx/resolve/2ba1506c0380b8f0b03dd142459aac66d4421f6c/inference.onnx" to
                    "193bab7a04fca699a6c82e6abb5b81bdb28177f0abd4062552b04908dafb19f8"
            ),
        "rec-tiny.onnx" to
            (
                "$huggingFace/PP-OCRv6_tiny_rec_onnx/resolve/2612ab37152ae0a677521bae4e1e3d4fb4cf7c30/inference.onnx" to
                    "9ef676d6ed3c88256a2d92c640c44f25b0c40947e111b14b8be8f594091563e6"
            ),
        "rec-tiny.yml" to
            (
                "$huggingFace/PP-OCRv6_tiny_rec_onnx/resolve/2612ab37152ae0a677521bae4e1e3d4fb4cf7c30/inference.yml" to
                    "66170210bad538e83fff3c4a3867e547d6bf20b50d64b20347c4b913f3034ea1"
            ),
        "cls.onnx" to
            (
                "$huggingFace/PP-LCNet_x0_25_textline_ori_onnx/resolve/aea1f18d97338aaf84b463f90192f2820524a00a/inference.onnx" to
                    "94a6a0a0425f2b5f08b5df72086f2d72abe40f1d22f6d12d2cd83674f11f2ff3"
            ),
    )

val downloadOcrModels =
    tasks.register<DownloadOcrModels>("downloadOcrModels") {
        files.set(ocrModels.mapValues { it.value.first })
        sha256.set(ocrModels.mapValues { it.value.second })
        dictionaries.set(mapOf("dict-small.txt" to "rec-small.yml", "dict-tiny.txt" to "rec-tiny.yml"))
        cacheDir.set(
            providers
                .gradleProperty("akon.ocrModelCache")
                .map { file(it) }
                .orElse(gradle.gradleUserHomeDir.resolve("caches/akon-ocr-models"))
                .map { layout.projectDirectory.dir(it.absolutePath) },
        )
        outputDir.set(layout.buildDirectory.dir("generated/ocrModels"))
    }

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(downloadOcrModels, DownloadOcrModels::outputDir)
    }
}

tasks.withType<Test>().configureEach {
    dependsOn(downloadOcrModels)
    systemProperty(
        "akon.ocrModels",
        layout.buildDirectory
            .dir("generated/ocrModels/ocr")
            .get()
            .asFile.absolutePath,
    )
}

android {
    namespace = "com.wineff.akonmoney.data"
    compileSdk =
        libs.versions.compile.sdk
            .get()
            .toInt()

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        buildConfigField("String", "SYNC_SERVER_URL", quoted(syncServerUrl))
        buildConfigField("String", "SYNC_SERVER_KEY", quoted(syncServerKey))
        minSdk =
            libs.versions.min.sdk
                .get()
                .toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.java.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.java.get())
    }

    sourceSets {
        getByName("androidTest") {
            assets.directories.add(
                fixtureAssetsDir
                    .get()
                    .asFile.path,
            )
        }
    }
}

tasks
    .matching {
        (it.name.startsWith("merge") && it.name.endsWith("AndroidTestAssets")) ||
            (it.name.startsWith("lint") && it.name.contains("AndroidTest")) ||
            it.name.startsWith("generateDebugAndroidTestLintModel") ||
            it.name.startsWith("lintVitalAnalyze")
    }.configureEach {
        dependsOn(syncFixtureAssets)
    }

kotlin {
    compilerOptions {
        optIn.add("kotlinx.coroutines.ExperimentalCoroutinesApi")
    }
}

dependencies {
    implementation(project(":core:ffi"))
    api(project(":domain"))
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.work.runtime)
    implementation(libs.onnxruntime.android)

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.work.testing)
    testImplementation(libs.onnxruntime.jvm)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.kotlin.test)
    androidTestImplementation(libs.coroutines.test)
}
