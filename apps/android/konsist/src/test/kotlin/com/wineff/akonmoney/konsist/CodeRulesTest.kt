package com.wineff.akonmoney.konsist

import com.lemonappdev.konsist.api.Konsist
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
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
private val CONSOLE_OUTPUT =
    Regex(
        """\bandroid\.util\.Log\b|\bLog\.(v|d|i|w|e|wtf)\(|\b(println|print)\(|\.printStackTrace\(|\bSystem\.(out|err)\b""",
    )
private const val SYNC_SOURCES = "data/src/main/kotlin/com/wineff/akonmoney/data/sync/"
private val LOG_RECORD = Regex("""\brecord\(""")
private val SAFE_LOG_VALUE = Regex("""^([\w.]+\.logName\(\)|([A-Z]\w*\.)*[A-Z][A-Z0-9_]*)$""")
private val EXEMPT_CATCH_NAME = Regex("""catch\s*\(\s*(ignore|expected)\w*\s*:""")
private val OF_PATTERN = Regex("""\bofPattern\(""")
private val ERROR_TEXT =
    Regex(
        """\.(message|localizedMessage)\b|\b(error|failure|cause|exception)\.(detail|toString\(\))""" +
            """|\$(error|failure|cause|exception)\b|\$\{[^}]*\b(error|failure|cause|exception)\b""" +
            """|\.code\.toString\(\)|\bevent\.toString\(\)|\$\{?event\b|\$\{?code\b""",
    )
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
    Regex(
        """\bRoundingMode\b|\bMathContext\b|\broundTo(Long|Int)\(|""" +
            """\bimport kotlin\.math\.(round|floor|ceil)\b|\b(round|floor|ceil)\(|""" +
            """\.(multiply|divide|setScale|movePointRight|movePointLeft|scaleByPowerOfTen|add|subtract|times|div|rem|plus|minus|round)\(""",
    )
private val BIG_DECIMAL = Regex("""\bBigDecimal\b|\bjava\.math\.|\btoBigDecimal(OrNull)?\(""")
private val MONEY_SUM =
    Regex(
        """\bsumOf\s*\{[^}]*(Minor|\.total|\.amount)\b|\bsumOf\s*\(|\bsumOf\s*\{[^}]*$|\.sum\(\)|""" +
            """\b(reduce\w*|running\w*|scan\w*|fold\w*)\s*[({]""",
    )
private const val FEATURE_SOURCES = "ui/feature/%s/src/main/kotlin/com/wineff/akonmoney/ui/feature/%s/%s"
private fun featureFile(module: String, path: String) = FEATURE_SOURCES.format(module, module, path)
private val ROUNDING_ALLOWED =
    mapOf(
        featureFile("history", "AmountScale.kt") to 1,
        featureFile("insights", "InsightsMappers.kt") to 3,
        featureFile("insights", "drill/DrillViewModel.kt") to 1,
        featureFile("tags", "ColorPickerSheet.kt") to 2,
    )
private val BIG_DECIMAL_ALLOWED =
    mapOf(
        featureFile("editor", "EditorDialogs.kt") to 2,
        featureFile("history", "HistoryMappers.kt") to 2,
        featureFile("settings", "SettingsContent.kt") to 2,
    )
private val MONEY_SUM_ALLOWED =
    mapOf(
        featureFile("history", "HistoryMappers.kt") to 6,
        featureFile("history", "HistoryViewModel.kt") to 2,
        featureFile("home", "HomeMappers.kt") to 3,
        featureFile("insights", "InsightsMappers.kt") to 1,
        featureFile("insights", "drill/DrillViewModel.kt") to 1,
    )

private fun balanced(text: String, open: Int): String {
    var depth = 0
    for (index in open until text.length) {
        when (text[index]) {
            '(' -> depth++
            ')' -> if (--depth == 0) return text.substring(open + 1, index)
        }
    }
    return text.substring(open + 1)
}

private fun topLevel(text: String): List<String> {
    val parts = mutableListOf<String>()
    var depth = 0
    var start = 0
    text.forEachIndexed { index, character ->
        when (character) {
            '(' -> depth++

            ')' -> depth--

            ',' -> if (depth == 0) {
                parts += text.substring(start, index)
                start = index + 1
            }
        }
    }
    parts += text.substring(start)
    return parts.map { it.trim() }.filter { it.isNotEmpty() }
}

internal fun unsafeLogValues(source: String): List<String> = LOG_RECORD.findAll(source).flatMap { call ->
    val arguments = balanced(source, call.range.last)
    val fields = Regex("""\bmapOf\(""").find(arguments)?.let { balanced(arguments, it.range.last) }.orEmpty()
    topLevel(fields).map { entry -> entry.substringAfter(" to ").trim() }.filterNot { SAFE_LOG_VALUE.matches(it) }
}.toList()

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
    fun `screens show errors through their code, never the error text`() {
        val offenders = sourceFiles()
            .filter { file -> relative(file).startsWith(UI_ROOT) || relative(file).startsWith(APP_ROOT) }
            .filter { file -> MAIN_SOURCES in "/${relative(file)}" }
            .flatMap { file ->
                codeLines(file)
                    .filter { (_, line) -> ERROR_TEXT.containsMatchIn(line) }
                    .map { (number, _) -> "${relative(file)}:$number" }
            }
        assertTrue(offenders.isEmpty(), "error text shown instead of errorMessage(code): $offenders")
    }

    @Test
    fun `the error text pattern catches the old fallbacks`() {
        val old =
            listOf(
                "showSnackbar(error.message ?: resources.getString(CoreR.string.error_generic))",
                "eventChannel.send(BackupEvent.Failed(error.message))",
                "text = error.localizedMessage",
                "Text(failure.detail)",
                "snackbarHostState.showSnackbar(event.cause.toString())",
                "showSnackbar(error.toString())",
                "Text(\"Failed: \$error\")",
                "Text(\"Failed: \${event.cause}\")",
                "Text(\"\${exception.code}\")",
                "snackbarHostState.showSnackbar(event.code.toString())",
                "snackbarHostState.showSnackbar(\"Failed: \${event.code}\")",
                "snackbarHostState.showSnackbar(event.toString())",
                "Text(\"\$code\")",
            )
        assertTrue(old.all { ERROR_TEXT.containsMatchIn(it) }, "error text pattern misses: $old")
        assertTrue(!ERROR_TEXT.containsMatchIn("subtitle = stringResource(license.detail)"))
        assertTrue(!ERROR_TEXT.containsMatchIn("Text(\"\${currency.code} · \${currency.name}\")"))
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
    fun `no main source writes to Logcat or the console, so no token or body can be logged there`() {
        val offenders = sourceFiles()
            .filter { file -> MAIN_SOURCES in "/${relative(file)}" }
            .flatMap { file ->
                codeLines(file)
                    .filter { (_, line) -> CONSOLE_OUTPUT.containsMatchIn(line) }
                    .map { (number, _) -> "${relative(file)}:$number" }
            }
        assertTrue(offenders.isEmpty(), "console or Logcat output in main sources: $offenders")
    }

    @Test
    fun `sync code writes only code names and constants to the debug log`() {
        val offenders = sourceFiles()
            .filter { file -> relative(file).startsWith(SYNC_SOURCES) }
            .flatMap { file -> unsafeLogValues(file.readText()).map { "${relative(file)}: $it" } }
        assertTrue(offenders.isEmpty(), "debug-log values that are neither a code name nor a constant: $offenders")
    }

    @Test
    fun `the debug-log check catches a secret and passes code names`() {
        val leak =
            "runner.log.record(LogLevel.Warn, SyncConstants.LOG_SERVICE, EVENT, " +
                "mapOf(\"group\" to String(lastGroup)))"
        assertEquals(listOf("String(lastGroup)"), unsafeLogValues(leak))
        val safe =
            "runner.log.record(\n  LogLevel.Warn,\n  SyncConstants.LOG_SERVICE,\n" +
                "  SyncConstants.CHECK_FAILED_EVENT,\n" +
                "  mapOf(SyncConstants.CODE_FIELD to failure.code.logName()),\n)"
        assertEquals(emptyList(), unsafeLogValues(safe))
    }

    @Test
    fun `the console pattern catches the known ways to leak`() {
        val leaks =
            listOf(
                "println(\"akon-sync \" + request.headers.joinToString { it.name + \"=\" + it.value })",
                "print(String(request.body))",
                "Log.d(TAG, token)",
                "import android.util.Log",
                "error.printStackTrace()",
                "System.err.write(bytes)",
            )
        assertTrue(leaks.all { CONSOLE_OUTPUT.containsMatchIn(it) }, "console pattern misses: $leaks")
        assertTrue(!CONSOLE_OUTPUT.containsMatchIn("val blueprint(x) = log.record(level)"))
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

    private fun countMismatches(pattern: Regex, allowed: Map<String, Int>): List<String> {
        val counts = featureMainFiles().associate { file ->
            relative(file) to
                codeLines(file).count { (_, line) -> pattern.containsMatchIn(line.replace(STRING_LITERAL, "")) }
        }
        return (counts.keys + allowed.keys)
            .filter { path -> (counts[path] ?: 0) != (allowed[path] ?: 0) }
            .map { path -> "$path: ${counts[path] ?: 0} found, ${allowed[path] ?: 0} allowed" }
    }

    @Test
    fun `feature modules leave rounding to the core`() {
        val mismatches = countMismatches(MONEY_ROUNDING, ROUNDING_ALLOWED)
        assertTrue(mismatches.isEmpty(), "rounding or arithmetic calls in a feature module: $mismatches")
    }

    @Test
    fun `feature modules use BigDecimal only where they already parse or format with it`() {
        val mismatches = countMismatches(BIG_DECIMAL, BIG_DECIMAL_ALLOWED)
        assertTrue(mismatches.isEmpty(), "BigDecimal in a feature module: $mismatches")
    }

    @Test
    fun `feature modules do not add up money beyond the known sums`() {
        val mismatches = countMismatches(MONEY_SUM, MONEY_SUM_ALLOWED)
        assertTrue(mismatches.isEmpty(), "money sums in a feature module: $mismatches")
    }

    @Test
    fun `the money patterns catch the known workarounds`() {
        val rounding =
            listOf(
                "BigDecimal.valueOf(minor, 2) * BigDecimal(rate)",
                "val total = a.times(b).add(c)",
                "(amount * 100).roundToLong()",
                "x.round(MathContext(2))",
                "value.setScale(2, RoundingMode.HALF_UP)",
                "val e5 = round(amount * 100.0).toLong()",
                "val e6 = floor(amount * 100.0 + 0.5).toLong()",
                "val e10 = ceil(amount * 100.0).toLong()",
                "import kotlin.math.round",
            )
        val sums =
            listOf(
                "rows.sumOf(Expense::mainAmountMinor)",
                "rows.map { it.mainAmountMinor }.sum()",
                "rows.fold(0L) { acc, row -> acc + row.amountMinor }",
                "rows.sumOf {",
                "rows.sumOf { it.totalMinor }",
                "val e1 = rows.map { it.amountMinor }.reduce { left, right -> left + right }",
                "val e2 = rows.map { it.amountMinor }.reduce(Long::plus)",
                "val e3 = rows.runningFold(0L) { acc, row -> acc + row.amountMinor }.last()",
                "val e4 = rows.fold (0L) { acc, row -> acc + row.amountMinor }",
                "val e9 = rows.foldRight(0L) { row, acc -> acc + row.amountMinor }",
                "val e11 = rows.runningReduce { left, right -> left + right }",
                "val g1 = rows.reduceOrNull { left, right -> left + right }",
                "val g2 = rows.scan(0L) { acc, row -> acc + row.amountMinor }.last()",
                "val g3 = rows.reduceRight { row, acc -> acc + row }",
                "val g4 = rows.reduceIndexed { _, left, right -> left + right }",
                "val g5 = rows.runningFoldIndexed(0L) { _, acc, row -> acc + row.amountMinor }",
                "val g6 = rows.runningReduceIndexed { _, left, right -> left + right }",
                "val g7 = rows.scanIndexed(0L) { _, acc, row -> acc + row.amountMinor }",
            )
        val missed =
            rounding.filterNot { line -> MONEY_ROUNDING.containsMatchIn(line) || BIG_DECIMAL.containsMatchIn(line) } +
                sums.filterNot { MONEY_SUM.containsMatchIn(it) }
        assertTrue(missed.isEmpty(), "money patterns miss: $missed")
        assertTrue(BIG_DECIMAL.containsMatchIn("import java.math.BigDecimal"))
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
