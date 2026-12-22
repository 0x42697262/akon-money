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
private val OF_PATTERN = Regex("""\bofPattern\(""")
private const val UI_ROOT = "ui"
private const val APP_ROOT = "app"
private val TAG_LITERAL = Regex("""\b(testTag\(\s*"|(tag|testTag|testTagPrefix)\s*=\s*")""")
private val SINGLE_LETTER_NAME =
    Regex(
        """\b(?:val|var)\s+([a-z])\b|[(,]\s*([a-z])\s*:\s*[A-Z]|\{\s*([a-z])\s*[,-]|for\s*\(\s*([a-z])\s+in\b|catch\s*\(\s*([a-z])\s*:""",
    )
private val ALLOWED_SHORT_NAMES = setOf("x", "y")
private val LABEL_LITERAL = Regex("""\b(contentDescription|label)\s*=\s*"""")
private const val DATE_FORMAT_HOME = "ui/core/src/main/kotlin/com/wineff/akonmoney/ui/core/format/"
private const val FEATURE_MODULE_PREFIX = "ui/feature/"
private val FEATURE_FORBIDDEN_IMPORTS = listOf("com.wineff.akonmoney.data.", "com.wineff.akonmoney.ffi.")
private val MONEY_ROUNDING =
    Regex("""\bRoundingMode\b|\.(multiply|divide|setScale|movePointRight|movePointLeft|scaleByPowerOfTen)\(""")
private val MONEY_SUM = Regex("""\bsumOf\s*\{[^}]*(Minor|\.total|\.amount)\b""")
private val MONEY_SUM_BASELINE =
    setOf(
        "ui/feature/history/src/main/kotlin/com/wineff/akonmoney/ui/feature/history/HistoryMappers.kt",
        "ui/feature/history/src/main/kotlin/com/wineff/akonmoney/ui/feature/history/HistoryViewModel.kt",
        "ui/feature/home/src/main/kotlin/com/wineff/akonmoney/ui/feature/home/HomeMappers.kt",
        "ui/feature/insights/src/main/kotlin/com/wineff/akonmoney/ui/feature/insights/InsightsMappers.kt",
        "ui/feature/insights/src/main/kotlin/com/wineff/akonmoney/ui/feature/insights/drill/DrillViewModel.kt",
    )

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

    private fun uiMainFiles(): List<File> = sourceFiles().filter { file ->
        val path = relative(file)
        (path.startsWith(UI_ROOT) || path.startsWith(APP_ROOT)) && path.contains(MAIN_SOURCES)
    }

    @Test
    fun `test tags come from TestTags`() {
        val offenders = uiMainFiles().flatMap { file ->
            codeLines(file)
                .filter { (_, line) -> TAG_LITERAL.containsMatchIn(line) }
                .map { (number, _) -> "${relative(file)}:$number" }
        }
        assertTrue(offenders.isEmpty(), "literal test tags: $offenders")
    }

    @Test
    fun `content descriptions and labels are not literals`() {
        val offenders = uiMainFiles().flatMap { file ->
            codeLines(file)
                .filter { (_, line) -> LABEL_LITERAL.containsMatchIn(line) }
                .map { (number, _) -> "${relative(file)}:$number" }
        }
        assertTrue(offenders.isEmpty(), "literal descriptions or labels: $offenders")
    }

    @Test
    fun `names are longer than one letter except drawing coordinates`() {
        val offenders = sourceFiles().flatMap { file ->
            codeLines(file).flatMap { (number, line) ->
                SINGLE_LETTER_NAME.findAll(line.replace(STRING_LITERAL, ""))
                    .mapNotNull { match -> match.groupValues.drop(1).firstOrNull { it.isNotEmpty() } }
                    .filterNot { it in ALLOWED_SHORT_NAMES }
                    .map { name -> "${relative(file)}:$number ($name)" }
                    .toList()
            }
        }
        assertTrue(offenders.isEmpty(), "single-letter names: $offenders")
    }

    @Test
    fun `ui date patterns live only in the core format package`() {
        val offenders = sourceFiles()
            .filter { relative(it).startsWith(UI_ROOT) && !relative(it).startsWith(DATE_FORMAT_HOME) }
            .flatMap { file ->
                codeLines(file)
                    .filter { (_, line) -> OF_PATTERN.containsMatchIn(line) }
                    .map { (number, _) -> "${relative(file)}:$number" }
            }
        assertTrue(offenders.isEmpty(), "ofPattern outside ui/core format: $offenders")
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

    private fun featureMainFiles(): List<File> = sourceFiles().filter { file ->
        relative(file).startsWith(FEATURE_MODULE_PREFIX) && relative(file).contains(MAIN_SOURCES)
    }

    @Test
    fun `feature modules leave rounding and BigDecimal arithmetic to the core`() {
        val offenders = featureMainFiles().flatMap { file ->
            codeLines(file)
                .filter { (_, line) -> MONEY_ROUNDING.containsMatchIn(line.replace(STRING_LITERAL, "")) }
                .map { (number, _) -> "${relative(file)}:$number" }
        }
        assertTrue(offenders.isEmpty(), "rounding or BigDecimal arithmetic in a feature module: $offenders")
    }

    @Test
    fun `feature modules do not add up money outside the known files`() {
        val offenders = featureMainFiles()
            .filterNot { relative(it) in MONEY_SUM_BASELINE }
            .flatMap { file ->
                codeLines(file)
                    .filter { (_, line) -> MONEY_SUM.containsMatchIn(line) }
                    .map { (number, _) -> "${relative(file)}:$number" }
            }
        assertTrue(offenders.isEmpty(), "money sums in a feature module: $offenders")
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
