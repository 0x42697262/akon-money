package com.wineff.akonmoney

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

fun applicationScope(dispatcher: CoroutineDispatcher, onFailure: (Throwable) -> Unit): CoroutineScope =
    CoroutineScope(SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, error -> onFailure(error) })
