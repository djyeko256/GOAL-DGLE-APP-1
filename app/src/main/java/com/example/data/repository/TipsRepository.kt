package com.example.data.repository

import android.util.Log
import com.example.data.ai.GoalEdgeAiService
import com.example.data.local.CustomAnalysisEntity
import com.example.data.local.DailyTipEntity
import com.example.data.local.GoalEdgeDao
import com.example.data.local.SlipPickEntity
import com.example.data.remote.EspnSoccerApi
import com.example.data.remote.FirestoreCustomAnalysis
import com.example.data.remote.FirestoreSlipPick
import com.example.data.remote.FirestoreSyncRepository
import com.example.data.remote.FirestoreTrackedTip
import com.example.data.remote.FixtureItem
import com.example.data.remote.SUPPORTED_LEAGUES
import com.example.data.remote.TOP_FLIGHT_LEAGUE_SLUGS
import com.example.data.remote.TheSportsDbApi
import com.example.data.remote.toCustomAnalysisEntity
import com.example.data.remote.toDailyTipEntity
import com.example.data.remote.toFixtureItem
import com.example.data.remote.toSlipPickEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID

private const val TAG = "TipsRepository"

enum class MarketPickType(val idSuffix: String, val tagLabel: String) {
    PRIMARY("", "Banker"),
    ONE_X_TWO("_1x2", "1X2"),
    OVERS("_overs", "Overs"),
    GOAL_GOAL("_gg", "Goal Goal"),
    CORRECT_SCORE("_cs", "FT Score")
}

sealed interface RefreshResult {
    data class Success(val count: Int, val fromCacheOnly: Boolean) : RefreshResult
    data class EmptyFixtures(val dateKey: String, val leagueSlug: String) : RefreshResult
    data class Error(val message: String, val hasCachedFallback: Boolean) : RefreshResult
}

class TipsRepository(
    private val api: EspnSoccerApi,
    private val aiService: GoalEdgeAiService,
    private val dao: GoalEdgeDao,
    private val firestoreSync: FirestoreSyncRepository,
    private val tsdbApi: TheSportsDbApi = TheSportsDbApi.create()
) {
    fun observeTipsForDate(dateKey: String): Flow<List<DailyTipEntity>> =
        dao.observeTipsByDate(dateKey)

    fun observeTipById(tipId: String): Flow<DailyTipEntity?> =
        dao.observeTipById(tipId)

    fun observeTrackedTips(): Flow<List<DailyTipEntity>> =
        dao.observeTrackedTips()

    fun observeSlipPicks(): Flow<List<SlipPickEntity>> =
        dao.observeSlipPicks()

    fun observeCustomAnalyses(): Flow<List<CustomAnalysisEntity>> =
        dao.observeCustomAnalyses()

    suspend fun syncTrackedTipsFromCloud(cloudTips: List<FirestoreTrackedTip>) {
        if (cloudTips.isEmpty()) return
        val merged = cloudTips.map { cloud ->
            val local = dao.getTipByIdOnce(cloud.id)
            cloud.toDailyTipEntity(existingLocal = local)
        }
        dao.upsertTips(merged)
    }

    suspend fun syncSlipPicksFromCloud(cloudPicks: List<FirestoreSlipPick>) {
        dao.replaceSlipPicks(cloudPicks.map { it.toSlipPickEntity() })
    }

    suspend fun syncCustomAnalysesFromCloud(cloudAnalyses: List<FirestoreCustomAnalysis>) {
        dao.replaceCustomAnalyses(cloudAnalyses.map { it.toCustomAnalysisEntity() })
    }

    suspend fun clearUserSessionLocalData() {
        dao.resetAllUserTipFlags()
        dao.clearSlip()
        dao.clearAllCustomAnalyses()
    }

    suspend fun refreshDailyTips(
        dateKey: String,
        leagueSlug: String,
        forceAiRegenerate: Boolean = false
    ): RefreshResult {
        val espnDate = dateKey.replace("-", "")
        val existingForDate = dao.getTipsByDateOnce(dateKey)
        val existingByMatchId = existingForDate.associateBy { it.matchId }

        return try {
            val fixtures = fetchFixtures(dateKey, espnDate, leagueSlug).take(15)
            if (fixtures.isEmpty()) {
                return RefreshResult.EmptyFixtures(dateKey, leagueSlug)
            }

            val updatedExisting = mutableListOf<DailyTipEntity>()
            val fixturesNeedingAi = mutableListOf<FixtureItem>()

            for (fixture in fixtures) {
                val cached = existingByMatchId[fixture.matchId]
                if (cached != null && !forceAiRegenerate) {
                    val settledOutcome = inferOutcomeIfFinished(
                        existingOutcome = cached.outcomeStatus,
                        pick = cached.recommendedPick,
                        statusState = fixture.statusState,
                        homeScoreStr = fixture.homeScore,
                        awayScoreStr = fixture.awayScore
                    )
                    val updated = cached.copy(
                        homeScore = fixture.homeScore,
                        awayScore = fixture.awayScore,
                        matchStatus = fixture.statusState,
                        statusDetail = fixture.statusDetail,
                        kickoffDisplay = fixture.kickoffDisplay,
                        homeLogoUrl = fixture.homeLogoUrl.ifBlank { cached.homeLogoUrl },
                        awayLogoUrl = fixture.awayLogoUrl.ifBlank { cached.awayLogoUrl },
                        outcomeStatus = settledOutcome
                    )
                    updatedExisting.add(updated)
                    if (updated.isBookmarked || updated.outcomeStatus != "PENDING") {
                        firestoreSync.upsertTrackedTip(updated)
                    }
                } else {
                    fixturesNeedingAi.add(fixture)
                }
            }

            if (updatedExisting.isNotEmpty()) {
                dao.upsertTips(updatedExisting)
            }

            if (fixturesNeedingAi.isEmpty()) {
                return RefreshResult.Success(updatedExisting.size, fromCacheOnly = true)
            }

            val aiResults = aiService.generateDailyTips(dateKey, fixturesNeedingAi)
            val aiByMatchId = aiResults.associateBy { it.matchId }

            val newEntities = fixturesNeedingAi.mapNotNull { fixture ->
                val ai = aiByMatchId[fixture.matchId] ?: return@mapNotNull null
                val previous = existingByMatchId[fixture.matchId]
                val tipId = "${dateKey}_${fixture.matchId}"
                val autoOutcome = inferOutcomeIfFinished(
                    existingOutcome = previous?.outcomeStatus ?: "PENDING",
                    pick = ai.recommendedPick,
                    statusState = fixture.statusState,
                    homeScoreStr = fixture.homeScore,
                    awayScoreStr = fixture.awayScore
                )
                DailyTipEntity(
                    id = tipId,
                    dateKey = dateKey,
                    matchId = fixture.matchId,
                    leagueSlug = fixture.leagueSlug,
                    leagueName = fixture.leagueName,
                    homeTeam = fixture.homeTeam,
                    awayTeam = fixture.awayTeam,
                    homeLogoUrl = fixture.homeLogoUrl,
                    awayLogoUrl = fixture.awayLogoUrl,
                    homeForm = fixture.homeForm,
                    awayForm = fixture.awayForm,
                    homeScore = fixture.homeScore,
                    awayScore = fixture.awayScore,
                    kickoffDisplay = fixture.kickoffDisplay,
                    kickoffIso = fixture.kickoffIso,
                    matchStatus = fixture.statusState,
                    statusDetail = fixture.statusDetail,
                    recommendedPick = ai.recommendedPick,
                    marketCategory = ai.marketCategory,
                    confidencePercent = ai.confidencePercent,
                    riskLevel = ai.riskLevel,
                    estimatedOdds = ai.estimatedOdds,
                    isBankerOfDay = ai.isBankerOfDay,
                    keyReason = ai.keyReason,
                    alternativeSafePick = ai.alternativeSafePick,
                    predictedScore = ai.predictedScore,
                    pick1X2 = ai.pick1X2,
                    odds1X2 = ai.odds1X2,
                    conf1X2 = ai.conf1X2,
                    pickOvers = ai.pickOvers,
                    oddsOvers = ai.oddsOvers,
                    confOvers = ai.confOvers,
                    pickGoalGoal = ai.pickGoalGoal,
                    oddsGoalGoal = ai.oddsGoalGoal,
                    confGoalGoal = ai.confGoalGoal,
                    oddsCorrectScore = ai.oddsCorrectScore,
                    confCorrectScore = ai.confCorrectScore,
                    altCorrectScores = ai.altCorrectScores,
                    isBookmarked = previous?.isBookmarked ?: false,
                    outcomeStatus = autoOutcome
                )
            }

            if (newEntities.isNotEmpty()) {
                dao.upsertTips(newEntities)
                newEntities
                    .filter { it.isBookmarked || it.outcomeStatus != "PENDING" }
                    .forEach { firestoreSync.upsertTrackedTip(it) }
            }

            RefreshResult.Success(
                count = updatedExisting.size + newEntities.size,
                fromCacheOnly = false
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to refresh daily tips for $dateKey ($leagueSlug)", e)
            RefreshResult.Error(
                message = e.localizedMessage ?: "Could not load daily tips. Please check your connection.",
                hasCachedFallback = existingForDate.isNotEmpty()
            )
        }
    }

    private suspend fun fetchFixtures(
        dateKey: String,
        espnDate: String,
        leagueSlug: String
    ): List<FixtureItem> {
        if (leagueSlug == "all") {
            val topFixtures = coroutineScope {
                TOP_FLIGHT_LEAGUE_SLUGS.map { slug ->
                    async {
                        fetchSingleLeagueFixtures(
                            dateKey = dateKey,
                            espnDate = espnDate,
                            leagueSlug = slug,
                            allowUpcomingFallback = false
                        )
                    }
                }.awaitAll().flatten()
            }
            if (topFixtures.isNotEmpty()) {
                return topFixtures.distinctBy { it.matchId }
            }
            val globalResponse = api.getScoreboard(league = "all", dates = espnDate)
            val globalLeagueName = globalResponse.leagues?.firstOrNull()?.name ?: "International Football"
            return globalResponse.events.orEmpty()
                .mapNotNull { it.toFixtureItem(leagueSlug = "all", fallbackLeagueName = globalLeagueName) }
        }

        if (leagueSlug.startsWith("country:")) {
            val country = leagueSlug.removePrefix("country:")
            val countryLeagues = SUPPORTED_LEAGUES.filter { it.country == country }
            val exactMatches = coroutineScope {
                countryLeagues.map { league ->
                    async {
                        fetchSingleLeagueFixtures(
                            dateKey = dateKey,
                            espnDate = espnDate,
                            leagueSlug = league.slug,
                            allowUpcomingFallback = false
                        )
                    }
                }.awaitAll().flatten().distinctBy { it.matchId }
            }
            if (exactMatches.isNotEmpty()) {
                return exactMatches
            }
            return coroutineScope {
                countryLeagues.filter { it.tsdbLeagueId != null }.map { league ->
                    async {
                        fetchSingleLeagueFixtures(
                            dateKey = dateKey,
                            espnDate = espnDate,
                            leagueSlug = league.slug,
                            allowUpcomingFallback = true
                        )
                    }
                }.awaitAll().flatten().distinctBy { it.matchId }
            }
        }

        return fetchSingleLeagueFixtures(
            dateKey = dateKey,
            espnDate = espnDate,
            leagueSlug = leagueSlug,
            allowUpcomingFallback = true
        )
    }

    private suspend fun fetchSingleLeagueFixtures(
        dateKey: String,
        espnDate: String,
        leagueSlug: String,
        allowUpcomingFallback: Boolean
    ): List<FixtureItem> {
        val leagueOption = SUPPORTED_LEAGUES.firstOrNull { it.slug == leagueSlug }
        val leagueLabel = leagueOption?.label ?: leagueSlug

        if (leagueOption?.tsdbLeagueId != null) {
            return try {
                val tsdbId = leagueOption.tsdbLeagueId
                val dayEvents = runCatching {
                    tsdbApi.getEventsByDay(
                        date = dateKey,
                        leagueName = leagueOption.tsdbLeagueName
                    ).events.orEmpty()
                }.getOrDefault(emptyList())
                val nextEvents = runCatching {
                    tsdbApi.getNextEvents(tsdbId).events.orEmpty()
                }.getOrDefault(emptyList())
                val pastEvents = runCatching {
                    tsdbApi.getPastEvents(tsdbId).events.orEmpty()
                }.getOrDefault(emptyList())

                val allCombined = (dayEvents + nextEvents + pastEvents)
                    .distinctBy { it.idEvent }
                val onDate = allCombined
                    .filter { it.dateEvent == dateKey }
                    .mapNotNull {
                        it.toFixtureItem(
                            leagueSlug = leagueSlug,
                            fallbackLeagueName = leagueLabel,
                            includeDateInDisplay = false
                        )
                    }
                if (onDate.isNotEmpty() || !allowUpcomingFallback) {
                    onDate
                } else {
                    val fallbackSource = nextEvents.ifEmpty { pastEvents.take(5) }
                    fallbackSource.take(5).mapNotNull {
                        it.toFixtureItem(
                            leagueSlug = leagueSlug,
                            fallbackLeagueName = leagueLabel,
                            includeDateInDisplay = true
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "TheSportsDB league $leagueSlug fetch failed", e)
                emptyList()
            }
        }

        return try {
            val response = api.getScoreboard(league = leagueSlug, dates = espnDate)
            val resolvedName = response.leagues?.firstOrNull()?.name ?: leagueLabel
            response.events.orEmpty()
                .mapNotNull { it.toFixtureItem(leagueSlug = leagueSlug, fallbackLeagueName = resolvedName) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "ESPN league $leagueSlug fetch failed", e)
            emptyList()
        }
    }

    suspend fun toggleBookmark(tipId: String, currentlyBookmarked: Boolean): Result<Unit> {
        val nextBookmarked = !currentlyBookmarked
        dao.setBookmarked(tipId, nextBookmarked)
        val updated = dao.getTipByIdOnce(tipId) ?: return Result.success(Unit)
        return if (updated.isBookmarked || updated.outcomeStatus != "PENDING") {
            firestoreSync.upsertTrackedTip(updated)
        } else {
            firestoreSync.deleteTrackedTip(tipId)
        }
    }

    suspend fun updateOutcome(tipId: String, outcome: String): Result<Unit> {
        dao.setOutcome(tipId, outcome)
        val updated = dao.getTipByIdOnce(tipId) ?: return Result.success(Unit)
        return if (updated.isBookmarked || updated.outcomeStatus != "PENDING") {
            firestoreSync.upsertTrackedTip(updated)
        } else {
            firestoreSync.deleteTrackedTip(tipId)
        }
    }

    suspend fun toggleSlipPick(
        tip: DailyTipEntity,
        marketType: MarketPickType,
        currentlyInSlip: Boolean
    ): Pair<String, Result<Unit>> {
        val slipId = "${tip.id}${marketType.idSuffix}"
        val (pickLabel, odds, conf) = when (marketType) {
            MarketPickType.PRIMARY -> Triple(tip.recommendedPick, tip.estimatedOdds, tip.confidencePercent)
            MarketPickType.ONE_X_TWO -> Triple(tip.pick1X2, tip.odds1X2, tip.conf1X2)
            MarketPickType.OVERS -> Triple(tip.pickOvers, tip.oddsOvers, tip.confOvers)
            MarketPickType.GOAL_GOAL -> Triple(tip.pickGoalGoal, tip.oddsGoalGoal, tip.confGoalGoal)
            MarketPickType.CORRECT_SCORE -> Triple("FT ${tip.predictedScore}", tip.oddsCorrectScore, tip.confCorrectScore)
        }
        val syncResult = if (currentlyInSlip) {
            dao.deleteSlipPick(slipId)
            firestoreSync.deleteSlipPick(slipId)
        } else {
            val pick = SlipPickEntity(
                tipId = slipId,
                matchTitle = "${tip.homeTeam} vs ${tip.awayTeam}",
                leagueName = tip.leagueName,
                pickLabel = pickLabel,
                marketTag = marketType.tagLabel,
                odds = odds,
                confidencePercent = conf,
                dateKey = tip.dateKey
            )
            dao.upsertSlipPick(pick)
            firestoreSync.setSlipPick(pick)
        }
        return pickLabel to syncResult
    }

    suspend fun addCustomAnalysisToSlip(
        analysis: CustomAnalysisEntity,
        marketType: MarketPickType
    ): Pair<String, Result<Unit>> {
        val baseId = analysis.remoteDocId.ifBlank { "custom_${analysis.id}" }
        val slipId = "${baseId}${marketType.idSuffix}"
        val (pickLabel, odds, conf) = when (marketType) {
            MarketPickType.PRIMARY -> Triple(analysis.safestPick, analysis.estimatedOdds, analysis.confidencePercent)
            MarketPickType.ONE_X_TWO -> Triple(analysis.pick1X2, analysis.odds1X2, analysis.conf1X2)
            MarketPickType.OVERS -> Triple(analysis.pickOvers, analysis.oddsOvers, analysis.confOvers)
            MarketPickType.GOAL_GOAL -> Triple(analysis.pickGoalGoal, analysis.oddsGoalGoal, analysis.confGoalGoal)
            MarketPickType.CORRECT_SCORE -> Triple("FT ${analysis.predictedScore}", analysis.oddsCorrectScore, analysis.confCorrectScore)
        }
        val pick = SlipPickEntity(
            tipId = slipId,
            matchTitle = "${analysis.homeTeam} vs ${analysis.awayTeam}",
            leagueName = analysis.leagueName.ifBlank { "Custom Analysis" },
            pickLabel = pickLabel,
            marketTag = marketType.tagLabel,
            odds = odds,
            confidencePercent = conf,
            dateKey = dateKeyOffset(0)
        )
        dao.upsertSlipPick(pick)
        val syncResult = firestoreSync.setSlipPick(pick)
        return pickLabel to syncResult
    }

    suspend fun removeSlipPick(tipId: String): Result<Unit> {
        dao.deleteSlipPick(tipId)
        return firestoreSync.deleteSlipPick(tipId)
    }

    suspend fun clearSlip(): Result<Unit> {
        dao.clearSlip()
        return firestoreSync.clearSlip()
    }

    suspend fun buildAutoBankerSlip(dateKey: String): Int {
        val tips = dao.getTipsByDateOnce(dateKey)
            .sortedWith(compareByDescending<DailyTipEntity> { it.isBankerOfDay }.thenByDescending { it.confidencePercent })
            .take(2)
        if (tips.isEmpty()) return 0
        val picks = tips.map { tip ->
            SlipPickEntity(
                tipId = tip.id,
                matchTitle = "${tip.homeTeam} vs ${tip.awayTeam}",
                leagueName = tip.leagueName,
                pickLabel = tip.recommendedPick,
                marketTag = tip.marketCategory,
                odds = tip.estimatedOdds,
                confidencePercent = tip.confidencePercent,
                dateKey = tip.dateKey
            )
        }
        dao.upsertSlipPicks(picks)
        picks.forEach { firestoreSync.setSlipPick(it) }
        return picks.size
    }

    suspend fun runCustomAnalysis(
        homeTeam: String,
        awayTeam: String,
        league: String,
        notes: String
    ): CustomAnalysisEntity {
        val result = aiService.analyzeCustomMatch(
            homeTeam = homeTeam.trim(),
            awayTeam = awayTeam.trim(),
            league = league.trim(),
            notes = notes.trim()
        )
        val docId = "ca_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
        val entity = CustomAnalysisEntity(
            homeTeam = homeTeam.trim(),
            awayTeam = awayTeam.trim(),
            leagueName = league.trim().ifBlank { "Football Match" },
            userNotes = notes.trim(),
            safestPick = result.safestPick,
            confidencePercent = result.confidencePercent,
            estimatedOdds = result.estimatedOdds,
            pick1X2 = result.pick1X2,
            odds1X2 = result.odds1X2,
            conf1X2 = result.conf1X2,
            pickOvers = result.pickOvers,
            oddsOvers = result.oddsOvers,
            confOvers = result.confOvers,
            pickGoalGoal = result.pickGoalGoal,
            oddsGoalGoal = result.oddsGoalGoal,
            confGoalGoal = result.confGoalGoal,
            predictedScore = result.predictedScore,
            oddsCorrectScore = result.oddsCorrectScore,
            confCorrectScore = result.confCorrectScore,
            altCorrectScores = result.altCorrectScores,
            tacticalSummary = result.tacticalSummary,
            riskFactors = result.riskFactors,
            remoteDocId = docId
        )
        val insertedId = dao.insertCustomAnalysis(entity)
        val saved = entity.copy(id = insertedId)
        firestoreSync.saveCustomAnalysis(saved, docId)
        return saved
    }

    suspend fun deleteCustomAnalysis(id: Long): Result<Unit> {
        val existing = dao.getCustomAnalysisByIdOnce(id)
        dao.deleteCustomAnalysis(id)
        val docId = existing?.remoteDocId.orEmpty()
        return if (docId.isNotBlank()) {
            firestoreSync.deleteCustomAnalysis(docId)
        } else {
            Result.success(Unit)
        }
    }

    suspend fun clearCachedDailyTips() {
        dao.clearCachedDailyTips()
    }

    suspend fun clearCustomAnalyses(): Result<Unit> {
        dao.clearAllCustomAnalyses()
        return firestoreSync.clearCustomAnalyses()
    }

    private fun inferOutcomeIfFinished(
        existingOutcome: String,
        pick: String,
        statusState: String,
        homeScoreStr: String,
        awayScoreStr: String
    ): String {
        if (existingOutcome != "PENDING") return existingOutcome
        if (statusState != "post") return "PENDING"
        val h = homeScoreStr.toIntOrNull() ?: return "PENDING"
        val a = awayScoreStr.toIntOrNull() ?: return "PENDING"
        val p = pick.lowercase(Locale.US)
        val total = h + a

        val scorePickMatch = FULL_TIME_SCORE_PICK_REGEX.matchEntire(p.trim())
        if (scorePickMatch != null) {
            val predH = scorePickMatch.groupValues[1].toIntOrNull()
            val predA = scorePickMatch.groupValues[2].toIntOrNull()
            if (predH != null && predA != null) {
                return if (predH == h && predA == a) "WON" else "LOST"
            }
        }

        return when {
            "1x" in p || "home or draw" in p -> if (h >= a) "WON" else "LOST"
            "x2" in p || "away or draw" in p -> if (a >= h) "WON" else "LOST"
            "12" in p -> if (h != a) "WON" else "LOST"
            "over 1.5" in p -> if (total >= 2) "WON" else "LOST"
            "over 2.5" in p -> if (total >= 3) "WON" else "LOST"
            "over 3.5" in p -> if (total >= 4) "WON" else "LOST"
            "under 2.5" in p -> if (total <= 2) "WON" else "LOST"
            "under 3.5" in p -> if (total <= 3) "WON" else "LOST"
            p.startsWith("gg") || "both score" in p || ("btts" in p && "yes" in p) -> if (h > 0 && a > 0) "WON" else "LOST"
            p.startsWith("ng") || "no goal" in p || ("btts" in p && "no" in p) -> if (h == 0 || a == 0) "WON" else "LOST"
            "home" in p || p == "1" || p.endsWith("(1)") -> if (h > a) "WON" else "LOST"
            "away" in p || p == "2" || p.endsWith("(2)") -> if (a > h) "WON" else "LOST"
            "draw" in p || p == "x" || p.endsWith("(x)") -> if (h == a) "WON" else "LOST"
            else -> "PENDING"
        }
    }

    private companion object {
        val FULL_TIME_SCORE_PICK_REGEX = Regex("""^(?:ft\s*|cs\s*)?(\d+)\s*[-:]\s*(\d+)$""")
    }
}

fun parseScorePair(scoreText: String): Pair<Int, Int>? {
    val match = Regex("""(\d+)\s*[-:]\s*(\d+)""").find(scoreText) ?: return null
    val home = match.groupValues[1].toIntOrNull() ?: return null
    val away = match.groupValues[2].toIntOrNull() ?: return null
    return home to away
}

fun isFullTimeCorrectScoreHit(
    predictedScore: String,
    homeScore: String,
    awayScore: String,
    matchStatus: String
): Boolean? {
    if (matchStatus != "post") return null
    val actualHome = homeScore.trim().toIntOrNull() ?: return null
    val actualAway = awayScore.trim().toIntOrNull() ?: return null
    val (predHome, predAway) = parseScorePair(predictedScore) ?: return null
    return predHome == actualHome && predAway == actualAway
}

fun dateKeyOffset(daysOffset: Int): String {
    val cal = Calendar.getInstance()
    cal.add(Calendar.DAY_OF_YEAR, daysOffset)
    val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    return sdf.format(cal.time)
}

fun formatReadableDate(dateKey: String): String {
    return try {
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val date = parser.parse(dateKey) ?: return dateKey
        SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(date)
    } catch (_: Exception) {
        dateKey
    }
}
