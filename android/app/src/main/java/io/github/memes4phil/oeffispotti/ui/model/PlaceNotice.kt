package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.R
import io.github.memes4phil.oeffispotti.departures.place.Refusal
import io.github.memes4phil.oeffispotti.departures.place.Where

/** What the button of a [PlaceNotice] does. */
enum class PlaceAction {
    /** Android's permission dialog. */
    ASK,
    APP_SETTINGS,
    LOCATION_SETTINGS,
    SEARCH,
}

/** Why no stations near the user are listed, and what helps. */
data class PlaceNotice(val title: UiText, val text: UiText?, val button: UiText? = null, val action: PlaceAction? = null) {
    companion object {
        /**
         * @param where null before the first look
         * @param refusal how the last question of this run ended
         * @param explain whether Android wants the question explained, which means that it was refused before
         * @param nearby how many stations are within reach; null while the station list is being loaded
         */
        fun of(where: Where?, refusal: Refusal, explain: Boolean, nearby: Int?): PlaceNotice? = when (where) {
            null -> searching(long = false)
            Where.NoAccess -> when {
                refusal == Refusal.FOR_GOOD -> notice(R.string.place_blocked_title, R.string.place_blocked_text, R.string.place_app_settings, PlaceAction.APP_SETTINGS)
                refusal == Refusal.ONCE || explain -> notice(R.string.place_denied_title, R.string.place_denied_text, R.string.place_denied_button, PlaceAction.ASK)
                else -> notice(R.string.place_ask_title, R.string.place_ask_text, R.string.place_ask_button, PlaceAction.ASK)
            }
            Where.Approximate -> when (refusal) {
                Refusal.FOR_GOOD -> notice(R.string.place_rough_title, R.string.place_rough_text, R.string.place_app_settings, PlaceAction.APP_SETTINGS)
                else -> notice(R.string.place_rough_title, R.string.place_rough_text, R.string.place_rough_button, PlaceAction.ASK)
            }
            Where.SwitchedOff -> notice(R.string.place_off_title, R.string.place_off_text, R.string.place_off_button, PlaceAction.LOCATION_SETTINGS)
            is Where.Searching -> searching(where.long)
            is Where.Known -> when (nearby) {
                null -> PlaceNotice(UiText.res(R.string.place_loading_title), null)
                0 -> notice(R.string.place_nothing_title, R.string.place_nothing_text, R.string.dep_search, PlaceAction.SEARCH)
                else -> null
            }
        }

        private fun searching(long: Boolean) =
            PlaceNotice(UiText.res(R.string.place_searching_title), if (long) UiText.res(R.string.place_searching_text) else null)

        private fun notice(title: Int, text: Int, button: Int, action: PlaceAction) =
            PlaceNotice(UiText.res(title), UiText.res(text), UiText.res(button), action)
    }
}
