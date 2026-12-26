package com.wineff.akonmoney.ui.feature.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import kotlin.reflect.KClass

class Cleared<VM : ViewModel>(create: () -> VM, type: KClass<VM>) {
    private val store = ViewModelStore()
    val viewModel: VM =
        ViewModelProvider.create(
            store,
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T =
                    modelClass.java.cast(create())!!
            },
        )[type]

    fun clear() = store.clear()
}
