plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.wineff.akonmoney.data"
    compileSdk =
        libs.versions.compile.sdk
            .get()
            .toInt()

    defaultConfig {
        minSdk =
            libs.versions.min.sdk
                .get()
                .toInt()
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.java.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.java.get())
    }
}

dependencies {
    implementation(project(":core:ffi"))
    api(project(":domain"))
    implementation(libs.coroutines.android)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
}
