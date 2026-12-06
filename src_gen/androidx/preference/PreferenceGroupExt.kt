// The two PreferenceGroup extensions BCR uses from androidx.preference:preference-ktx, which
// AOSP doesn't have (the Gradle build depends on it).
package androidx.preference

/** The preference at [index]. */
operator fun PreferenceGroup.get(index: Int): Preference = getPreference(index)

/** The number of preferences in this group. */
val PreferenceGroup.size: Int get() = preferenceCount
