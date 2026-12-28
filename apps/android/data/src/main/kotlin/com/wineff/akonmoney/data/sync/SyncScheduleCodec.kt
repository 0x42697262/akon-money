package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.domain.sync.BackgroundCheck
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.UploadAfterEdit
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

internal object SyncScheduleFields {
    const val SYNC_ON_OPEN = "sync_on_open"
    const val BACKGROUND_CHECK = "background_check"
    const val UPLOAD_AFTER_EDIT = "upload_after_edit"
    const val MOBILE_DATA = "mobile_data"
    const val ONLY_WHILE_CHARGING = "only_while_charging"
}

internal object SyncScheduleCodec {
    private val checks =
        mapOf(
            BackgroundCheck.FifteenMinutes to "15m",
            BackgroundCheck.Hourly to "1h",
            BackgroundCheck.SixHours to "6h",
            BackgroundCheck.TwelveHours to "12h",
            BackgroundCheck.Daily to "24h",
            BackgroundCheck.Off to "off",
        )
    private val uploads =
        mapOf(
            UploadAfterEdit.RightAway to "now",
            UploadAfterEdit.AfterTenSeconds to "10s",
            UploadAfterEdit.AfterOneMinute to "1m",
            UploadAfterEdit.OnlyOnSyncNow to "manual",
        )
    private val booleanFields =
        setOf(SyncScheduleFields.SYNC_ON_OPEN, SyncScheduleFields.MOBILE_DATA, SyncScheduleFields.ONLY_WHILE_CHARGING)

    fun encode(schedule: SyncSchedule): String = JsonObject(
        mapOf(
            SyncScheduleFields.SYNC_ON_OPEN to JsonPrimitive(schedule.syncOnOpen),
            SyncScheduleFields.BACKGROUND_CHECK to JsonPrimitive(checks.getValue(schedule.backgroundCheck)),
            SyncScheduleFields.UPLOAD_AFTER_EDIT to JsonPrimitive(uploads.getValue(schedule.uploadAfterEdit)),
            SyncScheduleFields.MOBILE_DATA to JsonPrimitive(schedule.mobileData),
            SyncScheduleFields.ONLY_WHILE_CHARGING to JsonPrimitive(schedule.onlyWhileCharging),
        ),
    ).toString()

    fun decode(raw: String?): SyncSchedule {
        val fields = raw?.let(::objectOrNull) ?: return SyncSchedule()
        return SyncSchedule(
            syncOnOpen = fields.flag(SyncScheduleFields.SYNC_ON_OPEN) ?: SyncSchedule.DEFAULT_SYNC_ON_OPEN,
            backgroundCheck =
            checks.choice(fields.word(SyncScheduleFields.BACKGROUND_CHECK)) ?: SyncSchedule.DEFAULT_BACKGROUND_CHECK,
            uploadAfterEdit =
            uploads.choice(fields.word(SyncScheduleFields.UPLOAD_AFTER_EDIT)) ?: SyncSchedule.DEFAULT_UPLOAD_AFTER_EDIT,
            mobileData = fields.flag(SyncScheduleFields.MOBILE_DATA) ?: SyncSchedule.DEFAULT_MOBILE_DATA,
            onlyWhileCharging =
            fields.flag(SyncScheduleFields.ONLY_WHILE_CHARGING) ?: SyncSchedule.DEFAULT_ONLY_WHILE_CHARGING,
        )
    }

    fun isValid(raw: String?): Boolean = raw == null || objectOrNull(raw)?.let(::hasEveryField) == true

    private fun hasEveryField(fields: JsonObject): Boolean = booleanFields.all { fields.flag(it) != null } &&
        checks.choice(fields.word(SyncScheduleFields.BACKGROUND_CHECK)) != null &&
        uploads.choice(fields.word(SyncScheduleFields.UPLOAD_AFTER_EDIT)) != null

    private fun objectOrNull(raw: String): JsonObject? = try {
        Json.parseToJsonElement(raw) as? JsonObject
    } catch (_: SerializationException) {
        null
    }

    private fun JsonObject.flag(name: String): Boolean? =
        (get(name) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

    private fun JsonObject.word(name: String): String? = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun <T> Map<T, String>.choice(word: String?): T? =
        word?.let { wanted -> entries.firstOrNull { it.value == wanted }?.key }
}
