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
import android.widget.FrameLayout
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
import androidx.core.view.doOnLayout
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError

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

    /** Anchored adaptive banner shown below the server card; null before load. */
    private var bannerAdView: AdView? = null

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

        // AdMob: anchored adaptive banner below the server card. Purely additive;
        // it never touches the connection control or server-selection flow.
        setupBanner()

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

        // The detail line carries only the published ping and speed; session
        // counts and other figures are left out so the card stays uncluttered.
        binding.serverDetailText.text = server?.let { describe(it) }
            ?: getString(R.string.select_server_hint)
    }

    /**
     * Summarises the selected server for the SERVER card.
     *
     * Shows only the published ping and speed; session counts and any other
     * figures are left out so the card stays uncluttered. Values that were
     * not published are omitted rather than guessed.
     */
    private fun describe(server: VpnServer): String {
        val parts = mutableListOf<String>()
        server.pingMillis?.let { parts += getString(R.string.server_ping_format, it.toString()) }
        server.speedMbps?.let {
            parts += getString(R.string.server_speed_format, String.format(java.util.Locale.getDefault(), "%.2f", it))
        }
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

    override fun onStart() {
        super.onStart()
        bannerAdView?.resume()
    }

    override fun onStop() {
        super.onStop()
        bannerAdView?.pause()
    }

    /**
     * Anchored adaptive banner below the server card. Sized from the banner's
     * measured width once laid out, resumed/paused with the view lifecycle and
     * destroyed with it. Collapsed when the ad cannot load so no blank space is
     * left between the server card and the bottom of the screen.
     */
    private fun setupBanner() {
        // Built programmatically so the size can be the runtime-computed
        // anchored adaptive size. The XML only declares an empty container
        // (its id is kept so existing constraints still resolve); an XML
        // <AdView> would require adSize/adUnitId attributes at inflation.
        val container = binding.adView
        val adView = AdView(requireContext())
        bannerAdView = adView
        container.addView(
            adView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        adView.adUnitId = getString(R.string.admob_banner_unit_id)
        adView.adListener = object : AdListener() {
            override fun onAdLoaded() {
                adView.visibility = View.VISIBLE
            }
            override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                // Leave no blank gap when the banner can't load.
                adView.visibility = View.GONE
            }
        }
        container.doOnLayout {
            val widthDp = (container.width / resources.displayMetrics.density).toInt()
            // getCurrentOrientationAnchoredAdaptiveBannerAdSize is @NonNull in
            // play-services-ads 23.6.0, so no null guard is needed here.
            val adSize = AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(
                requireContext(), widthDp,
            )
            adView.setAdSize(adSize)
            adView.loadAd(AdRequest.Builder().build())
        }
    }

    override fun onDestroyView() {
        // Decorative animations must not outlive their views.
        stopDecorativeAnimations()
        bannerAdView?.destroy()
        bannerAdView = null
        // The VPN service is intentionally NOT stopped here: tearing down the
        // view (rotation, navigation) must not kill a running tunnel.
        super.onDestroyView()
        _binding = null
    }
}