package app.simple.felicity.repository.sort

import android.icu.text.CollationKey
import androidx.appcompat.widget.AppCompatTextView
import app.simple.felicity.constants.CommonPreferencesConstants
import app.simple.felicity.preferences.SongsPreferences
import app.simple.felicity.preferences.UserInterfacePreferences
import app.simple.felicity.repository.models.Audio
import app.simple.felicity.repository.utils.NaturalOrder
import app.simple.felicity.shared.R
import app.simple.felicity.shared.utils.AlphabetIndex

object SongSort {

    fun List<Audio>.sorted(): List<Audio> {
        return when (SongsPreferences.getSongSort()) {
            CommonPreferencesConstants.BY_TITLE -> when {
                UserInterfacePreferences.getSongListScrollStyle() ==
                        UserInterfacePreferences.SONG_LIST_SCROLL_STYLE_ALPHABET_INDEX -> {
                    when (SongsPreferences.getSortingStyle()) {
                        CommonPreferencesConstants.ASCENDING -> sortByLocaleInitialLetter()
                        CommonPreferencesConstants.DESCENDING -> sortByLocaleInitialLetter().reversed()
                        else -> this
                    }
                }
                else -> when (SongsPreferences.getSortingStyle()) {
                    CommonPreferencesConstants.ASCENDING -> sortedBy { it.title?.lowercase() }
                    CommonPreferencesConstants.DESCENDING -> sortedByDescending { it.title?.lowercase() }
                    else -> this
                }
            }
            CommonPreferencesConstants.BY_ARTIST -> when (SongsPreferences.getSortingStyle()) {
                CommonPreferencesConstants.ASCENDING -> sortedBy { it.artist?.lowercase() }
                CommonPreferencesConstants.DESCENDING -> sortedByDescending { it.artist?.lowercase() }
                else -> this
            }
            CommonPreferencesConstants.BY_ALBUM -> when (SongsPreferences.getSortingStyle()) {
                CommonPreferencesConstants.ASCENDING -> sortedBy { it.album?.lowercase() }
                CommonPreferencesConstants.DESCENDING -> sortedByDescending { it.album?.lowercase() }
                else -> this
            }
            CommonPreferencesConstants.BY_PATH -> when (SongsPreferences.getSortingStyle()) {
                CommonPreferencesConstants.ASCENDING -> sortedWith(compareBy(NaturalOrder) { it.uri ?: "" })
                CommonPreferencesConstants.DESCENDING -> sortedWith(compareByDescending(NaturalOrder) { it.uri ?: "" })
                else -> this
            }
            CommonPreferencesConstants.BY_DATE_ADDED -> when (SongsPreferences.getSortingStyle()) {
                CommonPreferencesConstants.ASCENDING -> sortedBy { it.dateAdded }
                CommonPreferencesConstants.DESCENDING -> sortedByDescending { it.dateAdded }
                else -> this
            }
            CommonPreferencesConstants.BY_DATE_MODIFIED -> when (SongsPreferences.getSortingStyle()) {
                CommonPreferencesConstants.ASCENDING -> sortedBy { it.dateModified }
                CommonPreferencesConstants.DESCENDING -> sortedByDescending { it.dateModified }
                else -> this
            }
            CommonPreferencesConstants.BY_DURATION -> when (SongsPreferences.getSortingStyle()) {
                CommonPreferencesConstants.ASCENDING -> sortedBy { it.duration }
                CommonPreferencesConstants.DESCENDING -> sortedByDescending { it.duration }
                else -> this
            }
            CommonPreferencesConstants.BY_YEAR -> when (SongsPreferences.getSortingStyle()) {
                CommonPreferencesConstants.ASCENDING -> sortedBy { it.year }
                CommonPreferencesConstants.DESCENDING -> sortedByDescending { it.year }
                else -> this
            }
            CommonPreferencesConstants.BY_TRACK_NUMBER -> when (SongsPreferences.getSortingStyle()) {
                CommonPreferencesConstants.ASCENDING -> sortedBy { it.trackNumber }
                CommonPreferencesConstants.DESCENDING -> sortedByDescending { it.trackNumber }
                else -> this
            }
            CommonPreferencesConstants.BY_COMPOSER -> when (SongsPreferences.getSortingStyle()) {
                CommonPreferencesConstants.ASCENDING -> sortedBy { it.composer?.lowercase() }
                CommonPreferencesConstants.DESCENDING -> sortedByDescending { it.composer?.lowercase() }
                else -> this
            }
            else -> this
        }
    }

    /**
     * Primary key: ICU bucket index, which follows the app language (Latin, Cyrillic,
     * Persian, pinyin-backed Chinese, ...). Secondary key: the collator the buckets were
     * built with, so the order inside a bucket agrees with how the bucket was chosen.
     * Collation keys are computed once per item instead of once per comparison.
     */
    private fun List<Audio>.sortByLocaleInitialLetter(): List<Audio> {
        if (!AlphabetIndex.isAvailable()) return sortedBy { it.title?.lowercase() }

        val index = AlphabetIndex.immutable()
        val collator = AlphabetIndex.collator()

        return map { audio ->
            val name = audio.title ?: audio.name ?: ""
            Triple(audio, index.getBucketIndex(name), collator.getCollationKey(name))
        }.sortedWith(
                compareBy<Triple<Audio, Int, CollationKey>> { it.second }
                        .thenComparator { a, b -> a.third.compareTo(b.third) }
        ).map { it.first }
    }

    fun List<Audio>.sort(): List<Audio> {
        return sorted()
    }

    fun AppCompatTextView.setSongSort() {
        text = when (SongsPreferences.getSongSort()) {
            CommonPreferencesConstants.BY_TITLE -> context.getString(R.string.title)
            CommonPreferencesConstants.BY_ARTIST -> context.getString(R.string.artist)
            CommonPreferencesConstants.BY_ALBUM -> context.getString(R.string.album)
            CommonPreferencesConstants.BY_PATH -> context.getString(R.string.path)
            CommonPreferencesConstants.BY_DATE_ADDED -> context.getString(R.string.date_added)
            CommonPreferencesConstants.BY_DATE_MODIFIED -> context.getString(R.string.date_added)
            CommonPreferencesConstants.BY_DURATION -> context.getString(R.string.duration)
            CommonPreferencesConstants.BY_YEAR -> context.getString(R.string.year)
            CommonPreferencesConstants.BY_TRACK_NUMBER -> context.getString(R.string.track_number)
            CommonPreferencesConstants.BY_COMPOSER -> context.getString(R.string.composer)
            else -> context.getString(R.string.unknown)
        }
    }

    fun AppCompatTextView.setSongOrder() {
        text = when (SongsPreferences.getSortingStyle()) {
            CommonPreferencesConstants.ASCENDING -> context.getString(R.string.normal)
            CommonPreferencesConstants.DESCENDING -> context.getString(R.string.reversed)
            else -> context.getString(R.string.unknown)
        }
    }
}