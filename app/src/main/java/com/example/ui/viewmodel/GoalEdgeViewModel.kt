package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppThemeMode
import com.example.data.local.CustomAnalysisEntity
import com.example.data.local.DailyTipEntity
import com.example.data.local.PreferencesRepository
import com.example.data.local.SlipPickEntity
import com.example.data.local.UserPreferences
import com.example.data.remote.FirestoreSyncRepository
import com.example.data.remote.SUPPORTED_LEAGUES
import com.example.data.repository.MarketPickType
import com.example.data.repository.RefreshResult
import com.example.data.repository.TipsRepository
import com.example.data.repository.dateKeyOffset
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class MarketFocusFilter(val label: String) {
    ALL("All Markets"),
    ONE_X_TWO("1X2"),
    OVERS("Overs"),
    GOAL_GOAL("Goal Goal (GG)"),
    CORRECT_SCORE("Correct Score (FT)")
}

sealed interface RefreshUiState {
    data object Idle : RefreshUiState
    data object Loading : RefreshUiState
    data class EmptyFixtures(val dateKey: String, val leagueSlug: String) : RefreshUiState
    data class Error(val message: String) : RefreshUiState
}

sealed interface CustomAnalyzeUiState {
    data object Idle : CustomAnalyzeUiState
    data object Loading : CustomAnalyzeUiState
    data class Success(val result: CustomAnalysisEntity) : CustomAnalyzeUiState
    data class Error(val message: String) : CustomAnalyzeUiState
}

sealed interface CloudSyncUiState {
    data object Loading : CloudSyncUiState
    data class Synced(val trackedCount: Int, val slipCount: Int, val analysisCount: Int) : CloudSyncUiState
    data class Error(val message: String) : CloudSyncUiState
}

class GoalEdgeViewModel(
    private val repository: TipsRepository,
    private val prefsRepository: PreferencesRepository,
    private val firestoreSync: FirestoreSyncRepository,
    private val currentUserId: String
) : ViewModel() {

    private val _selectedDateOffset = MutableStateFlow(0)
    val selectedDateOffset: StateFlow<Int> = _selectedDateOffset.asStateFlow()

    private val _selectedLeague = MutableStateFlow("all")
    val selectedLeague: StateFlow<String> = _selectedLeague.asStateFlow()

    private val _selectedMarketFocus = MutableStateFlow(MarketFocusFilter.ALL)
    val selectedMarketFocus: StateFlow<MarketFocusFilter> = _selectedMarketFocus.asStateFlow()

    private val _bankerOnlyFilter = MutableStateFlow(false)
    val bankerOnlyFilter: StateFlow<Boolean> = _bankerOnlyFilter.asStateFlow()

    private val _refreshState = MutableStateFlow<RefreshUiState>(RefreshUiState.Idle)
    val refreshState: StateFlow<RefreshUiState> = _refreshState.asStateFlow()

    private val _customAnalyzeState = MutableStateFlow<CustomAnalyzeUiState>(CustomAnalyzeUiState.Idle)
    val customAnalyzeState: StateFlow<CustomAnalyzeUiState> = _customAnalyzeState.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    val userPreferences: StateFlow<UserPreferences> = prefsRepository.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserPreferences())

    val cloudSyncState: StateFlow<CloudSyncUiState> = combine(
        firestoreSync.observeTrackedTips(currentUserId)
            .onEach { repository.syncTrackedTipsFromCloud(it) },
        firestoreSync.observeSlipPicks(currentUserId)
            .onEach { repository.syncSlipPicksFromCloud(it) },
        firestoreSync.observeCustomAnalyses(currentUserId)
            .onEach { repository.syncCustomAnalysesFromCloud(it) }
    ) { tracked, slip, analyses ->
        CloudSyncUiState.Synced(
            trackedCount = tracked.size,
            slipCount = slip.size,
            analysisCount = analyses.size
        ) as CloudSyncUiState
    }.catch { error ->
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w(TAG, "Cloud sync stream error", rootError)
        emit(CloudSyncUiState.Error(rootError.localizedMessage ?: "Cloud sync unavailable"))
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CloudSyncUiState.Loading
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val dailyTips: StateFlow<List<DailyTipEntity>> = combine(
        _selectedDateOffset,
        _selectedLeague,
        _bankerOnlyFilter,
        _selectedMarketFocus,
        userPreferences
    ) { offset, league, bankerOnly, marketFocus, prefs ->
        FilterParams(dateKeyOffset(offset), league, bankerOnly, marketFocus, prefs.bankerThreshold)
    }.flatMapLatest { filter ->
        repository.observeTipsForDate(filter.dateKey).combine(MutableStateFlow(filter)) { tips, f ->
            val filtered = tips.filter { tip ->
                val matchesLeague = when {
                    f.leagueSlug == "all" -> true
                    f.leagueSlug.startsWith("country:") -> {
                        val country = f.leagueSlug.removePrefix("country:")
                        SUPPORTED_LEAGUES.any { it.country == country && it.slug == tip.leagueSlug }
                    }
                    else -> tip.leagueSlug == f.leagueSlug
                }
                val matchesBanker = !f.bankerOnly || when (f.marketFocus) {
                    MarketFocusFilter.ALL -> tip.isBankerOfDay || tip.confidencePercent >= f.bankerThreshold
                    MarketFocusFilter.ONE_X_TWO -> tip.conf1X2 >= f.bankerThreshold
                    MarketFocusFilter.OVERS -> tip.confOvers >= f.bankerThreshold
                    MarketFocusFilter.GOAL_GOAL -> tip.confGoalGoal >= (f.bankerThreshold - 5).coerceAtLeast(70)
                    MarketFocusFilter.CORRECT_SCORE -> tip.isBankerOfDay || tip.confCorrectScore >= 22
                }
                matchesLeague && matchesBanker
            }
            when (f.marketFocus) {
                MarketFocusFilter.ALL -> filtered
                MarketFocusFilter.ONE_X_TWO -> filtered.sortedByDescending { it.conf1X2 }
                MarketFocusFilter.OVERS -> filtered.sortedByDescending { it.confOvers }
                MarketFocusFilter.GOAL_GOAL -> filtered.sortedByDescending { it.confGoalGoal }
                MarketFocusFilter.CORRECT_SCORE -> filtered.sortedByDescending { it.confCorrectScore }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val slipPicks: StateFlow<List<SlipPickEntity>> = repository.observeSlipPicks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val trackedTips: StateFlow<List<DailyTipEntity>> = repository.observeTrackedTips()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val customAnalyses: StateFlow<List<CustomAnalysisEntity>> = repository.observeCustomAnalyses()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            val initialPrefs = prefsRepository.preferences.first()
            _selectedLeague.value = initialPrefs.defaultLeague
            _selectedMarketFocus.value = runCatching {
                MarketFocusFilter.valueOf(initialPrefs.defaultMarketFocus)
            }.getOrDefault(MarketFocusFilter.ALL)
            _bankerOnlyFilter.value = initialPrefs.bankerOnlyDefault
            refreshDailyTips(forceAiRegenerate = false)
        }
    }

    fun observeTipDetail(tipId: String): StateFlow<DailyTipEntity?> =
        repository.observeTipById(tipId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun selectDateOffset(offset: Int) {
        if (_selectedDateOffset.value != offset) {
            _selectedDateOffset.value = offset
            refreshDailyTips(forceAiRegenerate = false)
        }
    }

    fun selectLeague(leagueSlug: String) {
        if (_selectedLeague.value != leagueSlug) {
            _selectedLeague.value = leagueSlug
            refreshDailyTips(forceAiRegenerate = false)
        }
    }

    fun selectMarketFocus(focus: MarketFocusFilter) {
        _selectedMarketFocus.value = focus
    }

    fun toggleBankerOnlyFilter() {
        _bankerOnlyFilter.value = !_bankerOnlyFilter.value
    }

    fun refreshDailyTips(forceAiRegenerate: Boolean = false) {
        val dateKey = dateKeyOffset(_selectedDateOffset.value)
        val leagueSlug = _selectedLeague.value
        viewModelScope.launch {
            _refreshState.value = RefreshUiState.Loading
            when (val result = repository.refreshDailyTips(dateKey, leagueSlug, forceAiRegenerate)) {
                is RefreshResult.Success -> {
                    _refreshState.value = RefreshUiState.Idle
                }
                is RefreshResult.EmptyFixtures -> {
                    _refreshState.value = RefreshUiState.EmptyFixtures(
                        dateKey = result.dateKey,
                        leagueSlug = result.leagueSlug
                    )
                }
                is RefreshResult.Error -> {
                    _refreshState.value = RefreshUiState.Error(result.message)
                }
            }
        }
    }

    fun toggleBookmark(tip: DailyTipEntity) {
        viewModelScope.launch {
            val res = repository.toggleBookmark(tip.id, tip.isBookmarked)
            res.onFailure { err ->
                _snackbarMessage.value = "Saved locally; cloud sync error: ${err.localizedMessage ?: "retry later"}"
            }
        }
    }

    fun updateOutcome(tipId: String, outcome: String) {
        viewModelScope.launch {
            val res = repository.updateOutcome(tipId, outcome)
            res.onFailure { err ->
                _snackbarMessage.value = "Updated locally; cloud sync error: ${err.localizedMessage ?: "retry later"}"
            }
        }
    }

    fun toggleSlipPick(
        tip: DailyTipEntity,
        marketType: MarketPickType,
        currentlyInSlip: Boolean
    ) {
        viewModelScope.launch {
            val (pickLabel, syncRes) = repository.toggleSlipPick(tip, marketType, currentlyInSlip)
            _snackbarMessage.value = if (syncRes.isFailure) {
                "Updated slip locally; cloud sync pending"
            } else if (currentlyInSlip) {
                "Removed $pickLabel from slip"
            } else {
                "Added ${marketType.tagLabel}: $pickLabel to slip"
            }
        }
    }

    fun buildAutoBankerSlip() {
        val dateKey = dateKeyOffset(_selectedDateOffset.value)
        viewModelScope.launch {
            val added = repository.buildAutoBankerSlip(dateKey)
            _snackbarMessage.value = if (added > 0) {
                "Added top $added Banker picks to your slip"
            } else {
                "Load today's daily tips first to auto-build a Banker slip"
            }
        }
    }

    fun removeSlipPick(tipId: String) {
        viewModelScope.launch {
            repository.removeSlipPick(tipId)
        }
    }

    fun clearSlip() {
        viewModelScope.launch {
            val res = repository.clearSlip()
            _snackbarMessage.value = if (res.isSuccess) {
                "Bet slip cleared"
            } else {
                "Slip cleared locally; cloud sync pending"
            }
        }
    }

    fun updateStakeAmount(amount: Double) {
        viewModelScope.launch {
            prefsRepository.updateStakeAmount(amount)
        }
    }

    fun updateCurrencySymbol(symbol: String) {
        viewModelScope.launch {
            prefsRepository.updateCurrencySymbol(symbol)
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            prefsRepository.setThemeMode(mode)
        }
    }

    fun setDefaultLeague(leagueSlug: String) {
        viewModelScope.launch {
            prefsRepository.setDefaultLeague(leagueSlug)
            _selectedLeague.value = leagueSlug
            refreshDailyTips(forceAiRegenerate = false)
        }
    }

    fun setDefaultMarketFocus(focus: MarketFocusFilter) {
        viewModelScope.launch {
            prefsRepository.setDefaultMarketFocus(focus.name)
            _selectedMarketFocus.value = focus
        }
    }

    fun setBankerThreshold(threshold: Int) {
        viewModelScope.launch {
            prefsRepository.setBankerThreshold(threshold)
        }
    }

    fun setBankerOnlyDefault(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.setBankerOnlyDefault(enabled)
            _bankerOnlyFilter.value = enabled
        }
    }

    fun clearCachedDailyTips() {
        viewModelScope.launch {
            repository.clearCachedDailyTips()
            _snackbarMessage.value = "Cleared unbookmarked cached tips"
            refreshDailyTips(forceAiRegenerate = false)
        }
    }

    fun clearCustomAnalyses() {
        viewModelScope.launch {
            repository.clearCustomAnalyses()
            _snackbarMessage.value = "Cleared saved custom match breakdowns"
        }
    }

    fun runCustomAnalysis(
        homeTeam: String,
        awayTeam: String,
        league: String,
        notes: String
    ) {
        if (homeTeam.isBlank() || awayTeam.isBlank()) {
            _customAnalyzeState.value = CustomAnalyzeUiState.Error("Enter both Home and Away team names.")
            return
        }
        viewModelScope.launch {
            _customAnalyzeState.value = CustomAnalyzeUiState.Loading
            try {
                val saved = repository.runCustomAnalysis(homeTeam, awayTeam, league, notes)
                _customAnalyzeState.value = CustomAnalyzeUiState.Success(saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _customAnalyzeState.value = CustomAnalyzeUiState.Error(
                    e.localizedMessage ?: "Match analysis failed. Please try again."
                )
            }
        }
    }

    fun addCustomAnalysisToSlip(
        analysis: CustomAnalysisEntity,
        marketType: MarketPickType = MarketPickType.PRIMARY
    ) {
        viewModelScope.launch {
            val (label, _) = repository.addCustomAnalysisToSlip(analysis, marketType)
            _snackbarMessage.value = "Added ${marketType.tagLabel}: $label to your slip"
        }
    }

    fun deleteCustomAnalysis(id: Long) {
        viewModelScope.launch {
            repository.deleteCustomAnalysis(id)
        }
    }

    suspend fun clearLocalSessionDataOnSignOut() {
        repository.clearUserSessionLocalData()
    }

    fun showMessage(message: String) {
        _snackbarMessage.value = message
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    private data class FilterParams(
        val dateKey: String,
        val leagueSlug: String,
        val bankerOnly: Boolean,
        val marketFocus: MarketFocusFilter,
        val bankerThreshold: Int
    )

    private companion object {
        const val TAG = "GoalEdgeVM"
    }
}
