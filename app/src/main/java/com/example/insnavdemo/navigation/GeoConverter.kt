package com.example.insnavdemo.navigation

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 小范围当地切平面近似下的 NED 位移与经纬高换算。
 *
 * 采用 WGS84 椭球参数，在初始点纬度处计算子午圈曲率半径 M 和卯酉圈曲率半径 N，
 * 忽略地球曲率的高阶项与地球自转、哥氏项。适用于课程实验的短时间、小范围运动
 * （一般几公里以内误差较小），不能作为高精度大地测量或船用惯导算法使用。
 */
object GeoConverter {

    const val WGS84_A = 6378137.0
    const val WGS84_E2 = 6.69437999014e-3

    data class GeoPoint(val latitudeDeg: Double, val longitudeDeg: Double, val altitudeM: Double)

    /** 子午圈曲率半径 M（米）。 */
    fun meridianRadius(latRad: Double): Double {
        val s = sin(latRad)
        val w = sqrt(1.0 - WGS84_E2 * s * s)
        return WGS84_A * (1.0 - WGS84_E2) / (w * w * w)
    }

    /** 卯酉圈曲率半径 N（米）。 */
    fun primeVerticalRadius(latRad: Double): Double {
        val s = sin(latRad)
        return WGS84_A / sqrt(1.0 - WGS84_E2 * s * s)
    }

    /**
     * 以 origin 为原点，将北向/东向/地向位移（米）换算为经纬高。
     * 地向位移为正表示向下，因此高度 = 初始高度 - 地向位移。
     */
    fun nedToGeo(origin: GeoPoint, northM: Double, eastM: Double, downM: Double): GeoPoint {
        val lat0 = Math.toRadians(origin.latitudeDeg)
        val m = meridianRadius(lat0)
        val n = primeVerticalRadius(lat0)
        val cosLat = cos(lat0)
        val dLat = northM / m
        // 极点附近 cos(lat) 趋近于 0，此处限幅只是防止除零，不保证极区精度。
        val dLon = eastM / (n * maxOf(kotlin.math.abs(cosLat), 1e-8) * if (cosLat < 0) -1.0 else 1.0)
        return GeoPoint(
            latitudeDeg = origin.latitudeDeg + Math.toDegrees(dLat),
            longitudeDeg = normalizeLongitude(origin.longitudeDeg + Math.toDegrees(dLon)),
            altitudeM = origin.altitudeM - downM
        )
    }

    fun normalizeLongitude(lonDeg: Double): Double {
        var lon = lonDeg
        while (lon > 180.0) lon -= 360.0
        while (lon < -180.0) lon += 360.0
        return lon
    }

    /** 每度纬度/经度对应的米数，供 README 与界面说明使用。 */
    fun metersPerDegree(latDeg: Double): Pair<Double, Double> {
        val latRad = Math.toRadians(latDeg)
        val mPerDegLat = meridianRadius(latRad) * PI / 180.0
        val mPerDegLon = primeVerticalRadius(latRad) * cos(latRad) * PI / 180.0
        return mPerDegLat to mPerDegLon
    }
}
