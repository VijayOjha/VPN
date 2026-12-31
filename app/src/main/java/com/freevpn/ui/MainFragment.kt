package com.freevpn.ui

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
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
 * The circular connection control runs the VPN permission flow and starts the
 * OpenVPN 3 VPN service; while connected the same control disconnects. The
 * orbital glow and segment animations are purely decorative and run only while
 * the view is STARTED. Server selection and settings entries remain UI-only
 * placeholders until later tasks.
 */
class MainFragment : Fragment() {

    private var _binding: FragmentMainBinding? = null

    // Only valid between onCreateView and onDestroyView.
    private val binding get() = _binding!!

    private val viewModel: MainViewModel by activityViewModels {
        MainViewModelFactory(requireContext().applicationContext)
    }

    /** Decorative animation handles; cancelled whenever the view stops. */
    private var segmentAnimator: ObjectAnimator? = null
    private var glowAnimator: ObjectAnimator? = null

    /** Rotation speed currently applied to the orbital segment ring. */
    private var rotationSpeedMs = ROTATION_IDLE_MS

    /** Last status rendered; used for the one-shot confirmation pop. */
    private var lastRenderedStatus: ConnectionStatus? = null

    private companion object {
        /** Slow idle drift of the orbital segments. */
        const val ROTATION_IDLE_MS = 12_000

        /** Steady drift while a tunnel is up. */
        const val ROTATION_ACTIVE_MS = 6_000

        /** Fast spin while a connection attempt is in flight. */
        const val ROTATION_BUSY_MS = 1_500

        /** Glow pulse period in milliseconds. */
        const val GLOW_PULSE_MS = 2_400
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

        // Decorative animations run only while the screen is visible.
        viewLifecycleOwner.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> startDecorativeAnimations()
                Lifecycle.Event.ON_STOP -> stopDecorativeAnimations()
                else -> Unit
            }
        })
    }

    private fun render(state: MainUiState) {
        val status = state.connectionStatus

        // Circular control headline and hint per state; colour reflects the state.
        binding.connectionStatusText.setText(titleFor(status))
        binding.connectionStatusText.setTextColor(
            ContextCompat.getColor(requireContext(), statusColorFor(status))
        )
        binding.connectionHintText.setText(hintFor(status))

        // The segment ring spins faster while a connection attempt is in flight.
        updateRotationSpeed(status)

        // Subtle confirmation pop when the tunnel comes up.
        if (status == ConnectionStatus.CONNECTED && lastRenderedStatus != ConnectionStatus.CONNECTED) {
            val control = binding.connectButton
            control.animate().cancel()
            control.animate()
                .scaleX(1.04f)
                .scaleY(1.04f)
                .setDuration(160)
                .withEndAction {
                    control.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
                }
                .start()
        }
        lastRenderedStatus = status

        val server = state.selectedServer
        binding.selectedServerText.text = server?.displayName
            ?: getString(R.string.server_not_selected)

        // Country line from the published country code/name; hidden when absent.
        if (server != null && server.country.isNotBlank()) {
            binding.serverCountryText.text = countryLabel(server)
            binding.serverCountryText.visibility = View.VISIBLE
        } else {
            binding.serverCountryText.visibility = View.GONE
        }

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
     * omitted rather than guessed. The country has its own card field, so it
     * is not repeated in the detail line.
     */
    private fun describe(server: VpnServer): String {
        val parts = mutableListOf<String>()
        server.pingMillis?.let { parts += getString(R.string.server_ping_format, it.toString()) }
        server.speedMbps?.let {
            parts += getString(R.string.server_speed_format, String.format(java.util.Locale.getDefault(), "%.2f", it))
        }
        server.vpnSessions?.let { parts += getString(R.string.server_sessions_format, it.toString()) }
        if (parts.isEmpty()) return server.displayName
        return parts.joinToString(" · ")
    }

    /** Headline string shown inside the circular control for a status. */
    private fun titleFor(status: ConnectionStatus): Int = when (status) {
        ConnectionStatus.DISCONNECTED -> R.string.state_disconnected_title
        ConnectionStatus.CONNECTING -> R.string.state_connecting_title
        ConnectionStatus.CONNECTED -> R.string.state_connected_title
        ConnectionStatus.DISCONNECTING -> R.string.state_disconnecting_title
        ConnectionStatus.ERROR -> R.string.state_error_title
    }

    /** Supporting hint under the headline; empty while an action is in flight. */
    private fun hintFor(status: ConnectionStatus): Int = when (status) {
        ConnectionStatus.DISCONNECTED -> R.string.state_disconnected_hint
        ConnectionStatus.CONNECTING -> R.string.state_connecting_hint
        ConnectionStatus.CONNECTED -> R.string.state_connected_hint
        ConnectionStatus.DISCONNECTING -> R.string.state_disconnecting_hint
        ConnectionStatus.ERROR -> R.string.state_error_hint
    }

    /** Headline colour per state: green when up, red on failure, neutral otherwise. */
    private fun statusColorFor(status: ConnectionStatus): Int = when (status) {
        ConnectionStatus.CONNECTED -> R.color.accent
        ConnectionStatus.ERROR -> R.color.error
        else -> R.color.text_primary
    }

    /**
     * Country line for the server card: flag emoji derived from the published
     * country code when it is a well-formed two-letter code, followed by the
     * published country name. Nothing is invented when neither is present.
     */
    private fun countryLabel(server: VpnServer): String {
        val code = server.countryCode
        if (code != null && code.length == 2 && code.all { it.isLetter() }) {
            val builder = StringBuilder()
            for (c in code.uppercase()) {
                builder.appendCodePoint(0x1F1E6 + (c - 'A'))
            }
            builder.append(' ').append(server.country)
            return builder.toString()
        }
        return server.country
    }

    /** Spins the orbital segment ring faster while a connection attempt runs. */
    private fun updateRotationSpeed(status: ConnectionStatus) {
        val target = when (status) {
            ConnectionStatus.CONNECTING, ConnectionStatus.DISCONNECTING -> ROTATION_BUSY_MS
            ConnectionStatus.CONNECTED -> ROTATION_ACTIVE_MS
            else -> ROTATION_IDLE_MS
        }
        if (target == rotationSpeedMs) return
        rotationSpeedMs = target
        segmentAnimator?.setDuration(target.toLong())
    }

    /** Starts the decorative rotation and glow pulse; called on every ON_START. */
    private fun startDecorativeAnimations() {
        if (_binding == null) return
        segmentAnimator = ObjectAnimator
            .ofFloat(binding.orbitSegments, View.ROTATION, 0f, 360f)
            .apply {
                duration = rotationSpeedMs.toLong()
                interpolator = LinearInterpolator()
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        glowAnimator = ObjectAnimator
            .ofFloat(binding.orbitGlow, View.ALPHA, 0.35f, 1f)
            .apply {
                duration = GLOW_PULSE_MS.toLong()
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
    }

    /** Cancels both animations so nothing decorative runs while stopped. */
    private fun stopDecorativeAnimations() {
        segmentAnimator?.cancel()
        segmentAnimator = null
        glowAnimator?.cancel()
        glowAnimator = null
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
        // Decorative animations must not outlive their views.
        stopDecorativeAnimations()
        // The VPN service is intentionally NOT stopped here: tearing down the
        // view (rotation, navigation) must not kill a running tunnel.
        super.onDestroyView()
        _binding = null
    }
}