import com.android.build.api.artifact.SingleArtifact
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val versionPattern = Regex("""^(\d+)\.(\d+)\.(\d+)$""")
val majorWeight = 1_000_000
val minorWeight = 1_000
val appVersion: String = providers.gradleProperty("akon.version").getOrElse("0.4.0")
val appVersionCode: Int =
    versionPattern
        .matchEntire(appVersion)
        ?.destructured
        ?.let { (major, minor, patch) -> major.toInt() * majorWeight + minor.toInt() * minorWeight + patch.toInt() }
        ?: error("akon.version must be MAJOR.MINOR.PATCH, got $appVersion")

val packagedAbis: List<String> =
    providers
        .gradleProperty("akon.abis")
        .get()
        .split(",")
        .map(String::trim)

val keystoreFile: File = rootDir.resolve(providers.gradleProperty("akon.keystoreProperties").getOrElse("keystore.properties"))
val keystore: Properties? =
    keystoreFile.takeIf { it.isFile }?.let { file ->
        Properties().apply { file.inputStream().use { load(it) } }
    }

val repoRoot: File = rootDir.resolve("../..").canonicalFile
val fixtureAssetsDir = layout.buildDirectory.dir("generated/fixtureAssets")

val syncFixtureAssets =
    tasks.register<Sync>("syncFixtureAssets") {
        from(repoRoot.resolve("tests/fixtures")) {
            include("synthetic-v5.db", "synthetic-v6.db")
        }
        into(fixtureAssetsDir.map { it.dir("fixtures") })
    }

android {
    namespace = "com.wineff.akonmoney"
    compileSdk =
        libs.versions.compile.sdk
            .get()
            .toInt()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "com.wineff.akonmoney"
        minSdk =
            libs.versions.min.sdk
                .get()
                .toInt()
        targetSdk =
            libs.versions.target.sdk
                .get()
                .toInt()
        versionCode = appVersionCode
        versionName = appVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += packagedAbis
        }
    }

    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = keystoreFile.parentFile.resolve(keystore.getProperty("storeFile"))
                storePassword = keystore.getProperty("storePassword")
                keyAlias = keystore.getProperty("keyAlias")
                keyPassword = keystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".next"
            versionNameSuffix = "-next"
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".next"
            versionNameSuffix = "-preview"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.java.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.java.get())
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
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
        optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
    }
}

dependencies {
    implementation(project(":ui:core"))
    implementation(project(":ui:feature:home"))
    implementation(project(":ui:feature:editor"))
    implementation(project(":ui:feature:history"))
    implementation(project(":ui:feature:tags"))
    implementation(project(":ui:feature:more"))
    implementation(project(":ui:feature:settings"))
    implementation(project(":ui:feature:backup"))
    implementation(project(":ui:feature:insights"))
    implementation(project(":ui:feature:sync"))
    implementation(project(":ui:feature:scan"))
    implementation(project(":domain"))
    implementation(project(":data"))
    implementation(libs.activity.compose)
    implementation(libs.work.runtime)
    implementation(libs.lifecycle.process)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.viewmodel.savedstate)
    implementation(libs.voyager.navigator)
    implementation(libs.voyager.tab.navigator)
    implementation(libs.voyager.transitions)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.work.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.junit)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.coroutines.android)
}

abstract class CheckManifestPrivacy : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    @get:Input
    abstract val forbidden: ListProperty<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val text = manifest.get().asFile.readText()
        val found = forbidden.get().filter { it in text }
        if (found.isNotEmpty()) {
            throw GradleException("The merged manifest declares third-party telemetry: $found")
        }
        report.get().asFile.writeText("no third-party telemetry in the merged manifest\n")
    }
}

val telemetryComponents =
    listOf(
        "ai.onnxruntime.TelemetryInitializer",
        "onnxruntime_telemetry_initializer",
        "ai.onnxruntime.telemetry",
    )

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        tasks.register<CheckManifestPrivacy>("check${name}ManifestPrivacy") {
            group = "verification"
            manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            forbidden.set(telemetryComponents)
            report.set(layout.buildDirectory.file("reports/manifest-privacy/${variant.name}.txt"))
        }
    }
}
