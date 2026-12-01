package com.longzhousz.ami.data

import com.longzhousz.ami.core.CloudTrack

/** Seed the adopted in-memory catalog for tests that don't use the playback service. */
internal suspend fun CloudMusic.adoptFixtureQueue(
    tracks: List<CloudTrack>,
    radioToken: String? = null,
): OnlineQueue {
    val prepared = prepareQueue(tracks, radioToken)
    return checkNotNull(adoptQueue(prepared.origin, prepared.tracks))
}
