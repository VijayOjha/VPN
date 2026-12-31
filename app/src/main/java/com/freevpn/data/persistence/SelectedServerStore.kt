package com.freevpn.data.persistence

/**
 * Persists the user's selected server across application restarts.
 *
 * Kept as an interface so the repository and its tests can be driven by a
 * stub instead of a real DataStore. Implementations must never throw for
 * missing or corrupted values; they return null instead so a previously
 * selected server that no longer exists cannot crash the application.
 */
interface SelectedServerStore {
    /** Remembers the given selection as the current one. */
    suspend fun save(selection: ServerSelection)

    /** Removes any remembered selection. */
    suspend fun clear()

    /** The remembered selection, or null when none was stored or the stored
     *  data is missing/corrupted. */
    suspend fun load(): ServerSelection?
}