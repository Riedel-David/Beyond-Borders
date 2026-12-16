package com.riedel.beyondborders.ui.passport

import android.util.Log
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.ui.places.PassportStrength
import com.riedel.beyondborders.ui.places.passportStrength
import com.riedel.beyondborders.ui.places.secondPassportGainRequirements
import com.riedel.beyondborders.data.visa.VisaRequirement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Computes [PassportStrength] against every passport on the device, off the main thread.
 *
 * Reading 198 JSON files (~5 MB) is not something to do on first composition, so this runs on
 * [Dispatchers.IO] when asked and remembers the answers of the last few (passport, second
 * passport, data version) combinations, so flipping between them does not rescan. Registries
 * are streamed and dropped rather than cached: the result is a few hundred numbers and
 * holding every parsed passport would cost far more memory. Nothing is persisted.
 *
 * Callers must pass the user's OWN registries, never partner mode's pair registry (that one
 * carries the user's code but the worse-of-two answers).
 */
class PassportStrengthIndex(
    private val registryLoader: (String) -> VisaRegistry,
    private val passportsLoader: () -> List<String>,
) {
    // VisaRegistry has no equals, so this key compares registries by identity: a reloaded
    // registry (a finished visa update) is a different key even when the code and date match.
    private data class Key(val primary: VisaRegistry, val second: VisaRegistry?, val version: Int)

    private val lock = Mutex()
    private val cache = object : LinkedHashMap<Key, PassportStrength>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, PassportStrength>?) = size > MAX_CACHED
    }

    /** Null when it could not be computed (too many files unreadable); callers show nothing. */
    internal suspend fun strengthFor(primary: VisaRegistry, second: VisaRegistry?, dataVersion: Int): PassportStrength? =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val key = Key(primary, second, dataVersion)
                cache[key]?.let { return@withLock it }
                var dropped = 0
                try {
                    val result = passportStrength(
                        primary,
                        passportsLoader().asSequence()
                            .filter { it != primary.passport }
                            .mapNotNull { code ->
                                try {
                                    registryLoader(code)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    dropped++
                                    Log.w(TAG, "Skipping an unreadable passport: ${e.javaClass.simpleName}")
                                    null
                                }
                            },
                        held = second,
                        scope = this,
                    )
                    if (dropped > MAX_DROPPED) {
                        Log.w(TAG, "$dropped passports unreadable; not ranking")
                        null
                    } else result.also { cache[key] = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Passport strength failed", e)
                    null
                }
            }
        }

    /** The places behind one candidate's gain number; null when its file cannot be read. */
    internal suspend fun gainPlaces(primary: VisaRegistry, second: VisaRegistry?, candidate: String): List<VisaRequirement>? =
        withContext(Dispatchers.IO) {
            try {
                secondPassportGainRequirements(primary, registryLoader(candidate), second)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not read a passport file: ${e.javaClass.simpleName}")
                null
            }
        }

    private companion object {
        const val TAG = "PassportStrength"
        const val MAX_CACHED = 4

        /** More failures than this and the field is too incomplete for a rank to mean anything. */
        const val MAX_DROPPED = 5
    }
}
