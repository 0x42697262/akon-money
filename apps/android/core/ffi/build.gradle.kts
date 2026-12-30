import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.library)
}

val repoRoot: File = rootDir.resolve("../..").canonicalFile
val cargoWorkspaceInputs =
    fileTree(repoRoot) {
        include(
            "Cargo.toml",
            "Cargo.lock",
            "crates/store/**",
            "crates/analytics/**",
            "crates/receipt/**",
            "crates/sync/**",
            "crates/zone/**",
            "crates/ffi/src/**",
            "crates/ffi/Cargo.toml",
            "crates/ffi/uniffi.toml",
        )
        exclude("**/target/**")
    }
val androidAbis: List<String> =
    providers
        .gradleProperty("akon.abis")
        .get()
        .split(",")
        .map(String::trim)

abstract class CargoTask : DefaultTask() {
    @get:Inject
    abstract val exec: ExecOperations

    @get:Internal
    abstract val workingDir: DirectoryProperty

    protected fun cargo(vararg args: String) {
        exec.exec {
            workingDir(this@CargoTask.workingDir)
            commandLine(listOf("cargo") + args)
        }
    }
}

abstract class GenerateFfiBindings : CargoTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val library =
            workingDir
                .get()
                .file("target/bindgen/libakon_ffi.so")
                .asFile.path
        outputDir.get().asFile.deleteRecursively()
        cargo("build", "-q", "-p", "ffi", "--profile", "bindgen")
        cargo(
            "run",
            "-q",
            "-p",
            "uniffi-bindgen",
            "--",
            "generate",
            "--no-format",
            "--library",
            library,
            "--language",
            "kotlin",
            "--out-dir",
            outputDir.get().asFile.path,
        )
    }
}

abstract class BuildFfiNative : CargoTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input
    abstract val abis: ListProperty<String>

    @get:Input
    abstract val minSdk: Property<Int>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        outputDir.get().asFile.deleteRecursively()
        val targets = abis.get().flatMap { listOf("-t", it) }.toTypedArray()
        cargo(
            "ndk",
            *targets,
            "-P",
            minSdk.get().toString(),
            "-o",
            outputDir.get().asFile.path,
            "build",
            "-p",
            "ffi",
            "--release",
            "--lib",
        )
    }
}

val generateFfiBindings =
    tasks.register<GenerateFfiBindings>("generateFfiBindings") {
        workingDir.set(repoRoot)
        sources.from(cargoWorkspaceInputs)
        outputDir.set(layout.buildDirectory.dir("generated/uniffi/kotlin"))
    }

val buildFfiNative =
    tasks.register<BuildFfiNative>("buildFfiNative") {
        workingDir.set(repoRoot)
        sources.from(cargoWorkspaceInputs)
        abis.set(androidAbis)
        minSdk.set(
            libs.versions.min.sdk
                .get()
                .toInt(),
        )
        outputDir.set(layout.buildDirectory.dir("generated/uniffi/jniLibs"))
    }

android {
    namespace = "com.wineff.akonmoney.ffi"
    compileSdk =
        libs.versions.compile.sdk
            .get()
            .toInt()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        minSdk =
            libs.versions.min.sdk
                .get()
                .toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.java.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.java.get())
    }

    lint {
        disable += "NewApi"
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.kotlin?.addGeneratedSourceDirectory(generateFfiBindings, GenerateFfiBindings::outputDir)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(buildFfiNative, BuildFfiNative::outputDir)
    }
}

dependencies {
    api("${libs.jna.get()}@aar")

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.kotlin.test)
}
