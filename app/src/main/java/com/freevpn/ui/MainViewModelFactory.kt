package com.freevpn.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.freevpn.data.VpnRepositories
import com.freevpn.data.VpnRepository
import com.freevpn.data.persistence.connectionHistoryStore
import com.freevpn.data.persistence.selectedServerStore

/**
 * Builds [MainViewModel] with a DataStore-backed selection store, so the
 * user's server choice survives app restarts, and hands it the application
 * context used to start and stop the VPN service. Created from the
 * application context to avoid holding an Activity reference.
 */
class MainViewModelFactory(private val context: Context) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(MainViewModel::class.java)) {
            val repository = VpnRepository(
                selectionStore = context.selectedServerStore(),
                historyStore = context.connectionHistoryStore(),
            )
            // Published once so the VPN service can record connection outcomes and
            // pick ranked retry candidates without owning connection state.
            VpnRepositories.install(repository)
            return MainViewModel(repository, context) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}