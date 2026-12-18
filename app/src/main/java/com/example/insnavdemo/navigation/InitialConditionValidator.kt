package com.example.insnavdemo.navigation

/**
 * 初始条件输入校验。所有校验逻辑与 Android UI 解耦，便于 JVM 单元测试。
 * 返回的中文错误信息会直接展示给用户。
 */
object InitialConditionValidator {

    data class Values(
        val latitudeDeg: Double,
        val longitudeDeg: Double,
        val altitudeM: Double,
        val headingDeg: Double,
        val vNorth: Double,
        val vEast: Double,
        val vDown: Double,
        val targetHz: Int
    )

    data class Result(val values: Values?, val errors: List<String>) {
        val ok: Boolean get() = errors.isEmpty() && values != null
    }

    fun parseNumber(text: String): Double? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val v = t.toDoubleOrNull() ?: return null
        return if (v.isFinite()) v else null
    }

    fun validate(
        latText: String,
        lonText: String,
        altText: String,
        headingText: String,
        vNText: String = "0",
        vEText: String = "0",
        vDText: String = "0",
        hzText: String = "100"
    ): Result {
        val errors = mutableListOf<String>()

        val lat = parseNumber(latText)
        if (lat == null) {
            errors += "纬度不能为空，且必须是有效数字"
        } else if (lat < -90.0 || lat > 90.0) {
            errors += "纬度必须在 -90° 到 90° 之间"
        }

        val lon = parseNumber(lonText)
        if (lon == null) {
            errors += "经度不能为空，且必须是有效数字"
        } else if (lon < -180.0 || lon > 180.0) {
            errors += "经度必须在 -180° 到 180° 之间"
        }

        val alt = parseNumber(altText)
        if (alt == null) {
            errors += "高度不能为空，且必须是有效数字"
        } else if (alt < -1000.0 || alt > 20000.0) {
            errors += "高度超出合理范围（-1000 m 到 20000 m）"
        }

        val heading = parseNumber(headingText)
        if (heading == null) {
            errors += "初始航向不能为空，且必须是有效数字"
        } else if (heading < 0.0 || heading > 360.0) {
            errors += "初始航向必须在 0° 到 360° 之间"
        }

        val vn = parseNumber(vNText)
        val ve = parseNumber(vEText)
        val vd = parseNumber(vDText)
        if (vn == null || ve == null || vd == null) {
            errors += "初始速度必须是有效数字"
        } else if (maxOf(kotlin.math.abs(vn), kotlin.math.abs(ve), kotlin.math.abs(vd)) > 100.0) {
            errors += "初始速度分量绝对值必须不超过 100 m/s"
        }

        val hz = parseNumber(hzText)?.toInt()
        if (hz == null || hz < 10 || hz > 200) {
            errors += "目标采样频率必须在 10 Hz 到 200 Hz 之间"
        }

        val values = if (errors.isEmpty()) {
            Values(lat!!, lon!!, alt!!, heading!!, vn!!, ve!!, vd!!, hz!!)
        } else {
            null
        }
        return Result(values, errors)
    }
}
