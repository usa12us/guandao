package com.example.insnavdemo.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

/**
 * GNSS 单次定位，仅用于初始位置装订，不参与运行期间的惯导修正。
 * 使用 Android 原生 LocationManager，不依赖 Google Play 服务。
 */
class GnssLocator(context: Context) {

    data class Fix(
        val latitudeDeg: Double,
        val longitudeDeg: Double,
        val altitudeM: Double?,
        val accuracyM: Float,
        val timeMillis: Long,
        val provider: String
    )

    sealed class Result {
        data class Success(val fix: Fix) : Result()
        data class Failure(val reason: String) : Result()
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val finished = AtomicBoolean(false)
    private var active = false
    private var thread: HandlerThread? = null
    private var timeoutRunnable: Runnable? = null
    private var listener: LocationListener? = null

    fun hasFinePermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    fun hasAnyPermission(): Boolean =
        hasFinePermission() || ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    fun isLocationServiceEnabled(): Boolean {
        val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return try {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            false
        }
    }

    /** 请求一次定位，结果在主线程回调。超时、权限、定位关闭都会返回失败原因。 */
    fun requestOnce(timeoutMs: Long = 20_000L, callback: (Result) -> Unit) {
        cancel()
        finished.set(false)
        if (!hasAnyPermission()) {
            callback(Result.Failure("未授予定位权限，无法获取 GNSS 位置"))
            return
        }
        val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm == null) {
            callback(Result.Failure("系统不提供定位服务"))
            return
        }
        if (!isLocationServiceEnabled()) {
            callback(Result.Failure("系统定位服务未开启，请在系统设置中打开定位后重试"))
            return
        }

        val providers = mutableListOf<String>()
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) providers += LocationManager.GPS_PROVIDER
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) providers += LocationManager.NETWORK_PROVIDER
        } catch (_: Exception) {
        }
        if (providers.isEmpty()) {
            callback(Result.Failure("没有可用的定位提供者，请检查系统定位设置"))
            return
        }

        active = true
        val ht = HandlerThread("gnss-locator").also { it.start() }
        thread = ht
        val handler = Handler(ht.looper)

        val locationListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (finished.get()) return
                // 拒绝非常陈旧的历史缓存，避免把旧位置当作本次定位结果
                val ageNs = SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos
                if (ageNs > 120_000_000_000L) return
                if (finished.compareAndSet(false, true)) {
                    val fix = Fix(
                        latitudeDeg = location.latitude,
                        longitudeDeg = location.longitude,
                        altitudeM = if (location.hasAltitude()) location.altitude else null,
                        accuracyM = if (location.hasAccuracy()) location.accuracy else Float.NaN,
                        timeMillis = location.time,
                        provider = location.provider ?: "unknown"
                    )
                    cleanup(lm)
                    mainHandler.post { callback(Result.Success(fix)) }
                }
            }

            @Deprecated("兼容 API 26")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
            }

            override fun onProviderEnabled(provider: String) {
            }

            override fun onProviderDisabled(provider: String) {
            }
        }
        listener = locationListener

        try {
            for (p in providers) {
                lm.requestLocationUpdates(p, 0L, 0f, locationListener, handler)
            }
        } catch (e: SecurityException) {
            cleanup(lm)
            callback(Result.Failure("定位权限被系统拒绝：${e.message ?: "SecurityException"}"))
            return
        } catch (e: Exception) {
            cleanup(lm)
            callback(Result.Failure("请求定位失败：${e.message ?: e.javaClass.simpleName}"))
            return
        }

        val timeout = Runnable {
            if (finished.compareAndSet(false, true)) {
                cleanup(lm)
                callback(
                    Result.Failure(
                        "定位超时：${timeoutMs / 1000} 秒内未获取到有效定位。请到室外或窗边重试，并确认已开启 GNSS。"
                    )
                )
            }
        }
        timeoutRunnable = timeout
        mainHandler.postDelayed(timeout, timeoutMs)
    }

    fun cancel() {
        if (finished.compareAndSet(false, true)) {
            timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            timeoutRunnable = null
            val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (lm != null) cleanup(lm)
        }
        active = false
    }

    private fun cleanup(lm: LocationManager) {
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
        listener?.let {
            try {
                lm.removeUpdates(it)
            } catch (_: SecurityException) {
            } catch (_: Exception) {
            }
        }
        listener = null
        thread?.quitSafely()
        thread = null
        active = false
    }
}
