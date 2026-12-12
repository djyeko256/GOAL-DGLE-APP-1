package com.example.data.remote

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

interface EspnSoccerApi {
    @GET("apis/site/v2/sports/soccer/{league}/scoreboard")
    suspend fun getScoreboard(
        @Path("league") league: String,
        @Query("dates") dates: String
    ): EspnScoreboardResponse

    companion object {
        private const val BASE_URL = "https://site.api.espn.com/"

        fun create(): EspnSoccerApi {
            val logging = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
            }
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .addInterceptor(logging)
                .build()

            val moshi = Moshi.Builder()
                .addLast(KotlinJsonAdapterFactory())
                .build()

            return Retrofit.Builder()
                .baseUrl(BASE_URL)
                .client(client)
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
                .create(EspnSoccerApi::class.java)
        }
    }
}

@JsonClass(generateAdapter = true)
data class EspnScoreboardResponse(
    val leagues: List<EspnLeagueDto>? = null,
    val events: List<EspnEventDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnLeagueDto(
    val id: String? = null,
    val name: String? = null,
    val abbreviation: String? = null,
    val slug: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnEventDto(
    val id: String? = null,
    val date: String? = null,
    val name: String? = null,
    val shortName: String? = null,
    val season: EspnSeasonDto? = null,
    val competitions: List<EspnCompetitionDto>? = null,
    val status: EspnStatusDto? = null
)

@JsonClass(generateAdapter = true)
data class EspnSeasonDto(
    val slug: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnCompetitionDto(
    val id: String? = null,
    val competitors: List<EspnCompetitorDto>? = null,
    val odds: List<EspnOddsDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnCompetitorDto(
    val homeAway: String? = null,
    val score: String? = null,
    val form: String? = null,
    val team: EspnTeamDto? = null,
    val records: List<EspnRecordDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnTeamDto(
    val id: String? = null,
    val displayName: String? = null,
    val shortDisplayName: String? = null,
    val abbreviation: String? = null,
    val logo: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnRecordDto(
    val summary: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnOddsDto(
    val details: String? = null,
    val overUnder: Double? = null
)

@JsonClass(generateAdapter = true)
data class EspnStatusDto(
    val type: EspnStatusTypeDto? = null
)

@JsonClass(generateAdapter = true)
data class EspnStatusTypeDto(
    val state: String? = null,
    val shortDetail: String? = null
)

data class LeagueOption(
    val slug: String,
    val label: String,
    val country: String,
    val tsdbLeagueId: String? = null,
    val tsdbLeagueName: String? = null
)

val SUPPORTED_COUNTRIES = listOf(
    "All",
    "England",
    "Italy",
    "Spain",
    "Denmark",
    "Hong Kong",
    "Norway",
    "Netherlands",
    "Turkey",
    "Switzerland",
    "Sweden"
)

val SUPPORTED_LEAGUES = listOf(
    LeagueOption("all", "All Leagues", "All"),
    // England
    LeagueOption("eng.1", "Premier League", "England"),
    LeagueOption("eng.2", "Championship", "England"),
    LeagueOption("eng.3", "League One", "England"),
    LeagueOption("eng.4", "League Two", "England"),
    LeagueOption("eng.5", "National League", "England"),
    LeagueOption("eng.fa", "FA Cup", "England"),
    LeagueOption("eng.league_cup", "Carabao Cup", "England"),
    LeagueOption("eng.trophy", "EFL Trophy", "England"),
    // Italy
    LeagueOption("ita.1", "Serie A", "Italy"),
    LeagueOption("ita.2", "Serie B", "Italy"),
    LeagueOption("ita.coppa_italia", "Coppa Italia", "Italy"),
    LeagueOption("ita.super_cup", "Supercoppa Italiana", "Italy"),
    // Spain
    LeagueOption("esp.1", "LaLiga", "Spain"),
    LeagueOption("esp.2", "LaLiga 2", "Spain"),
    LeagueOption("esp.copa_del_rey", "Copa del Rey", "Spain"),
    LeagueOption("esp.super_cup", "Supercopa de España", "Spain"),
    // Denmark
    LeagueOption("den.1", "Superliga", "Denmark"),
    LeagueOption("den.2", "1. Division", "Denmark"),
    // Hong Kong
    LeagueOption("tsdb.4825", "HK Premier League", "Hong Kong", tsdbLeagueId = "4825", tsdbLeagueName = "Hong-Kong Premier League"),
    LeagueOption("tsdb.5997", "HK First Division", "Hong Kong", tsdbLeagueId = "5997", tsdbLeagueName = "Hong Kong First Division"),
    LeagueOption("tsdb.5948", "HK FA Cup", "Hong Kong", tsdbLeagueId = "5948", tsdbLeagueName = "Hong Kong FA Cup"),
    LeagueOption("tsdb.5947", "HK Senior Shield", "Hong Kong", tsdbLeagueId = "5947", tsdbLeagueName = "Hong Kong Senior Shield"),
    // Norway
    LeagueOption("nor.1", "Eliteserien", "Norway"),
    LeagueOption("nor.2", "1. Division", "Norway"),
    // Netherlands
    LeagueOption("ned.1", "Eredivisie", "Netherlands"),
    LeagueOption("ned.2", "Keuken Kampioen Divisie", "Netherlands"),
    LeagueOption("ned.cup", "KNVB Beker", "Netherlands"),
    // Turkey
    LeagueOption("tur.1", "Süper Lig", "Turkey"),
    LeagueOption("tur.2", "1. Lig", "Turkey"),
    // Switzerland
    LeagueOption("sui.1", "Super League", "Switzerland"),
    LeagueOption("sui.2", "Challenge League", "Switzerland"),
    // Sweden
    LeagueOption("swe.1", "Allsvenskan", "Sweden"),
    LeagueOption("swe.2", "Superettan", "Sweden")
)

val TOP_FLIGHT_LEAGUE_SLUGS = listOf(
    "eng.1",
    "ita.1",
    "esp.1",
    "den.1",
    "tsdb.4825",
    "nor.1",
    "ned.1",
    "tur.1",
    "sui.1",
    "swe.1"
)

fun countryForLeagueSlug(slug: String): String {
    if (slug == "all") return "All"
    if (slug.startsWith("country:")) return slug.removePrefix("country:")
    return SUPPORTED_LEAGUES.firstOrNull { it.slug == slug }?.country ?: "All"
}

fun leagueLabelForSlug(slug: String): String {
    if (slug == "all") return "All Leagues"
    if (slug.startsWith("country:")) return "All ${slug.removePrefix("country:")}"
    return SUPPORTED_LEAGUES.firstOrNull { it.slug == slug }?.let { "${it.country}: ${it.label}" } ?: slug
}

data class FixtureItem(
    val matchId: String,
    val leagueSlug: String,
    val leagueName: String,
    val homeTeam: String,
    val awayTeam: String,
    val homeLogoUrl: String,
    val awayLogoUrl: String,
    val homeForm: String,
    val awayForm: String,
    val homeScore: String,
    val awayScore: String,
    val kickoffIso: String,
    val kickoffDisplay: String,
    val statusState: String,
    val statusDetail: String,
    val marketLine: String
)

fun EspnEventDto.toFixtureItem(leagueSlug: String, fallbackLeagueName: String): FixtureItem? {
    val eventId = id ?: return null
    val competition = competitions?.firstOrNull() ?: return null
    val competitors = competition.competitors ?: return null
    val home = competitors.firstOrNull { it.homeAway.equals("home", ignoreCase = true) }
        ?: competitors.getOrNull(0)
        ?: return null
    val away = competitors.firstOrNull { it.homeAway.equals("away", ignoreCase = true) }
        ?: competitors.getOrNull(1)
        ?: return null

    val homeName = home.team?.shortDisplayName ?: home.team?.displayName ?: return null
    val awayName = away.team?.shortDisplayName ?: away.team?.displayName ?: return null

    val statusState = status?.type?.state ?: "pre"
    val statusDetail = status?.type?.shortDetail ?: "Scheduled"
    val kickoffIso = date.orEmpty()
    val kickoffDisplay = formatKickoffTime(kickoffIso, statusState, statusDetail)

    val homeForm = home.form?.takeIf { it.isNotBlank() }
        ?: home.records?.firstOrNull()?.summary
        ?: ""
    val awayForm = away.form?.takeIf { it.isNotBlank() }
        ?: away.records?.firstOrNull()?.summary
        ?: ""

    val firstOdd = competition.odds?.firstOrNull()
    val marketLine = buildString {
        if (!firstOdd?.details.isNullOrBlank()) append(firstOdd?.details)
        if (firstOdd?.overUnder != null) {
            if (isNotEmpty()) append(" • ")
            append("O/U ${firstOdd.overUnder}")
        }
    }

    return FixtureItem(
        matchId = eventId,
        leagueSlug = leagueSlug,
        leagueName = fallbackLeagueName,
        homeTeam = homeName,
        awayTeam = awayName,
        homeLogoUrl = home.team?.logo.orEmpty(),
        awayLogoUrl = away.team?.logo.orEmpty(),
        homeForm = homeForm,
        awayForm = awayForm,
        homeScore = home.score.orEmpty(),
        awayScore = away.score.orEmpty(),
        kickoffIso = kickoffIso,
        kickoffDisplay = kickoffDisplay,
        statusState = statusState,
        statusDetail = statusDetail,
        marketLine = marketLine
    )
}

private fun formatKickoffTime(iso: String, state: String, statusDetail: String): String {
    if (state == "in" || state == "post") return statusDetail
    if (iso.isBlank()) return statusDetail
    val patterns = listOf("yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'")
    for (pattern in patterns) {
        try {
            val parser = SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val parsed = parser.parse(iso)
            if (parsed != null) {
                val formatter = SimpleDateFormat("HH:mm", Locale.getDefault())
                return formatter.format(parsed)
            }
        } catch (_: Exception) {
            // Try next pattern
        }
    }
    return statusDetail
}
