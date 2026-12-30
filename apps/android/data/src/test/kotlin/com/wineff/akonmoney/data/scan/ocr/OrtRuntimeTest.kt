package com.wineff.akonmoney.data.scan.ocr

import ai.onnxruntime.OrtEnvironment
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class OrtRuntimeTest {
    @Test
    fun `telemetry is switched off before the environment exists, and only once`() {
        val calls = mutableListOf<String>()
        val runtime =
            OrtRuntime(
                setEnv = { name, value -> calls += "$name=$value" },
                create = {
                    calls += "create"
                    OrtEnvironment.getEnvironment()
                },
            )
        assertEquals(emptyList(), calls, "nothing happens before a scan needs the reader")
        val first = runtime.environment()
        val second = runtime.environment()
        assertSame(first, second)
        assertEquals(listOf("ORT_DISABLE_TELEMETRY=1", "create"), calls)
    }

    @Test
    fun `the engine asks for the runtime only when it reads`() {
        var asked = 0
        val engine =
            OcrEngine(
                models = { error("no model is read before a scan") },
                environment = {
                    asked++
                    OrtEnvironment.getEnvironment()
                },
            )
        engine.close()
        assertEquals(0, asked)
    }
}
