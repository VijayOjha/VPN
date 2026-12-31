package com.freevpn.data.reliability

/**
 * Persistence for per-server connection failure history.
 *
 * Kept as an interface so the repository, the service and its tests can be
 * driven by an in-memory stub instead of a real DataStore. Implementations must
 * never throw for missing or corrupted values; they return an empty list / false
 * instead so a damaged record cannot crash the application.
 */
interface ConnectionHistoryStore {
    /** All recorded failures, newest last; empty when nothing was stored. */
    suspend fun load(): List<FailureRecord>

    /** Appends one failure record; false when the write failed. */
    suspend fun append(record: FailureRecord): Boolean

    /**
     * Removes every recorded failure for [serverId]. Used when a server connects
     * successfully so its accumulated penalty decays to zero (never a permanent
     * blacklist).
     */
    suspend fun clear(serverId: String): Boolean

    /** Removes the entire history; false when the write failed. */
    suspend fun clear(): Boolean
}