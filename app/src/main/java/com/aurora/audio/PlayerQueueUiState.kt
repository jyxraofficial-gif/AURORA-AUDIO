package com.aurora.audio

/**
 * Returns a valid queue index for UI restoration.
 *
 * Media3 can briefly report INDEX_UNSET while a restored timeline is becoming
 * current. A non-empty queue should still resolve to its first item so the
 * Player screen does not render as an empty Library screen.
 */
internal fun resolveCurrentMediaItemIndex(mediaItemCount: Int, currentMediaItemIndex: Int): Int {
    if (mediaItemCount <= 0) return -1
    return currentMediaItemIndex.takeIf { it in 0 until mediaItemCount } ?: 0
}
