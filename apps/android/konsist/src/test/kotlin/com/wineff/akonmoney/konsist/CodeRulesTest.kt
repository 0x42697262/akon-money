package com.wineff.akonmoney.konsist

import com.lemonappdev.konsist.api.Konsist
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

private const val ROOT_PROPERTY = "akon.androidRoot"
private const val BUILD_DIR = "build"
private const val KOTLIN_EXTENSION = "kt"
private val ATTRIBUTION_HEADER = listOf(
    "// Adapted from https://github.com/mihonapp/mihon",
    "// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0",
)
private val COMMENT_START = Regex("""(^|\s)(//|/\*)""")
private val STRING_LITERAL = Regex(""""(?:[^"\\]|\\.)*"""")
private val TEXT_WITH_LITERAL = Regex("""\bText\(\s*"""")
private val DATA_LANE_MODULES = listOf("data/", "domain/", "app/", "core/ffi/")
private const val MAIN_SOURCES = "/src/main/"
private const val CLOCK_HOME = "app/src/main/kotlin/com/wineff/akonmoney/AppContainer.kt"
private val SYSTEM_TIME =
    Regex(
        """Clock(\.|::)system|System(\.|::)currentTimeMillis|ZoneId(\.|::)systemDefault|""" +
            """\b(LocalDate|LocalDateTime|LocalTime|Instant|ZonedDateTime|OffsetDateTime|YearMonth)""" +
            """(\.now\(\s*\)|::now\b)""",
    )
private const val SCOPE_HOME = "app/src/main/kotlin/com/wineff/akonmoney/ApplicationScope.kt"
private val AD_HOC_SCOPE = Regex("""\b(CoroutineScope|SupervisorJob)\(|\bGlobalScope\b""")
private val EXEMPT_CATCH_NAME = Regex("""catch\s*\(\s*(ignore|expected)\w*\s*:""")
private const val FEATURE_MODULE_PREFIX = "ui/feature/"
private val FEATURE_FORBIDDEN_IMPORTS = listOf("com.wineff.akonmoney.data.", "com.wineff.akonmoney.ffi.")

class CodeRulesTest {
    private val root = File(System.getProperty(ROOT_PROPERTY) ?: error("$ROOT_PROPERTY not set"))

    private fun sourceFiles(): List<File> = root.walkTopDown()
        .onEnter { it.name != BUILD_DIR && !it.name.startsWith(".") }
        .filter { it.isFile && it.extension == KOTLIN_EXTENSION }
        .toList()

    private fun relative(file: File) = file.relativeTo(root).path

    private fun codeLines(file: File): List<Pair<Int, String>> {
        val lines = file.readLines()
        val skip = if (lines.take(ATTRIBUTION_HEADER.size) == ATTRIBUTION_HEADER) ATTRIBUTION_HEADER.size else 0
        return lines.withIndex().drop(skip).map { (index, line) -> index + 1 to line }
    }

    @Test
    fun `source files have no comments except the Mihon attribution header`() {
        val offenders = sourceFiles().flatMap { file ->
            codeLines(file)
                .filter { (_, line) -> COMMENT_START.containsMatchIn(line.replace(STRING_LITERAL, "")) }
                .map { (number, _) -> "${relative(file)}:$number" }
        }
        assertTrue(offenders.isEmpty(), "comments found: $offenders")
    }

    @Test
    fun `ui text comes from string resources`() {
        val offenders = sourceFiles()
            .filter { relative(it).startsWith("ui") || relative(it).startsWith("app") }
            .flatMap { file ->
                codeLines(file)
                    .filter { (_, line) -> TEXT_WITH_LITERAL.containsMatchIn(line) }
                    .map { (number, _) -> "${relative(file)}:$number" }
            }
        assertTrue(offenders.isEmpty(), "literal UI strings: $offenders")
    }

    @Test
    fun `catch blocks in the data, domain and app modules do not hide a swallow behind an exempt name`() {
        val offenders = sourceFiles()
            .filter { file -> DATA_LANE_MODULES.any { relative(file).startsWith(it) } }
            .flatMap { file ->
                codeLines(file)
                    .filter { (_, line) -> EXEMPT_CATCH_NAME.containsMatchIn(line) }
                    .map { (number, _) -> "${relative(file)}:$number" }
            }
        assertTrue(offenders.isEmpty(), "swallowed exceptions named to pass detekt: $offenders")
    }

    @Test
    fun `only AppContainer reads the system clock`() {
        val offenders = sourceFiles()
            .filter { file -> MAIN_SOURCES in "/${relative(file)}" && relative(file) != CLOCK_HOME }
            .flatMap { file ->
                codeLines(file)
                    .filter { (_, line) -> SYSTEM_TIME.containsMatchIn(line) }
                    .map { (number, _) -> "${relative(file)}:$number" }
            }
        assertTrue(offenders.isEmpty(), "system clock read outside AppContainer: $offenders")
    }

    @Test
    fun `only ApplicationScope builds a coroutine scope`() {
        val offenders = sourceFiles()
            .filter { file -> MAIN_SOURCES in "/${relative(file)}" && relative(file) != SCOPE_HOME }
            .flatMap { file ->
                codeLines(file)
                    .filter { (_, line) -> AD_HOC_SCOPE.containsMatchIn(line) }
                    .map { (number, _) -> "${relative(file)}:$number" }
            }
        assertTrue(offenders.isEmpty(), "coroutine scope built outside ApplicationScope: $offenders")
    }

    @Test
    fun `domain stays free of Android and generated bindings`() {
        Konsist.scopeFromModule("domain").files.forEach { file ->
            val bad = file.imports.filter {
                it.name.startsWith("android.") || it.name.startsWith("com.wineff.akonmoney.ffi")
            }
            assertTrue(bad.isEmpty(), "${file.path} imports ${bad.map { it.name }}")
        }
    }

    @Test
    fun `only the data layer touches the generated bindings`() {
        val offenders = Konsist.scopeFromProject().files
            .filter { it.moduleName !in setOf("data", "core/ffi") }
            .filter { file -> file.imports.any { it.name.startsWith("com.wineff.akonmoney.ffi.") } }
            .map { it.path }
        assertTrue(offenders.isEmpty(), "ffi imported outside :data: $offenders")
    }

    @Test
    fun `feature modules do not depend on each other`() {
        val featureFiles = Konsist.scopeFromProject().files.filter { it.moduleName.startsWith("ui/feature/") }
        val offenders = featureFiles.flatMap { file ->
            val own = file.moduleName.removePrefix("ui/feature/")
            file.imports
                .filter { it.name.startsWith("com.wineff.akonmoney.ui.feature.") }
                .filterNot { it.name.startsWith("com.wineff.akonmoney.ui.feature.$own.") }
                .map { "${file.path} -> ${it.name}" }
        }
        assertTrue(offenders.isEmpty(), "cross-feature imports: $offenders")
    }

    @Test
    fun `feature modules never import the data layer or the generated bindings`() {
        val offenders = Konsist.scopeFromProject().files
            .filter { it.moduleName.startsWith(FEATURE_MODULE_PREFIX) }
            .flatMap { file ->
                file.imports
                    .filter { imported -> FEATURE_FORBIDDEN_IMPORTS.any { imported.name.startsWith(it) } }
                    .map { "${file.path} -> ${it.name}" }
            }
        assertTrue(offenders.isEmpty(), "feature modules import :data or :core:ffi: $offenders")
    }
}
