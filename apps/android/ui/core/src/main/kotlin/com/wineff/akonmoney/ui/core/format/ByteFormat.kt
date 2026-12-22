package com.wineff.akonmoney.ui.core.format

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.ui.core.R
import java.math.BigDecimal
import java.math.RoundingMode

private const val BYTE_STEP = 1_024L
private const val BYTE_DECIMALS = 1

enum class ByteUnit(@param:StringRes val label: Int) {
    Bytes(R.string.bytes_b),
    Kilobytes(R.string.bytes_kb),
    Megabytes(R.string.bytes_mb),
    Gigabytes(R.string.bytes_gb),
}

data class ByteSize(val amount: String, val unit: ByteUnit)

fun byteSize(bytes: Long): ByteSize {
    var value = BigDecimal.valueOf(bytes.coerceAtLeast(0))
    var unit = 0
    val step = BigDecimal.valueOf(BYTE_STEP)
    while (value >= step && unit < ByteUnit.entries.lastIndex) {
        value = value.divide(step)
        unit += 1
    }
    val rounded = value.setScale(if (unit == 0) 0 else BYTE_DECIMALS, RoundingMode.HALF_UP).stripTrailingZeros()
    return ByteSize(rounded.toPlainString(), ByteUnit.entries[unit])
}

fun formatBytes(bytes: Long, resources: Resources): String =
    byteSize(bytes).let { size -> resources.getString(size.unit.label, size.amount) }

@Composable
fun formatBytes(bytes: Long): String = byteSize(bytes).let { size -> stringResource(size.unit.label, size.amount) }
