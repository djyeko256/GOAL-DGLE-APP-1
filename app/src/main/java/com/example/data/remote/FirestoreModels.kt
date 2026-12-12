package com.example.data.remote

import androidx.annotation.Keep
import com.example.data.local.CustomAnalysisEntity
import com.example.data.local.DailyTipEntity
import com.example.data.local.SlipPickEntity
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class FirestoreTrackedTip(
    @DocumentId val id: String = "",
    val userId: String = "",
    val dateKey: String = "",
    val matchId: String = "",
    val leagueSlug: String = "",
    val leagueName: String = "",
    val homeTeam: String = "",
    val awayTeam: String = "",
    val kickoffDisplay: String = "",
    val recommendedPick: String = "",
    val marketCategory: String = "",
    val confidencePercent: Long = 0L,
    val riskLevel: String = "Medium",
    val estimatedOdds: Double = 1.0,
    val bankerPick: Boolean = false,
    val keyReason: String = "",
    val alternativeSafePick: String = "",
    val predictedScore: String = "",
    val pick1X2: String = "",
    val odds1X2: Double = 1.0,
    val conf1X2: Long = 0L,
    val pickOvers: String = "",
    val oddsOvers: Double = 1.0,
    val confOvers: Long = 0L,
    val pickGoalGoal: String = "",
    val oddsGoalGoal: Double = 1.0,
    val confGoalGoal: Long = 0L,
    val oddsCorrectScore: Double = 7.50,
    val confCorrectScore: Long = 22L,
    val altCorrectScores: String = "",
    val bookmarked: Boolean = true,
    val outcomeStatus: String = "PENDING",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FirestoreSlipPick(
    @DocumentId val id: String = "",
    val userId: String = "",
    val matchTitle: String = "",
    val leagueName: String = "",
    val pickLabel: String = "",
    val marketTag: String = "",
    val odds: Double = 1.0,
    val confidencePercent: Long = 0L,
    val dateKey: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FirestoreCustomAnalysis(
    @DocumentId val id: String = "",
    val userId: String = "",
    val homeTeam: String = "",
    val awayTeam: String = "",
    val leagueName: String = "",
    val userNotes: String = "",
    val safestPick: String = "",
    val confidencePercent: Long = 0L,
    val estimatedOdds: Double = 1.0,
    val pick1X2: String = "",
    val odds1X2: Double = 1.0,
    val conf1X2: Long = 0L,
    val pickOvers: String = "",
    val oddsOvers: Double = 1.0,
    val confOvers: Long = 0L,
    val pickGoalGoal: String = "",
    val oddsGoalGoal: Double = 1.0,
    val confGoalGoal: Long = 0L,
    val predictedScore: String = "",
    val oddsCorrectScore: Double = 7.50,
    val confCorrectScore: Long = 22L,
    val altCorrectScores: String = "",
    val tacticalSummary: String = "",
    val riskFactors: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

internal fun sanitizeFirestoreDocId(raw: String): String {
    val cleaned = raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(128)
    return cleaned.ifBlank { "doc_${System.currentTimeMillis()}" }
}

private fun normalizeRiskLevel(raw: String): String = when {
    raw.equals("Low", ignoreCase = true) -> "Low"
    raw.equals("High", ignoreCase = true) -> "High"
    else -> "Medium"
}

private fun normalizeOutcome(raw: String): String = when {
    raw.equals("WON", ignoreCase = true) -> "WON"
    raw.equals("LOST", ignoreCase = true) -> "LOST"
    else -> "PENDING"
}

private fun clampOdds(value: Double): Double = value.coerceIn(1.0, 1000.0)
private fun clampConf(value: Int): Long = value.coerceIn(0, 100).toLong()

fun DailyTipEntity.toFirestoreCreateMap(userId: String): Map<String, Any> = mapOf(
    "userId" to userId,
    "dateKey" to dateKey.ifBlank { "2026-01-01" }.take(20),
    "matchId" to matchId.ifBlank { id }.take(128),
    "leagueSlug" to leagueSlug.ifBlank { "all" }.take(64),
    "leagueName" to leagueName.ifBlank { "Football" }.take(120),
    "homeTeam" to homeTeam.ifBlank { "Home" }.take(120),
    "awayTeam" to awayTeam.ifBlank { "Away" }.take(120),
    "kickoffDisplay" to kickoffDisplay.take(64),
    "recommendedPick" to recommendedPick.ifBlank { "1X" }.take(120),
    "marketCategory" to marketCategory.ifBlank { "1X2" }.take(64),
    "confidencePercent" to clampConf(confidencePercent),
    "riskLevel" to normalizeRiskLevel(riskLevel),
    "estimatedOdds" to clampOdds(estimatedOdds),
    "bankerPick" to isBankerOfDay,
    "keyReason" to keyReason.take(500),
    "alternativeSafePick" to alternativeSafePick.take(120),
    "predictedScore" to predictedScore.take(32),
    "pick1X2" to pick1X2.take(120),
    "odds1X2" to clampOdds(odds1X2),
    "conf1X2" to clampConf(conf1X2),
    "pickOvers" to pickOvers.take(120),
    "oddsOvers" to clampOdds(oddsOvers),
    "confOvers" to clampConf(confOvers),
    "pickGoalGoal" to pickGoalGoal.take(120),
    "oddsGoalGoal" to clampOdds(oddsGoalGoal),
    "confGoalGoal" to clampConf(confGoalGoal),
    "oddsCorrectScore" to clampOdds(oddsCorrectScore),
    "confCorrectScore" to clampConf(confCorrectScore),
    "altCorrectScores" to altCorrectScores.take(160),
    "bookmarked" to isBookmarked,
    "outcomeStatus" to normalizeOutcome(outcomeStatus),
    "createdAt" to FieldValue.serverTimestamp(),
    "updatedAt" to FieldValue.serverTimestamp()
)

fun DailyTipEntity.toFirestoreUpdateMap(): Map<String, Any> = mapOf(
    "kickoffDisplay" to kickoffDisplay.take(64),
    "recommendedPick" to recommendedPick.ifBlank { "1X" }.take(120),
    "marketCategory" to marketCategory.ifBlank { "1X2" }.take(64),
    "confidencePercent" to clampConf(confidencePercent),
    "riskLevel" to normalizeRiskLevel(riskLevel),
    "estimatedOdds" to clampOdds(estimatedOdds),
    "bankerPick" to isBankerOfDay,
    "keyReason" to keyReason.take(500),
    "alternativeSafePick" to alternativeSafePick.take(120),
    "predictedScore" to predictedScore.take(32),
    "pick1X2" to pick1X2.take(120),
    "odds1X2" to clampOdds(odds1X2),
    "conf1X2" to clampConf(conf1X2),
    "pickOvers" to pickOvers.take(120),
    "oddsOvers" to clampOdds(oddsOvers),
    "confOvers" to clampConf(confOvers),
    "pickGoalGoal" to pickGoalGoal.take(120),
    "oddsGoalGoal" to clampOdds(oddsGoalGoal),
    "confGoalGoal" to clampConf(confGoalGoal),
    "oddsCorrectScore" to clampOdds(oddsCorrectScore),
    "confCorrectScore" to clampConf(confCorrectScore),
    "altCorrectScores" to altCorrectScores.take(160),
    "bookmarked" to isBookmarked,
    "outcomeStatus" to normalizeOutcome(outcomeStatus),
    "updatedAt" to FieldValue.serverTimestamp()
)

fun FirestoreTrackedTip.toDailyTipEntity(existingLocal: DailyTipEntity? = null): DailyTipEntity {
    val ts = (updatedAt ?: createdAt)?.toDate()?.time ?: System.currentTimeMillis()
    return DailyTipEntity(
        id = id.ifBlank { "${dateKey}_$matchId" },
        dateKey = dateKey,
        matchId = matchId,
        leagueSlug = leagueSlug,
        leagueName = leagueName,
        homeTeam = homeTeam,
        awayTeam = awayTeam,
        homeLogoUrl = existingLocal?.homeLogoUrl.orEmpty(),
        awayLogoUrl = existingLocal?.awayLogoUrl.orEmpty(),
        homeForm = existingLocal?.homeForm.orEmpty(),
        awayForm = existingLocal?.awayForm.orEmpty(),
        homeScore = existingLocal?.homeScore.orEmpty(),
        awayScore = existingLocal?.awayScore.orEmpty(),
        kickoffDisplay = kickoffDisplay,
        kickoffIso = existingLocal?.kickoffIso.orEmpty(),
        matchStatus = existingLocal?.matchStatus ?: "pre",
        statusDetail = existingLocal?.statusDetail.orEmpty(),
        recommendedPick = recommendedPick,
        marketCategory = marketCategory,
        confidencePercent = confidencePercent.toInt(),
        riskLevel = riskLevel,
        estimatedOdds = estimatedOdds,
        isBankerOfDay = bankerPick,
        keyReason = keyReason,
        alternativeSafePick = alternativeSafePick,
        predictedScore = predictedScore,
        pick1X2 = pick1X2,
        odds1X2 = odds1X2,
        conf1X2 = conf1X2.toInt(),
        pickOvers = pickOvers,
        oddsOvers = oddsOvers,
        confOvers = confOvers.toInt(),
        pickGoalGoal = pickGoalGoal,
        oddsGoalGoal = oddsGoalGoal,
        confGoalGoal = confGoalGoal.toInt(),
        oddsCorrectScore = oddsCorrectScore.takeIf { it >= 1.0 } ?: 7.50,
        confCorrectScore = confCorrectScore.toInt().takeIf { it > 0 } ?: 22,
        altCorrectScores = altCorrectScores,
        isBookmarked = bookmarked,
        outcomeStatus = outcomeStatus,
        generatedAt = ts
    )
}

fun SlipPickEntity.toFirestoreCreateMap(userId: String): Map<String, Any> = mapOf(
    "userId" to userId,
    "matchTitle" to matchTitle.ifBlank { "Match" }.take(250),
    "leagueName" to leagueName.ifBlank { "Football" }.take(120),
    "pickLabel" to pickLabel.ifBlank { "1X" }.take(120),
    "marketTag" to marketTag.ifBlank { "1X2" }.take(64),
    "odds" to clampOdds(odds),
    "confidencePercent" to clampConf(confidencePercent),
    "dateKey" to dateKey.ifBlank { "2026-01-01" }.take(20),
    "createdAt" to FieldValue.serverTimestamp(),
    "updatedAt" to FieldValue.serverTimestamp()
)

fun SlipPickEntity.toFirestoreUpdateMap(): Map<String, Any> = mapOf(
    "matchTitle" to matchTitle.ifBlank { "Match" }.take(250),
    "leagueName" to leagueName.ifBlank { "Football" }.take(120),
    "pickLabel" to pickLabel.ifBlank { "1X" }.take(120),
    "marketTag" to marketTag.ifBlank { "1X2" }.take(64),
    "odds" to clampOdds(odds),
    "confidencePercent" to clampConf(confidencePercent),
    "dateKey" to dateKey.ifBlank { "2026-01-01" }.take(20),
    "updatedAt" to FieldValue.serverTimestamp()
)

fun FirestoreSlipPick.toSlipPickEntity(): SlipPickEntity = SlipPickEntity(
    tipId = id,
    matchTitle = matchTitle,
    leagueName = leagueName,
    pickLabel = pickLabel,
    marketTag = marketTag,
    odds = odds,
    confidencePercent = confidencePercent.toInt(),
    dateKey = dateKey,
    addedAt = (createdAt ?: updatedAt)?.toDate()?.time ?: System.currentTimeMillis()
)

fun CustomAnalysisEntity.toFirestoreCreateMap(userId: String): Map<String, Any> = mapOf(
    "userId" to userId,
    "homeTeam" to homeTeam.ifBlank { "Home" }.take(120),
    "awayTeam" to awayTeam.ifBlank { "Away" }.take(120),
    "leagueName" to leagueName.ifBlank { "Football Match" }.take(120),
    "userNotes" to userNotes.take(1000),
    "safestPick" to safestPick.ifBlank { "1X" }.take(120),
    "confidencePercent" to clampConf(confidencePercent),
    "estimatedOdds" to clampOdds(estimatedOdds),
    "pick1X2" to pick1X2.take(120),
    "odds1X2" to clampOdds(odds1X2),
    "conf1X2" to clampConf(conf1X2),
    "pickOvers" to pickOvers.take(120),
    "oddsOvers" to clampOdds(oddsOvers),
    "confOvers" to clampConf(confOvers),
    "pickGoalGoal" to pickGoalGoal.take(120),
    "oddsGoalGoal" to clampOdds(oddsGoalGoal),
    "confGoalGoal" to clampConf(confGoalGoal),
    "predictedScore" to predictedScore.take(32),
    "oddsCorrectScore" to clampOdds(oddsCorrectScore),
    "confCorrectScore" to clampConf(confCorrectScore),
    "altCorrectScores" to altCorrectScores.take(160),
    "tacticalSummary" to tacticalSummary.take(2000),
    "riskFactors" to riskFactors.take(1000),
    "createdAt" to FieldValue.serverTimestamp(),
    "updatedAt" to FieldValue.serverTimestamp()
)

fun FirestoreCustomAnalysis.toCustomAnalysisEntity(existingId: Long = 0L): CustomAnalysisEntity =
    CustomAnalysisEntity(
        id = existingId,
        remoteDocId = id,
        homeTeam = homeTeam,
        awayTeam = awayTeam,
        leagueName = leagueName,
        userNotes = userNotes,
        safestPick = safestPick,
        confidencePercent = confidencePercent.toInt(),
        estimatedOdds = estimatedOdds,
        pick1X2 = pick1X2,
        odds1X2 = odds1X2,
        conf1X2 = conf1X2.toInt(),
        pickOvers = pickOvers,
        oddsOvers = oddsOvers,
        confOvers = confOvers.toInt(),
        pickGoalGoal = pickGoalGoal,
        oddsGoalGoal = oddsGoalGoal,
        confGoalGoal = confGoalGoal.toInt(),
        predictedScore = predictedScore,
        oddsCorrectScore = oddsCorrectScore.takeIf { it >= 1.0 } ?: 7.50,
        confCorrectScore = confCorrectScore.toInt().takeIf { it > 0 } ?: 22,
        altCorrectScores = altCorrectScores,
        tacticalSummary = tacticalSummary,
        riskFactors = riskFactors,
        createdAt = (createdAt ?: updatedAt)?.toDate()?.time ?: System.currentTimeMillis()
    )
