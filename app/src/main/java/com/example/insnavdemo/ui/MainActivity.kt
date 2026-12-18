package com.example.insnavdemo.ui

import android.Manifest
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.RadioButton
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.insnavdemo.calibration.StaticCalibration
import com.example.insnavdemo.databinding.ActivityMainBinding
import com.example.insnavdemo.location.GnssLocator
import com.example.insnavdemo.model.ImuSample
import com.example.insnavdemo.model.InitialConditions
import com.example.insnavdemo.model.InsSnapshot
import com.example.insnavdemo.model.NavMode
import com.example.insnavdemo.navigation.InitialConditionValidator
import com.example.insnavdemo.navigation.NavigationEngine
import com.example.insnavdemo.navigation.SensorFrame
import com.example.insnavdemo.sensor.SensorCollector
import com.example.insnavdemo.storage.CsvRecorder
import com.example.insnavdemo.ui.chart.ChartChannel
import com.example.insnavdemo.ui.chart.ChartGroup
import com.example.insnavdemo.ui.chart.ChartStore
import com.example.insnavdemo.ui.chart.TrajectoryStore
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var collector: SensorCollector
    private lateinit var recorder: CsvRecorder
    private lateinit var gnss: GnssLocator
    private lateinit var solveThread: HandlerThread
    private lateinit var solveHandler: Handler
    private val uiHandler = Handler(Looper.getMainLooper())

    private val engine = NavigationEngine(mode = NavMode.PURE_INERTIAL)
    private val chartStore = ChartStore()
    private val trajectoryStore = TrajectoryStore()
    private val calibration = StaticCalibration(durationSec = 5.0)

    // 以下状态由解算线程写、界面线程读
    @Volatile private var latestSample: ImuSample? = null
    @Volatile private var latestSnapshot: InsSnapshot = InsSnapshot.empty()
    @Volatile private var solving = false
    @Volatile private var calibProgress: Float = 0f
    @Volatile private var calibrating = false
    @Volatile private var lastGyroBias: DoubleArray? = null
    @Volatile private var lastMeanAccel: DoubleArray? = null
    @Volatile private var gnssStatus: String = "GNSS：未使用（初始位置来源：手动输入）"
    @Volatile private var positionSource: String = "手动输入"

    private val solvingFlag = AtomicBoolean(false)
    private val calibratingFlag = AtomicBoolean(false)

    private var currentGroup: ChartGroup = ChartGroup.ALL[0]
    private var boundConditions: InitialConditions? = null
    private var headingAbsolute = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                requestGnssFix()
            } else {
                gnssStatus = "GNSS：定位权限被拒绝，未获取位置"
                showMessage("定位权限被拒绝：无法从 GNSS 获取初始位置。可在系统设置中授权后重试。")
                updateStatus()
            }
        }

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
            if (uri == null) {
                showMessage("已取消 CSV 导出")
                return@registerForActivityResult
            }
            Thread {
                val result = try {
                    recorder.exportTo(uri)
                } catch (e: Exception) {
                    "CSV 导出失败：${e.message ?: e.javaClass.simpleName}"
                }
                uiHandler.post {
                    showMessage(result)
                    Toast.makeText(this@MainActivity, result, Toast.LENGTH_LONG).show()
                }
            }.start()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        recorder = CsvRecorder(this)
        gnss = GnssLocator(this)
        solveThread = HandlerThread("ins-solve").also { it.start() }
        solveHandler = Handler(solveThread.looper)

        collector = SensorCollector(this) { sample -> onSensorSample(sample) }

        setupChartSpinner()
        setupModeSwitching()
        setupButtons()
        updateStatus()

        val targetHz = binding.etHz.text.toString().toIntOrNull() ?: 100
        val status = collector.start(targetHz)
        if (!status.available) {
            showMessage(status.message)
            Toast.makeText(this, status.message, Toast.LENGTH_LONG).show()
        }

        uiHandler.post(refreshRunnable)
    }

    private fun onSensorSample(sample: ImuSample) {
        // 原始数据立即更新，供界面实时显示
        latestSample = sample
        // 静止校准与惯导解算放到解算线程，传感器回调保持轻量
        solveHandler.post {
            if (calibratingFlag.get()) {
                val progress = calibration.add(sample)
                calibProgress = progress.toFloat()
                if (progress >= 1.0) {
                    calibratingFlag.set(false)
                    calibrating = false
                    val result = calibration.finish()
                    if (result.success) {
                        lastGyroBias = result.gyroBiasBody
                        lastMeanAccel = result.meanAccelBody
                    }
                    val msg = result.message
                    runOnUiThread {
                        binding.progressCalib.progress = 100
                        showMessage(msg)
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                        updateStatus()
                    }
                }
            }
            if (solvingFlag.get()) {
                val snap = engine.step(sample)
                latestSnapshot = snap
                recorder.append(sample, snap)
                chartStore.append(
                    snap.timeSec.toFloat(),
                    floatArrayOf(
                        sample.ax, sample.ay, sample.az,
                        sample.gx, sample.gy, sample.gz,
                        snap.navAccN.toFloat(), snap.navAccE.toFloat(), snap.navAccD.toFloat(),
                        snap.velN.toFloat(), snap.velE.toFloat(), snap.velD.toFloat(),
                        snap.speed.toFloat(),
                        snap.posN.toFloat(), snap.posE.toFloat(), snap.posD.toFloat(),
                        snap.rollDeg.toFloat(), snap.pitchDeg.toFloat(), snap.headingDeg.toFloat()
                    )
                )
                if (snap.sampleCount % 5L == 0L) {
                    trajectoryStore.append(snap.posN.toFloat(), snap.posE.toFloat())
                }
            }
        }
    }

    private fun setupChartSpinner() {
        val names = ChartGroup.ALL.map { it.name }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, names)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerChannel.adapter = adapter
        binding.spinnerChannel.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                currentGroup = ChartGroup.ALL[position]
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
            }
        }
    }

    private fun setupModeSwitching() {
        binding.rgMode.setOnCheckedChangeListener { _, checkedId ->
            val rb = findViewById<RadioButton>(checkedId)
            val mode = if (rb?.id == R.id.rbZupt) NavMode.ZUPT_ASSISTED else NavMode.PURE_INERTIAL
            engine.mode = mode
            updateStatus()
        }
    }

    private fun setupButtons() {
        binding.btnStart.setOnClickListener { startSolving() }
        binding.btnStop.setOnClickListener { stopSolving("已停止解算") }
        binding.btnReset.setOnClickListener { resetAll() }
        binding.btnExport.setOnClickListener { exportCsv() }
        binding.btnClearChart.setOnClickListener {
            chartStore.clear()
            binding.chartView.clear()
        }
        binding.btnClearTrack.setOnClickListener {
            trajectoryStore.clear()
            binding.trajectoryView.clear()
        }
        binding.btnBindManual.setOnClickListener { bindManual() }
        binding.btnGnss.setOnClickListener { requestGnssOrPermission() }
        binding.btnCalibrate.setOnClickListener { startCalibration() }
    }

    private fun setInputsEnabled(enabled: Boolean) {
        binding.etLat.isEnabled = enabled
        binding.etLon.isEnabled = enabled
        binding.etAlt.isEnabled = enabled
        binding.etHeading.isEnabled = enabled
        binding.etVN.isEnabled = enabled
        binding.etVE.isEnabled = enabled
        binding.etVD.isEnabled = enabled
        binding.etHz.isEnabled = enabled
        binding.rbPure.isEnabled = enabled
        binding.rbZupt.isEnabled = enabled
        binding.btnBindManual.isEnabled = enabled
        binding.btnGnss.isEnabled = enabled
        binding.btnCalibrate.isEnabled = enabled
    }

    private fun startCalibration() {
        if (solvingFlag.get()) {
            showMessage("请先停止解算，再进行静止校准")
            return
        }
        if (calibratingFlag.get()) return
        if (!collector.status().available) {
            val s = collector.start(binding.etHz.text.toString().toIntOrNull() ?: 100)
            if (!s.available) {
                showMessage(s.message)
                return
            }
        }
        calibratingFlag.set(true)
        calibrating = true
        calibProgress = 0f
        binding.progressCalib.progress = 0
        solveHandler.post {
            calibration.start(latestSample?.timestampNs ?: System.nanoTime())
        }
        setInputsEnabled(false)
        showMessage("静止校准进行中：请将手机按安装方向保持静止约 5 秒…")
        updateStatus()
    }

    private fun bindManual(): Boolean {
        val text = binding.etHeading.text.toString().trim()
        val r = InitialConditionValidator.validate(
            binding.etLat.text.toString(),
            binding.etLon.text.toString(),
            binding.etAlt.text.toString(),
            text,
            binding.etVN.text.toString(),
            binding.etVE.text.toString(),
            binding.etVD.text.toString(),
            binding.etHz.text.toString()
        )
        if (!r.ok) {
            showMessage("参数不合法：" + r.errors.joinToString("；"))
            return false
        }
        val v = r.values!!
        headingAbsolute = materializedHeadingAbsolute(v.headingDeg)
        boundConditions = InitialConditions(
            latitudeDeg = v.latitudeDeg,
            longitudeDeg = v.longitudeDeg,
            altitudeM = v.altitudeM,
            headingDeg = v.headingDeg,
            headingAbsolute = headingAbsolute,
            vNorth = v.vNorth,
            vEast = v.vEast,
            vDown = v.vDown,
            positionSource = positionSource
        )
        val hint = if (headingAbsolute) "已装订绝对航向" else "当前为相对航向，不代表真实地理北向"
        showMessage(
            "初始条件已装订（位置来源：$positionSource）：纬度 %.6f°，经度 %.6f°，高度 %.2f m，航向 %.1f°；%s"
                .format(v.latitudeDeg, v.longitudeDeg, v.altitudeM, v.headingDeg, hint)
        )
        return true
    }

    /** 仅当用户明确输入了非零航向时才视为绝对航向参考；否则按相对航向处理。 */
    private fun materializedHeadingAbsolute(headingDeg: Double): Boolean = headingDeg != 0.0

    private fun startSolving() {
        if (solvingFlag.get()) return
        if (calibratingFlag.get()) {
            showMessage("静止校准尚未完成，请稍候")
            return
        }
        val status = collector.status()
        if (!status.available) {
            val retry = collector.start(binding.etHz.text.toString().toIntOrNull() ?: 100)
            if (!retry.available) {
                showMessage(retry.message)
                Toast.makeText(this, retry.message, Toast.LENGTH_LONG).show()
                return
            }
        }
        if (!bindManual()) return
        val conditions = boundConditions ?: return

        if (!recorder.start()) {
            showMessage("无法创建记录文件，解算未开始")
            return
        }
        val bias = lastGyroBias
        val accelMean = lastMeanAccel
        engine.mode = if (binding.rbZupt.isChecked) NavMode.ZUPT_ASSISTED else NavMode.PURE_INERTIAL
        solveHandler.post {
            // 以最近一次真实样本时间戳作为起始时间参考
            engine.initialize(conditions, accelMean, bias)
            solvingFlag.set(true)
            solving = true
            calibrating = false
            calibProgress = 0f
        }
        chartStore.clear()
        trajectoryStore.clear()
        binding.chartView.clear()
        binding.trajectoryView.clear()
        setInputsEnabled(false)
        showMessage("开始解算：${engine.mode.displayName}。请勿改变手机安装方向。")
        updateStatus()
    }

    private fun stopSolving(message: String) {
        if (!solvingFlag.get() && !calibratingFlag.get()) {
            showMessage(message)
            return
        }
        calibratingFlag.set(false)
        calibrating = false
        solvingFlag.set(false)
        solving = false
        solveHandler.post {
            if (calibration.isActive) calibration.cancel()
            recorder.flush()
            recorder.stop()
        }
        setInputsEnabled(true)
        showMessage("$message（记录已保存，可点击“导出 CSV”）")
        updateStatus()
    }

    private fun resetAll() {
        stopSolving("已停止解算")
        solveHandler.post {
            engine.reset()
            latestSnapshot = InsSnapshot.empty()
        }
        chartStore.clear()
        trajectoryStore.clear()
        binding.chartView.clear()
        binding.trajectoryView.clear()
        binding.progressCalib.progress = 0
        boundConditions = null
        lastGyroBias = null
        lastMeanAccel = null
        positionSource = "手动输入"
        gnssStatus = "GNSS：已清除（初始位置来源：手动输入）"
        setInputsEnabled(true)
        showMessage("已清零重置：解算结果、轨迹与记录均已清除，可重新装订初始条件。")
        updateStatus()
    }

    private fun exportCsv() {
        if (recorder.isRecording()) {
            recorder.flush()
        }
        val file = recorder.currentFile()
        if (file == null || !file.exists()) {
            showMessage("还没有可导出的记录，请先开始解算采集一段数据")
            return
        }
        exportLauncher.launch("ins_record.csv")
    }

    private fun requestGnssOrPermission() {
        if (solvingFlag.get() || calibratingFlag.get()) {
            showMessage("解算或校准运行期间不能修改初始位置，请先停止或重置")
            return
        }
        if (gnss.hasFinePermission()) {
            requestGnssFix()
        } else {
            gnssStatus = "GNSS：正在申请定位权限…"
            updateStatus()
            permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    private fun requestGnssFix() {
        gnssStatus = "GNSS：正在获取位置…"
        showMessage("正在获取 GNSS 位置，请到室外或窗边等待…")
        updateStatus()
        gnss.requestOnce(20_000L) { result ->
            when (result) {
                is GnssLocator.Result.Success -> {
                    val fix = result.fix
                    val altText = fix.altitudeM
                    if (altText != null) {
                        binding.etAlt.setText(String.format(Locale.US, "%.2f", altText))
                    }
                    binding.etLat.setText(String.format(Locale.US, "%.7f", fix.latitudeDeg))
                    binding.etLon.setText(String.format(Locale.US, "%.7f", fix.longitudeDeg))
                    positionSource = "GNSS"
                    val accText = if (fix.accuracyM.isNaN()) "未知" else String.format(Locale.US, "%.1f m", fix.accuracyM)
                    val timeText = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(java.util.Date(fix.timeMillis))
                    val altHint = if (altText == null) "；高度不可用，已保留原高度输入值" else ""
                    gnssStatus = "GNSS：定位成功（精度 $accText，时间 $timeText，来源 ${fix.provider}）"
                    showMessage(
                        "GNSS 定位成功：纬度 %.7f°，经度 %.7f°，高度 %s，精度 %s，时间 %s；初始位置来源已标注为 GNSS%s"
                            .format(
                                fix.latitudeDeg, fix.longitudeDeg,
                                altText?.let { String.format(Locale.US, "%.2f m", it) } ?: "不可用",
                                accText, timeText, altHint
                            )
                    )
                }

                is GnssLocator.Result.Failure -> {
                    gnssStatus = "GNSS：定位失败（${result.reason}）"
                    showMessage("GNSS 定位失败：${result.reason}")
                }
            }
            updateStatus()
        }
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshUi()
            uiHandler.postDelayed(this, 100L) // 约 10 Hz 刷新界面
        }
    }

    private fun refreshUi() {
        val sample = latestSample
        val snap = latestSnapshot
        if (sample != null) {
            val f = Locale.US
            val sb = StringBuilder()
            sb.append("【传感器原始值与处理后值区分】\n")
            sb.append("加速度计原始值(Android坐标)  ax=%.4f  ay=%.4f  az=%.4f m/s²\n".format(f, sample.ax, sample.ay, sample.az))
            sb.append("陀螺仪原始值(Android坐标)    gx=%.5f  gy=%.5f  gz=%.5f rad/s\n".format(f, sample.gx, sample.gy, sample.gz))
            val aBody = SensorFrame.accelToBody(sample)
            val gBody = SensorFrame.gyroToBody(sample)
            sb.append("载体系处理后比力(FRD)       fx=%.4f  fy=%.4f  fz=%.4f m/s²\n".format(f, aBody[0], aBody[1], aBody[2]))
            sb.append("载体系处理后角速度(FRD)     ωx=%.5f  ωy=%.5f  ωz=%.5f rad/s\n".format(f, gBody[0], gBody[1], gBody[2]))
            sb.append("\n【姿态】\n")
            sb.append("横滚 Roll   = %8.2f°\n".format(f, snap.rollDeg))
            sb.append("俯仰 Pitch  = %8.2f°\n".format(f, snap.pitchDeg))
            sb.append("航向 Heading= %8.2f°   相对初始航向变化 = %+7.2f°\n".format(f, snap.headingDeg, snap.headingDeltaDeg))
            sb.append("\n【导航系线加速度 (NED)】\n")
            sb.append("aN=%+.4f  aE=%+.4f  aD=%+.4f m/s²\n".format(f, snap.navAccN, snap.navAccE, snap.navAccD))
            sb.append("\n【导航系速度与位置 (NED)】\n")
            sb.append("vN=%+.4f  vE=%+.4f  vD=%+.4f m/s   合速度=%.4f m/s\n".format(f, snap.velN, snap.velE, snap.velD, snap.speed))
            sb.append("北向位移=%+.3f m  东向位移=%+.3f m  地向位移=%+.3f m\n".format(f, snap.posN, snap.posE, snap.posD))
            sb.append("水平距离=%.3f m\n".format(f, snap.horizontalDistance))
            sb.append("\n【惯导推算位置】\n")
            sb.append("纬度=%.7f°  经度=%.7f°  高度=%.2f m\n".format(f, snap.latitudeDeg, snap.longitudeDeg, snap.altitudeM))
            sb.append("\n【事件统计】样本=%d  时间戳异常=%d  长时间无数据跳段=%d  ZUPT=%s\n".format(
                f, snap.sampleCount, snap.timestampRegressionCount, snap.gapCount,
                if (snap.zuptActive) "已触发" else "未触发"
            ))
            binding.tvData.text = sb.toString()
        }

        binding.progressCalib.progress = if (calibratingFlag.get()) (calibProgress * 100).toInt() else binding.progressCalib.progress

        if (solvingFlag.get() || chartStore.size() > 0) {
            val maxPoints = 1200
            val window = chartStore.readWindow(currentGroup.channels, maxPoints)
            binding.chartView.setData(window)
        }
        if (solvingFlag.get() || trajectoryStore.size() > 0) {
            binding.trajectoryView.setPoints(trajectoryStore.snapshot(2500))
        }
        updateStatus()
    }

    private fun updateStatus() {
        val sensor = collector.status()
        val mode = if (binding.rbZupt.isChecked) NavMode.ZUPT_ASSISTED else NavMode.PURE_INERTIAL
        val calibText = when {
            calibratingFlag.get() -> "静止校准中 ${(calibProgress * 100).toInt()}%"
            lastGyroBias != null -> "已完成（陀螺零偏 %.4f, %.4f, %.4f rad/s）".format(
                lastGyroBias!![0], lastGyroBias!![1], lastGyroBias!![2]
            )
            else -> "未校准"
        }
        val runText = if (solvingFlag.get()) "解算中" else if (calibratingFlag.get()) "校准中" else "空闲"
        binding.tvStatus.text = buildString {
            append("实际采样频率：%.2f Hz（设备传感器：%s / %s）\n".format(collector.actualHz, sensor.accelName, sensor.gyroName))
            append("运行时间：%.1f s    状态：%s    校准：%s\n".format(latestSnapshot.timeSec, runText, calibText))
            append("解算模式：%s    初始位置来源：%s\n".format(mode.displayName, positionSource))
            append(gnssStatus)
        }
        binding.tvHeadingSource.text = if (headingAbsolute) {
            "已手动装订绝对初始航向（仅由用户输入给定，传感器无法自主确定真北）。"
        } else {
            "当前为相对航向（零点由装订航向决定），不代表真实地理北向。"
        }
    }

    private fun showMessage(msg: String) {
        binding.tvMessage.text = msg
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        collector.stop()
        gnss.cancel()
        if (solvingFlag.get() || calibratingFlag.get()) {
            solvingFlag.set(false)
            calibratingFlag.set(false)
            calibrating = false
            recorder.flush()
            recorder.stop()
        }
        solveThread.quitSafely()
        super.onDestroy()
    }
}
