plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.spotless)
    alias(libs.plugins.roborazzi) apply false
}

val kotlinSources =
    fileTree(rootDir) {
        include("**/src/**/*.kt")
        exclude("**/build/**")
    }

spotless {
    kotlin {
        target(kotlinSources)
        ktlint(libs.versions.ktlint.get()).editorConfigOverride(
            mapOf(
                "ktlint_function_naming_ignore_when_annotated_with" to "Composable",
                "max_line_length" to "120",
            ),
        )
    }
    kotlinGradle {
        target("*.gradle.kts", "**/*.gradle.kts")
        targetExclude("**/build/**")
        ktlint(libs.versions.ktlint.get())
    }
}

val detektCli: Configuration by configurations.creating {
    isCanBeConsumed = false
}

dependencies {
    detektCli(libs.detekt.cli)
}

val detektCheck =
    tasks.register<JavaExec>("detektCheck") {
        group = "verification"
        classpath = detektCli
        mainClass.set("io.gitlab.arturbosch.detekt.cli.Main")
        inputs.files(kotlinSources)
        inputs.file("config/detekt.yml")
        args(
            "--input",
            kotlinSources.dir.path,
            "--excludes",
            "**/build/**,**/src/test/**,**/src/androidTest/**,**/*.gradle.kts",
            "--config",
            file("config/detekt.yml").path,
            "--build-upon-default-config",
        )
    }

tasks.register("verify") {
    group = "verification"
    dependsOn(
        "spotlessCheck",
        detektCheck,
        ":konsist:test",
        ":domain:test",
        ":data:testDebugUnitTest",
        ":ui:core:verifyRoborazziDebug",
        ":app:testDebugUnitTest",
        ":app:lintDebug",
        ":core:ffi:lintDebug",
        ":data:lintDebug",
        ":ui:core:lintDebug",
        ":ui:feature:home:verifyRoborazziDebug",
        ":ui:feature:home:lintDebug",
        ":ui:feature:editor:verifyRoborazziDebug",
        ":ui:feature:editor:lintDebug",
        ":ui:feature:history:verifyRoborazziDebug",
        ":ui:feature:history:lintDebug",
        ":ui:feature:tags:verifyRoborazziDebug",
        ":ui:feature:tags:lintDebug",
        ":ui:feature:more:verifyRoborazziDebug",
        ":ui:feature:more:lintDebug",
        ":ui:feature:settings:verifyRoborazziDebug",
        ":ui:feature:settings:lintDebug",
        ":ui:feature:backup:verifyRoborazziDebug",
        ":ui:feature:backup:lintDebug",
        ":ui:feature:insights:verifyRoborazziDebug",
        ":ui:feature:insights:lintDebug",
    )
}
