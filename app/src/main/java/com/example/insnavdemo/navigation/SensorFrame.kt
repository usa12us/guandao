package com.example.insnavdemo.navigation

/**
 * Android 传感器坐标系与载体系 b 的固定变换。
 *
 * Android 设备坐标：x 向右、y 向屏幕顶部、z 垂直屏幕向外（屏幕朝上时指向天空）。
 * 本工程约定的安装方向：手机屏幕朝上水平固定，手机顶部指向载体前进方向。
 * 此时：载体前向 = Android +y，右向 = Android +x，地向 = Android -z。
 * 因此载体系 b（FRD）分量：
 *      f_x^b = a_y(android)
 *      f_y^b = a_x(android)
 *      f_z^b = -a_z(android)
 * 对应旋转矩阵 R_android→b = [[0,1,0],[1,0,0],[0,0,-1]]，行列式为 +1。
 *
 * 全工程只在此处做一次坐标轴交换，其他模块一律使用载体系 b，避免在不同位置随意翻转坐标轴。
 * 若改变手机安装方向，应修改本类并重新做静止校准与符号验证。
 */
object SensorFrame {

    fun toBody(vx: Float, vy: Float, vz: Float): DoubleArray =
        doubleArrayOf(vy.toDouble(), vx.toDouble(), -vz.toDouble())

    fun accelToBody(sample: com.example.insnavdemo.model.ImuSample): DoubleArray =
        toBody(sample.ax, sample.ay, sample.az)

    fun gyroToBody(sample: com.example.insnavdemo.model.ImuSample): DoubleArray =
        toBody(sample.gx, sample.gy, sample.gz)

    const val MOUNTING_DESCRIPTION: String =
        "安装方向：屏幕朝上水平固定，手机顶部指向载体前进方向"
}
