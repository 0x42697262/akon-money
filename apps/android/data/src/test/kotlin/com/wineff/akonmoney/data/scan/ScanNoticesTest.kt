package com.wineff.akonmoney.data.scan

import org.junit.Test
import kotlin.test.assertTrue

class ScanNoticesTest {
    @Test
    fun `every component statically linked into ONNX Runtime has its notice`() {
        val notices = ScanNotices.load()
        val ort = notices.single { it.component == "ONNX Runtime third-party components" }
        for (component in listOf("protobuf", "abseil", "flatbuffers", "Eigen", "onnx")) {
            assertTrue(component in ort.text, component)
        }
        assertTrue(notices.all { it.text.isNotBlank() })
    }
}
