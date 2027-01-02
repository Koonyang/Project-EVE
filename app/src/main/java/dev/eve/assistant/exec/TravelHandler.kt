package dev.eve.assistant.exec

import dev.eve.assistant.ride.Rides
import dev.eve.assistant.travel.DepartureAlerts
import eve.core.Action
import eve.core.searchUrl
import eve.core.travel.NearbyResult
import eve.core.travel.nearbyQuery

/** 길찾기·내릴 곳에서 깨우기·출발 알림·주변 찾기. */
class TravelHandler(private val launcher: Launcher, private val departures: () -> DepartureAlerts, private val rides: () -> Rides) {
    suspend fun run(action: Action.Travel): String = when (action) {
        is Action.NearbyPlace -> nearby(action.query)
        is Action.RideWake, Action.RideStop, Action.RideLeft -> rides().run(action)
        is Action.TravelTime, is Action.DepartureAlert, is Action.DepartureCancel -> departures().run(action)
    }

    /** 직접 찾고, 안 되면 네이버지도에서 그 검색어를 연다. */
    private suspend fun nearby(query: String): String =
        when (val r = departures().nearby(query)) {
            is NearbyResult.Found -> r.text
            is NearbyResult.Missed -> {
                val word = nearbyQuery(query)
                val opened = searchUrl("네이버지도", word)?.let { launcher.view(it) == null } ?: false
                r.reason + if (opened) ". 대신 네이버지도에서 '$word' 검색을 열었어" else ""
            }
        }
}
