package com.example.data.remote

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

interface TheSportsDbApi {
    @GET("eventsnextleague.php")
    suspend fun getNextEvents(
        @Query("id") leagueId: String
    ): TsdbEventsResponse

    @GET("eventspastleague.php")
    suspend fun getPastEvents(
        @Query("id") leagueId: String
    ): TsdbEventsResponse

    @GET("eventsday.php")
    suspend fun getEventsByDay(
        @Query("d") date: String,
        @Query("s") sport: String = "Soccer",
        @Query("l") leagueName: String? = null
    ): TsdbEventsResponse

    companion object {
        private const val BASE_URL = "https://www.thesportsdb.com/api/v1/json/123/"

        fun create(): TheSportsDbApi {
            val logging = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
            }
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val response = chain.proceed(chain.request())
                    val rawBody = response.body?.string().orEmpty()
                    val safeJson = if (rawBody.isBlank()) """{"events":null}""" else rawBody
                    response.newBuilder()
                        .body(safeJson.toResponseBody("application/json".toMediaType()))
                        .build()
                }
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
                .create(TheSportsDbApi::class.java)
        }
    }
}

@JsonClass(generateAdapter = true)
data class TsdbEventsResponse(
    val events: List<TsdbEventDto>? = null
)

@JsonClass(generateAdapter = true)
data class TsdbEventDto(
    val idEvent: String? = null,
    val strEvent: String? = null,
    val strLeague: String? = null,
    val strHomeTeam: String? = null,
    val strAwayTeam: String? = null,
    val intHomeScore: String? = null,
    val intAwayScore: String? = null,
    val dateEvent: String? = null,
    val strTime: String? = null,
    val strTimestamp: String? = null,
    val strStatus: String? = null,
    val strHomeTeamBadge: String? = null,
    val strAwayTeamBadge: String? = null
)

fun TsdbEventDto.toFixtureItem(
    leagueSlug: String,
    fallbackLeagueName: String,
    includeDateInDisplay: Boolean = false
): FixtureItem? {
    val eventId = idEvent?.takeIf { it.isNotBlank() } ?: return null
    val homeName = strHomeTeam?.takeIf { it.isNotBlank() } ?: return null
    val awayName = strAwayTeam?.takeIf { it.isNotBlank() } ?: return null

    val rawStatus = strStatus.orEmpty().trim()
    val statusState = when (rawStatus.uppercase(Locale.US)) {
        "FT", "AET", "PEN", "MATCH FINISHED" -> "post"
        "1H", "2H", "HT", "ET", "LIVE", "IN PLAY" -> "in"
        else -> if (!intHomeScore.isNullOrBlank() && !intAwayScore.isNullOrBlank() && rawStatus != "NS") "post" else "pre"
    }

    val statusDetail = when {
        statusState == "post" -> rawStatus.ifBlank { "FT" }
        statusState == "in" -> rawStatus.ifBlank { "LIVE" }
        else -> "Scheduled"
    }

    val dateStr = dateEvent.orEmpty()
    val timeStr = strTime.orEmpty()
    val kickoffIso = strTimestamp?.takeIf { it.isNotBlank() }
        ?: if (dateStr.isNotBlank() && timeStr.isNotBlank()) "${dateStr}T${timeStr}Z" else dateStr

    val kickoffDisplay = formatTsdbKickoff(
        dateStr = dateStr,
        timeStr = timeStr,
        statusState = statusState,
        statusDetail = statusDetail,
        includeDate = includeDateInDisplay
    )

    return FixtureItem(
        matchId = "tsdb_$eventId",
        leagueSlug = leagueSlug,
        leagueName = strLeague?.takeIf { it.isNotBlank() } ?: fallbackLeagueName,
        homeTeam = homeName,
        awayTeam = awayName,
        homeLogoUrl = strHomeTeamBadge.orEmpty(),
        awayLogoUrl = strAwayTeamBadge.orEmpty(),
        homeForm = "",
        awayForm = "",
        homeScore = intHomeScore.orEmpty(),
        awayScore = intAwayScore.orEmpty(),
        kickoffIso = kickoffIso,
        kickoffDisplay = kickoffDisplay,
        statusState = statusState,
        statusDetail = statusDetail,
        marketLine = ""
    )
}

private fun formatTsdbKickoff(
    dateStr: String,
    timeStr: String,
    statusState: String,
    statusDetail: String,
    includeDate: Boolean
): String {
    if (statusState == "in" || statusState == "post") {
        return if (includeDate && dateStr.isNotBlank()) "$dateStr ($statusDetail)" else statusDetail
    }
    if (dateStr.isNotBlank() && timeStr.isNotBlank()) {
        val cleanTime = timeStr.take(8)
        try {
            val parser = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val parsed = parser.parse("$dateStr $cleanTime")
            if (parsed != null) {
                val pattern = if (includeDate) "MMM d, HH:mm" else "HH:mm"
                return SimpleDateFormat(pattern, Locale.getDefault()).format(parsed)
            }
        } catch (_: Exception) {
            // Fall through
        }
    }
    val shortTime = timeStr.take(5)
    return when {
        includeDate && dateStr.isNotBlank() && shortTime.isNotBlank() -> "$dateStr $shortTime"
        shortTime.isNotBlank() -> shortTime
        dateStr.isNotBlank() -> dateStr
        else -> statusDetail
    }
}
