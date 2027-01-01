import com.wineff.akonmoney.ffi.ErrorCode
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.NewExpenseInput
import com.wineff.akonmoney.ffi.SortInput
import com.wineff.akonmoney.ffi.ExpenseQueryInput
import com.wineff.akonmoney.ffi.Store
import java.io.File

fun main(args: Array<String>) {
    val dbPath = File.createTempFile("akon-smoke", ".db").absolutePath
    File(dbPath).delete()
    val store = Store.open(dbPath)
    check(store.schemaVersion() == 8L) { "schema version" }

    val created = store.createExpense(
        NewExpenseInput(amountMinor = 18_900, notes = "Jollibee", spentAt = "2026-11-14T12:20:00+08:00", tagIds = listOf(0), currencyCode = null, rate = null),
        "Asia/Manila"
    )
    check(created.amountDisplay == "₱189.00") { created.amountDisplay }

    val page = store.listExpenses(
        ExpenseQueryInput(
            search = null, tagIds = listOf(), excludeTagIds = listOf(), from = null, to = null,
            minAmountMinor = null, maxAmountMinor = null, weekdays = listOf(), sort = SortInput.OLDEST, page = 0, pageSize = 20
        ),
        "Asia/Manila"
    )
    check(page.total == 1L) { page.total }

    val outside = store.listExpenses(
        ExpenseQueryInput(
            search = null, tagIds = listOf(), excludeTagIds = listOf(), from = null, to = null,
            minAmountMinor = 18_901, maxAmountMinor = null, weekdays = listOf(), sort = SortInput.OLDEST, page = 0, pageSize = 20
        ),
        "Asia/Manila"
    )
    check(outside.total == 0L) { outside.total }

    val days = store.daySummaries(
        ExpenseQueryInput(
            search = null, tagIds = listOf(), excludeTagIds = listOf(), from = null, to = null,
            minAmountMinor = null, maxAmountMinor = null, weekdays = listOf(), sort = SortInput.OLDEST, page = 0, pageSize = 20
        ),
        "Asia/Manila"
    )
    check(days.single().spentMinor == 18_900L) { days }
    check(days.single().recurringMinor == 0L) { days }

    val extra = store.createExpense(
        NewExpenseInput(amountMinor = 500, notes = "Gum", spentAt = "2026-11-14", tagIds = listOf(), currencyCode = null, rate = null),
        "Asia/Manila"
    )
    val removed = store.deleteExpenses(listOf(extra.id), "Asia/Manila")
    check(removed.single().notes == "Gum") { removed }
    val back = store.restoreExpenses(
        listOf(NewExpenseInput(amountMinor = 500, notes = "Gum", spentAt = "2026-11-14", tagIds = listOf(), currencyCode = null, rate = null)),
        "Asia/Manila"
    )
    check(back.single().amountMinor == 500L) { back }
    store.deleteExpenses(listOf(back.single().id), "Asia/Manila")

    try {
        store.createExpense(NewExpenseInput(0, "", "2026-11-14", listOf(), null, null), "Asia/Manila")
        error("expected validation error")
    } catch (validation: FfiException.Validation) {
        check(validation.detail == "amount must be positive") { validation.detail }
        check(validation.code == ErrorCode.AmountNotPositive) { validation.code }
    }

    val report = store.analyze("", "", "Asia/Manila")
    check(report.monthCount == 1L) { report.monthCount }
    val pace = store.monthPace("2026-11-14", "Asia/Manila")
    check(pace.month == "2026-11") { pace.month }
    val overview = store.overview("2026-11-01", "2026-11-30", "2026-11-14", com.wineff.akonmoney.ffi.GroupByInput.CATEGORY, "Asia/Manila")
    check(overview.totalMinor == 18_900L) { overview.totalMinor }

    val extended = store.extendedMetrics(
        "", "",
        com.wineff.akonmoney.ffi.ExtendedOptionsInput(null, listOf(), com.wineff.akonmoney.ffi.ProjectionMethodInput.WEIGHTED),
        "Asia/Manila"
    )
    check(extended.transactionCount == 1L) { extended.transactionCount }
    check(extended.projection.nextMonth?.month == "2026-12") { extended.projection }
    val impact = com.wineff.akonmoney.ffi.applyScenario(
        extended.scenarios.categories,
        extended.scenarios.categories.map {
            com.wineff.akonmoney.ffi.ScenarioRuleRecord(it.category, com.wineff.akonmoney.ffi.ScenarioRuleKindRecord.Multiplier(0.5))
        },
        2u
    )
    check(impact.savingsMinor == 18_900L * 12 / 2) { impact.savingsMinor }

    val tiers = com.wineff.akonmoney.ffi.spendingTiers(2u)
    check(tiers.map { it.label } == listOf("Micro", "Small", "Medium", "Large", "Major", "Massive")) { tiers }
    check(tiers[2].minMinor == 10_001L && tiers[2].maxMinor == 50_000L) { tiers[2] }
    check(tiers.last().maxMinor == null) { tiers.last() }
    check(com.wineff.akonmoney.ffi.legacyMajorToMinor(12_345.67, 2u) == 1_234_567L)
    check(com.wineff.akonmoney.ffi.minorToLegacyMajor(1_234_567L, 2u) == 12_345.67)

    val inflation = store.lifestyleInflationSteps(
        listOf(
            com.wineff.akonmoney.ffi.IncomeStepInput("2026-01", 4_000_000L),
            com.wineff.akonmoney.ffi.IncomeStepInput("2026-10", 5_200_000L)
        ),
        "2026-11-14",
        "Asia/Manila"
    )
    check(inflation is com.wineff.akonmoney.ffi.LifestyleInflationOut.NotEnoughData && inflation.monthsMissing == 3L) { inflation }

    val comparison = store.compareTags(listOf(-1L), "", "", "Asia/Manila")
    check(comparison.rows.isEmpty() && comparison.grandTotalMinor == 18_900L) { comparison }

    val assessed = com.wineff.akonmoney.ffi.assessPassphrase("short one".toByteArray(), "juan")
    check(assessed.refusal == ErrorCode.SyncPassphraseTooShort(12L)) { assessed }
    val typo = runCatching { com.wineff.akonmoney.ffi.checkRecoveryKey("AAAAA-AAAAA".toByteArray()) }.exceptionOrNull()
    check(typo is FfiException.Validation && typo.code == ErrorCode.SyncRecoveryKeyTypo) { typo.toString() }
    check(store.pendingRebaseCount() == 0uL) { "pending rebase" }
    val unconfigured = runCatching {
        com.wineff.akonmoney.ffi.SyncClient(
            store,
            com.wineff.akonmoney.ffi.SyncConfig(ByteArray(0), "/tmp", "/tmp", "Asia/Manila"),
            object : com.wineff.akonmoney.ffi.KeystoreSealer {
                override fun seal(plaintext: ByteArray): ByteArray = plaintext
                override fun unseal(sealed: ByteArray): ByteArray = sealed
            },
            object : com.wineff.akonmoney.ffi.HttpSender {
                override fun send(request: com.wineff.akonmoney.ffi.HttpRequestRecord): com.wineff.akonmoney.ffi.HttpResponseRecord =
                    throw com.wineff.akonmoney.ffi.HttpFailure.Unreachable()
            },
        )
    }.exceptionOrNull()
    check(unconfigured is FfiException.Validation && unconfigured.code == ErrorCode.SyncNotConfigured) { unconfigured.toString() }

    val note = com.wineff.akonmoney.ffi.receiptNote("Kusina Verde", "CHKN ADOBO · 2 × ₱195")
    check(note.text == "Kusina Verde · CHKN ADOBO · 2 × ₱195" && !note.shortened) { note }
    check(com.wineff.akonmoney.ffi.receiptSharedNoteMaxChars() == 59u)
    fun ocrLine(text: String, row: Int, left: Double): com.wineff.akonmoney.ffi.OcrLineInput {
        val top = 60.0 + 44.0 * row
        val right = left + 18.0 * text.length
        return com.wineff.akonmoney.ffi.OcrLineInput(
            text, 0.97,
            listOf(
                com.wineff.akonmoney.ffi.OcrPointInput(left, top), com.wineff.akonmoney.ffi.OcrPointInput(right, top),
                com.wineff.akonmoney.ffi.OcrPointInput(right, top + 30.0), com.wineff.akonmoney.ffi.OcrPointInput(left, top + 30.0)
            )
        )
    }
    val receipt = com.wineff.akonmoney.ffi.parseReceipt(
        com.wineff.akonmoney.ffi.OcrPageInput(
            800u, 300u,
            listOf(ocrLine("HALO-HALO", 0, 40.0), ocrLine("120.00", 0, 652.0), ocrLine("TOTAL", 1, 40.0), ocrLine("120.00", 1, 652.0))
        ),
        "Asia/Manila", "PHP", "USD"
    )
    check(receipt.rows.single().amountMinor == 12_000L && receipt.rowsMatchTotal) { receipt }
    val drafts = store.saveExpenseDrafts(
        listOf(NewExpenseInput(12_000, "HALO-HALO", "2026-11-14", listOf(), null, null)),
        "Asia/Manila"
    )
    check(store.suggestTags(listOf("HALO-HALO"), null).single() == null) { "untagged" }
    store.deleteExpenses(drafts.map { it.id }, "Asia/Manila")

    store.close()
    File(dbPath).delete()
    println("jvm smoke ok")
}
