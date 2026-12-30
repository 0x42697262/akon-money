package com.wineff.akonmoney.data.scan

import com.wineff.akonmoney.domain.sync.ThirdPartyNotice

internal object ScanNotices {
    private const val NOTICES_DIR = "notices/"
    private val BUNDLED = listOf(
        Triple("PaddleOCR PP-OCRv6 and PP-LCNet models", "Apache-2.0", "paddleocr-models.txt"),
        Triple("ONNX Runtime", "MIT", "onnxruntime.txt"),
        Triple("ONNX Runtime third-party components", "BSD, Apache-2.0, MIT and others", "onnxruntime-third-party.txt"),
    )

    fun load(): List<ThirdPartyNotice> = BUNDLED.map { (component, license, file) ->
        val text = checkNotNull(ScanNotices::class.java.classLoader)
            .getResourceAsStream(NOTICES_DIR + file)
            ?.use { it.readBytes().toString(Charsets.UTF_8) }
            .orEmpty()
        ThirdPartyNotice(component, license, text)
    }
}
