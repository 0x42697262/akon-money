package com.wineff.akonmoney.shell

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SAVED_STATE_REGISTRY_OWNER_KEY
import androidx.lifecycle.SavedStateViewModelFactory
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.enableSavedStateHandles
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner

class SheetStores : ViewModel() {
    private val stores = mutableMapOf<Int, ViewModelStore>()

    val open: Int get() = stores.size

    fun store(id: Int): ViewModelStore = stores.getOrPut(id) { ViewModelStore() }

    fun release(id: Int) {
        stores.remove(id)?.clear()
    }

    override fun onCleared() {
        stores.values.forEach { it.clear() }
        stores.clear()
    }
}

class SheetOwner(override val viewModelStore: ViewModelStore, restored: Bundle?) :
    ViewModelStoreOwner,
    SavedStateRegistryOwner,
    HasDefaultViewModelProviderFactory {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val controller = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory = SavedStateViewModelFactory()
    override val defaultViewModelCreationExtras: CreationExtras
        get() =
            MutableCreationExtras().apply {
                set(SAVED_STATE_REGISTRY_OWNER_KEY, this@SheetOwner)
                set(VIEW_MODEL_STORE_OWNER_KEY, this@SheetOwner)
            }

    init {
        controller.performAttach()
        enableSavedStateHandles()
        controller.performRestore(restored)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    fun save(): Bundle = Bundle().also(controller::performSave)
}

@Composable
fun rememberSheetOwner(id: Int, stores: SheetStores): SheetOwner = rememberSaveable(
    id,
    saver = Saver(save = { it.save() }, restore = { SheetOwner(stores.store(id), it) }),
) {
    SheetOwner(stores.store(id), null)
}
