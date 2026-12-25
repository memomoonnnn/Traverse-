package org.fossify.gallery.index

internal enum class ScanTrigger {
    OPEN, PULL, CONFIG, EDIT, ALL_MEDIA, OBSERVER, JOB, VERIFY, RESET, CLEANUP
}

// Evaluate after entering the writer gate. A foreground refresh may already have processed
// the same change while the background job waited. An unknown generation is never a match.
internal fun ScanTrigger.alreadyIndexed(state: SyncState, scope: String, generation: String, dirty: Boolean): Boolean =
    (this == ScanTrigger.OBSERVER || this == ScanTrigger.JOB) &&
        !dirty && generation.isNotEmpty() && state.status == "ready" &&
        state.scope == scope && state.generation == generation
