package com.freevpn.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.freevpn.R
import com.freevpn.data.model.ConnectionStatus
import com.freevpn.databinding.FragmentMainBinding
import kotlinx.coroutines.launch

import com.freevpn.data.model.VpnServer

/**
 * The FreeVPN home screen.
 *
 * Renders connection status and the selected server from [MainViewModel].
 * The Connect button runs the VPN permission flow and starts the OpenVPN 3 VPN
 * service; while connected the same button disconnects. Server selection and
 * settings entries remain UI-only placeholders until later tasks.
 */
class MainFragment : Fragment() {

    private var _binding: FragmentMainBinding? = null

    // Only valid between onCreateView and onDestroyView.
    private val binding get() = _binding!!

    private val viewModel: MainViewModel by activityViewModels {
        MainViewModelFactory(requireContext().applicationContext)
    }

    /** Launches the system VPN consent screen; OK starts the tunnel, denial stays disconnected. */
    private val vpnConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.startVpnService()
        } else {
            // Denied: stay disconnected and say so clearly.
            Toast.makeText(requireContext(), R.string.vpn_permission_denied, Toast.LENGTH_SHORT).show()
        }
    }

    /** Requests POST_NOTIFICATIONS on Android 13+; denial only hides the status notification. */
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Result is not significant: the tunnel and UI keep working either way.
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentMainBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.connectButton.setOnClickListener { onConnectButtonClicked() }
        binding.serverSelectorCard.setOnClickListener { openServerSelection() }
        binding.settingsButton.setOnClickListener {
            showNotAvailableYet()
        }

        // Ask for notification permission once on Android 13+ so the status
        // notification can be shown; never assumed granted, never crashes on denial.
        requestNotificationPermissionIfNeeded()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> render(state) }
            }
        }
    }

    private fun render(state: MainUiState) {
        binding.connectionStatusText.setText(state.connectionStatus.labelResId)

        // The button offers Connect except while a tunnel is actually up, where
        // it must read Disconnect so a tap closes the session.
        binding.connectButton.setText(
            if (state.connectionStatus == ConnectionStatus.CONNECTED) {
                R.string.disconnect
            } else {
                R.string.connect
            }
        )

        val server = state.selectedServer
        binding.selectedServerText.text = server?.displayName
            ?: getString(R.string.server_not_selected)

        val detail = server?.let { describe(it) } ?: getString(R.string.select_server_hint)
        binding.serverDetailText.text = if (server != null && state.selectedServerUnavailable) {
            "$detail · ${getString(R.string.server_not_in_published_list)}"
        } else {
            detail
        }
    }

    /**
     * Summarises the selected server for the SERVER card.
     *
     * Only values that were actually published are shown; anything missing is
     * omitted rather than guessed.
     */
    private fun describe(server: VpnServer): String {
        val parts = mutableListOf<String>()
        if (server.country.isNotBlank() && server.country != server.displayName) parts += server.country
        server.pingMillis?.let { parts += getString(R.string.server_ping_format, it.toString()) }
        server.speedMbps?.let {
            parts += getString(R.string.server_speed_format, String.format(java.util.Locale.getDefault(), "%.2f", it))
        }
        if (parts.isEmpty()) return server.displayName
        return parts.joinToString(" · ")
    }

    private fun openServerSelection() {
        parentFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.mainContainer, ServerSelectionFragment())
            .addToBackStack("serverSelection")
            .commit()
    }

    private fun showNotAvailableYet() {
        Toast.makeText(requireContext(), R.string.feature_not_available_yet, Toast.LENGTH_SHORT).show()
    }

    /**
     * Connect while disconnected runs the permission flow and starts the test
     * tunnel; while connected the same button disconnects. Taps during
     * CONNECTING/DISCONNECTING are ignored so the consent screen is never
     * shown repeatedly without user action.
     */
    private fun onConnectButtonClicked() {
        when (viewModel.connectionStatus()) {
            ConnectionStatus.CONNECTED -> viewModel.requestDisconnect()
            ConnectionStatus.DISCONNECTED, ConnectionStatus.ERROR -> requestVpnPermissionAndConnect()
            else -> { /* A connection or disconnect is already in flight. */ }
        }
    }

    /**
     * Starts the tunnel only once VPN permission exists.
     *
     * VpnService.prepare returns null when permission is already granted; a
     * non-null intent is the system consent screen, launched once from this
     * user action.
     */
    private fun requestVpnPermissionAndConnect() {
        val consentIntent = VpnService.prepare(requireContext().applicationContext)
        if (consentIntent == null) {
            viewModel.startVpnService()
        } else {
            vpnConsentLauncher.launch(consentIntent)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onDestroyView() {
        // The VPN service is intentionally NOT stopped here: tearing down the
        // view (rotation, navigation) must not kill a running tunnel.
        super.onDestroyView()
        _binding = null
    }
}