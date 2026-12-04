package com.google.android.gms.ads.identifier

import android.content.Context

/**
 * Stand-in for the Play services ads-identifier library: the same class, constructor and method
 * names, so the probe exercises AppGuard's hook without Play services being installed.
 */
class AdvertisingIdClient {

    class Info(private val id: String, private val limitAdTracking: Boolean) {
        fun getId(): String = id
        fun isLimitAdTrackingEnabled(): Boolean = limitAdTracking
    }

    companion object {
        /** Set by the probe to imitate Play services failing; the hook must pass the error through. */
        @JvmStatic
        var failWith: Throwable? = null

        @JvmStatic
        fun getAdvertisingIdInfo(context: Context): Info {
            failWith?.let { throw it }
            return Info("11111111-2222-3333-4444-555555555555", false)
        }
    }
}
