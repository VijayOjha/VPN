package com.freevpn.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.freevpn.R
import com.freevpn.data.ServerSortOrder
import com.freevpn.databinding.FragmentServerSelectionBinding
import kotlinx.coroutines.launch
import androidx.lifecycle.repeatOnLifecycle

/**
 * Lists the publicly published free VPN servers so the user can pick one.
 *
 * Selecting a server records the choice and returns to the home screen; it
 * does not connect to the server. Loading, empty and error states are all
 * rendered explicitly, with a retry action for the failure cases.
 */
class ServerSelectionFragment : Fragment() {

    private var _binding: FragmentServerSelectionBinding? = null
    private val binding get() = _binding!!

    private val viewModel: MainViewModel by activityViewModels {
        MainViewModelFactory(requireContext().applicationContext)
    }
    private lateinit var adapter: ServerAdapter
    /** Country options last written into the spinner, to avoid needless rebuilds. */
    private var renderedCountryOptions: List<String>? = null
    /** True while controls are re-synced from state, so listener callbacks
     *  caused by our own programmatic selections are ignored. */
    private var syncingFilterControls = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentServerSelectionBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        adapter = ServerAdapter { server ->
            viewModel.selectServer(server)
            parentFragmentManager.popBackStack()
        }

        binding.serverList.layoutManager = LinearLayoutManager(requireContext())
        binding.serverList.adapter = adapter

        binding.refreshButton.setOnClickListener { viewModel.loadServers(isRefresh = true) }
        binding.retryButton.setOnClickListener { viewModel.loadServers(isRefresh = true) }
        binding.backButton.setOnClickListener { parentFragmentManager.popBackStack() }
        binding.clearSelectionButton.setOnClickListener { viewModel.clearSelection() }

        setupSortControls()
        setupCountryControls()
        setupUptimeControls()
        binding.pingFilterChip.setOnCheckedChangeListener { _, checked ->
            if (!syncingFilterControls) viewModel.setRequirePublishedPing(checked)
        }
        binding.speedFilterChip.setOnCheckedChangeListener { _, checked ->
            if (!syncingFilterControls) viewModel.setRequirePublishedSpeed(checked)
        }
        binding.clearFiltersButton.setOnClickListener { viewModel.clearServerFilters() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                viewModel.uiState.collect { render(it) }
            }
        }
    }

    private fun render(state: MainUiState) {
        val loading = state.serverListStatus == ServerListStatus.LOADING
        val hasServers = state.serverListStatus == ServerListStatus.LOADED && state.displayedServers.isNotEmpty()

        binding.loadingProgress.visibility = if (loading) View.VISIBLE else View.GONE
        binding.serverList.visibility = if (hasServers) View.VISIBLE else View.GONE
        binding.listMessageContainer.visibility =
            if (hasServers || loading) View.GONE else View.VISIBLE

        when (state.serverListStatus) {
            ServerListStatus.LOADING ->
                binding.listStatusText.setText(R.string.server_list_loading)
            ServerListStatus.LOADED -> {
                binding.listStatusText.text = if (state.serverFilter.isDefault) {
                    getString(R.string.server_list_count, state.displayedServers.size)
                } else {
                    getString(R.string.server_list_count_filtered, state.displayedServers.size, state.servers.size)
                }
                binding.listMessageText.text =
                    if (!state.serverFilter.isDefault) {
                        getString(R.string.server_list_filtered_empty)
                    } else {
                        getString(R.string.server_list_empty)
                    }
            }
            ServerListStatus.EMPTY -> {
                binding.listStatusText.text = ""
                binding.listMessageText.setText(R.string.server_list_empty)
            }
            ServerListStatus.ERROR -> {
                binding.listStatusText.text = ""
                binding.listMessageText.text = state.serverListError ?: getString(R.string.server_list_error)
            }
            ServerListStatus.IDLE -> binding.listStatusText.text = ""
        }

        // The clear-selection affordance only makes sense while something is selected.
        binding.clearSelectionButton.visibility =
            if (state.selectedServer != null) View.VISIBLE else View.GONE

        adapter.submit(state.displayedServers)
        syncFilterControls(state)
    }

    /**
     * Re-syncs every sort/filter control with the current state. The
     * [syncingFilterControls] flag suppresses listener callbacks triggered by
     * our own programmatic selections, so state can never loop back into the
     * view model (notably when the country adapter is rebuilt and auto-selects
     * position 0 during a refresh).
     */
    private fun syncFilterControls(state: MainUiState) {
        syncingFilterControls = true
        try {
            binding.sortSpinner.setSelection(state.sortOrder.ordinal)

            if (state.countryOptions != renderedCountryOptions) {
                renderedCountryOptions = state.countryOptions
                val labels = listOf(getString(R.string.server_filter_all_countries)) + state.countryOptions
                binding.countrySpinner.adapter = buildSpinnerAdapter(labels)
            }
            val countryPosition = if (state.serverFilter.country == null) {
                0
            } else {
                state.countryOptions.indexOfFirst { it.equals(state.serverFilter.country, ignoreCase = true) }
                    .coerceAtLeast(0)
            }
            binding.countrySpinner.setSelection(countryPosition)

            binding.pingFilterChip.isChecked = state.serverFilter.requirePublishedPing
            binding.speedFilterChip.isChecked = state.serverFilter.requirePublishedSpeed

            binding.uptimeFilterSpinner.visibility = if (state.hasUptimeData) View.VISIBLE else View.GONE
            binding.uptimeFilterSpinner.setSelection(uptimePositionFor(state.serverFilter.minUptimeMillis))
        } finally {
            syncingFilterControls = false
        }
    }

    /** Builds the sort spinner; the label order matches the enum declaration
     *  order, so spinner position == [ServerSortOrder] ordinal. */
    private fun setupSortControls() {
        binding.sortSpinner.adapter = buildSpinnerAdapter(
            listOf(
                getString(R.string.sort_recommended),
                getString(R.string.sort_lowest_ping),
                getString(R.string.sort_highest_speed),
                getString(R.string.sort_highest_uptime),
                getString(R.string.sort_country),
            )
        )
        binding.sortSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (syncingFilterControls) return
                viewModel.setSortOrder(sortOrderFor(position))
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    /** The country spinner adapter is (re)built in [syncFilterControls] once
     *  country options arrive; position 0 is always "All countries". */
    private fun setupCountryControls() {
        binding.countrySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (syncingFilterControls) return
                val country = if (position == 0) {
                    null
                } else {
                    binding.countrySpinner.getItemAtPosition(position) as String
                }
                viewModel.setCountryFilter(country)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    /** Uptime threshold options; the spinner is hidden when no server
     *  publishes uptime at all. */
    private fun setupUptimeControls() {
        binding.uptimeFilterSpinner.adapter = buildSpinnerAdapter(
            listOf(
                getString(R.string.server_filter_uptime_any),
                getString(R.string.server_filter_uptime_min_1_day),
                getString(R.string.server_filter_uptime_min_7_days),
                getString(R.string.server_filter_uptime_min_30_days),
            )
        )
        binding.uptimeFilterSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (syncingFilterControls) return
                viewModel.setMinUptimeMillis(uptimeThresholdFor(position))
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    /** Spinner position -> sort order; positions mirror the enum declaration order. */
    private fun sortOrderFor(position: Int): ServerSortOrder {
        val orders = ServerSortOrder.values()
        return orders[position.coerceIn(0, orders.size - 1)]
    }

    private fun buildSpinnerAdapter(labels: List<String>): ArrayAdapter<String> {
        val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        return adapter
    }

    /** Spinner position -> minimum published uptime in millis, or null for "any". */
    private fun uptimeThresholdFor(position: Int): Long? = when (position) {
        1 -> 86_400_000L // 1 day
        2 -> 604_800_000L // 7 days
        3 -> 2_592_000_000L // 30 days
        else -> null
    }

    /** Spinner position of the row matching [millis]; unknown values fall back to "any". */
    private fun uptimePositionFor(millis: Long?): Int = when (millis) {
        86_400_000L -> 1
        604_800_000L -> 2
        2_592_000_000L -> 3
        else -> 0
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}