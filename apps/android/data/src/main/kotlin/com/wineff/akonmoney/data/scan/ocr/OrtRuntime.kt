package com.wineff.akonmoney.data.scan.ocr

import ai.onnxruntime.OrtEnvironment

internal class OrtRuntime(
    private val setEnv: (String, String) -> Unit,
    private val create: () -> OrtEnvironment = OrtEnvironment::getEnvironment,
) {
    private val created: OrtEnvironment by lazy {
        setEnv(TELEMETRY_SWITCH, OFF)
        create().also { it.setTelemetry(false) }
    }

    fun environment(): OrtEnvironment = created

    companion object {
        const val TELEMETRY_SWITCH = "ORT_DISABLE_TELEMETRY"
        const val OFF = "1"
    }
}
