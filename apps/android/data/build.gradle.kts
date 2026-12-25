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

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.work.testing)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.kotlin.test)
    androidTestImplementation(libs.coroutines.test)
}
