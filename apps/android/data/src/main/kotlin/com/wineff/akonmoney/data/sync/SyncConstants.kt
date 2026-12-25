package com.wineff.akonmoney.data.sync

internal object SyncConstants {
    const val SERVER_KEY_BYTES = 32
    const val HEX_DIGITS_PER_BYTE = 2
    const val HEX_RADIX = 16
    const val HTTPS_SCHEME = "https"
    const val PATH_PREFIX = "/"
    const val NETWORK_PATH_PREFIX = "//"
    const val CONNECT_TIMEOUT_MILLIS = 15_000
    const val READ_TIMEOUT_MILLIS = 60_000
    const val READ_BUFFER_BYTES = 16_384
    const val KEY_ALIAS = "akon-money-sync-identity"
    const val ANDROID_KEY_STORE = "AndroidKeyStore"
    const val CIPHER = "AES/GCM/NoPadding"
    const val KEY_BITS = 256
    const val GCM_TAG_BITS = 128
    const val GCM_IV_BYTES = 12
    const val SEAL_FORMAT: Byte = 1
    const val WORK_NOW = "akon-money-sync-now"
    const val WORK_PERIODIC = "akon-money-sync-periodic"
    const val SECRET_BYTES_PER_CHAR = 4
    const val LOG_SERVICE = "sync"
    const val CHECK_FAILED_EVENT = "sync_check_failed"
    const val CODE_FIELD = "code"
    const val NOTICES_DIR = "notices/"
    const val BACKUP_PATH_SEPARATOR = '/'
}
