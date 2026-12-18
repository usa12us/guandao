# 惯导教学演示 Android APP（InsNavDemo）

用于惯性导航原理教学与课程实验演示的原生 Android 应用：采集手机三轴加速度计和三轴陀螺仪原始数据，完成简化捷联惯导解算（四元数姿态、重力补偿、NED 速度与位置积分、经纬高换算），并实时显示数据、曲线与水平轨迹，支持静止校准、GNSS 初始位置装订与 CSV 导出。

> **定位声明**：本软件仅用于惯性导航原理教学演示，不得用于替代专业船用惯导或高精度导航设备。手机 MEMS 器件存在噪声、零偏和安装误差，纯惯导速度与位置误差会随时间累积。模型忽略地球自转、哥氏项和地球曲率高阶项，不是完整高精度船用惯导算法。

## 一、功能与技术栈

- 语言/技术：Kotlin、XML 布局、ViewBinding、单 `app` 模块，minSdk 26，compileSdk/targetSdk 34，JDK 17，Gradle 8.7，Android Gradle Plugin 8.5.2。
- 运行时不依赖服务器、账号或网络接口；不使用虚假传感器数据。
- 页面为单 Activity 分区布局：实时数据区、实时曲线区、水平轨迹区、初始化与设置区，顶部常驻开始解算 / 停止解算 / 清零重置 / 导出 CSV。
- 图表与轨迹使用 Canvas 自绘（不引入额外图表依赖，构建稳定）。

### 项目结构

```
ins_nav_demo/
├─ .github/workflows/android-build.yml   云端单元测试与 Debug APK 构建
├─ gradlew / gradlew.bat / gradle/wrapper/   Gradle Wrapper（真实有效）
├─ settings.gradle.kts / build.gradle.kts / gradle.properties
└─ app/
   ├─ build.gradle.kts
   └─ src/
      ├─ main/
      │  ├─ AndroidManifest.xml
      │  ├─ java/com/example/insnavdemo/
      │  │  ├─ model/InsModels.kt               IMU 样本、姿态、初始化条件、解算快照
      │  │  ├─ sensor/SensorCollector.kt        SensorManager 采集、实际采样频率
      │  │  ├─ calibration/StaticCalibration.kt 5 秒静止校准（陀螺零偏 + 重力方向）
      │  │  ├─ calibration/StaticDetector.kt    静止检测（ZUPT 判断）
      │  │  ├─ attitude/Quaternion.kt           四元数、旋转矩阵、欧拉角构造
      │  │  ├─ attitude/AttitudeEstimator.kt    姿态更新与欧拉角提取
      │  │  ├─ navigation/SensorFrame.kt        Android 坐标 → 载体系 FRD 唯一变换点
      │  │  ├─ navigation/GeoConverter.kt       NED 位移 → 经纬高（WGS84 切平面近似）
      │  │  ├─ navigation/NavigationEngine.kt   重力补偿、速度/位置积分、ZUPT
      │  │  ├─ navigation/InitialConditionValidator.kt 输入校验
      │  │  ├─ location/GnssLocator.kt          LocationManager 单次定位（仅装订初值）
      │  │  ├─ storage/CsvRecorder.kt           CSV 记录与 SAF 导出
      │  │  └─ ui/MainActivity.kt               界面控制、状态刷新（约 10 Hz）
      │  │  └─ ui/chart/ChartStore.kt           有界环形缓存（曲线/轨迹）
      │  │  └─ ui/chart/ChartView.kt            自绘曲线（图例、单位、刻度）
      │  │  └─ ui/chart/TrajectoryView.kt       自绘北向-东向轨迹（起点/当前点/比例尺）
      │  └─ res/                                中文界面布局、主题、图标
      └─ test/java/com/example/insnavdemo/InsCoreTest.kt   纯 JVM 单元测试
```

## 二、网页云端构建 APK 新手教程（默认方式，无需本机安装任何开发工具）

1. 注册/登录 GitHub，点击右上角 `+` → **New repository**，选择 **Private**（或 Public），仓库名例如 `ins-nav-demo`，不要勾选添加 README，创建仓库。
2. 在仓库页面点击 **uploading an existing file**，把 `ins_nav_demo` 文件夹内的**全部内容**（注意包含隐藏目录 `.github` 和 `gradle/wrapper` 内的文件）拖入上传，提交到 `main` 分支。也可以使用 GitHub Desktop 上传整个文件夹。**不要上传** `local.properties`、签名文件或任何密钥。
3. 打开仓库顶部的 **Actions** 标签页，若提示启用工作流请点击确认。左侧选择 **Android CI Build**，点击 **Run workflow** → 选择 `main` → 再次点击 **Run workflow**。推送代码到 `main/master` 也会自动触发。
4. 等待任务运行（首次需下载 Gradle 与依赖，通常数分钟）。点击进入本次运行，可展开 **Run unit tests**、**Build Debug APK** 查看真实日志；若为红色叉号，说明云端构建失败，请把错误日志反馈给开发者，不要认为已成功。
5. 绿色对勾后，在运行页面底部 **Artifacts** 区域下载 `ins-nav-demo-debug-apk`（zip 压缩包）。
6. 解压后得到 `app-debug.apk`，传到安卓手机（数据线、聊天软件文件传输均可），在手机上点击安装；首次安装需允许“安装未知来源应用”。若被系统拦截，可在“设置 → 安全/应用管理”中允许该文件管理器安装未知应用后重试。
7. 预期 APK 路径为 `app/build/outputs/apk/debug/app-debug.apk`，最终以 Actions Artifacts 实际内容为准。

**说明**：GitHub 账号状态、Actions 可用额度（私有仓库有免费分钟数限制）及网络状况都可能影响云端构建，无法承诺无条件成功；若构建环境镜像或依赖源临时不可用，可稍后重试。

## 三、可选的 Android Studio 本地构建（非必须）

安装 Android Studio（含 Android SDK 34、JDK 17）后，`File → Open` 选择 `ins_nav_demo` 目录，等待 Gradle 同步，然后执行 `./gradlew testDebugUnitTest` 与 `./gradlew assembleDebug`，或直接点击运行按钮安装到真机。

## 四、真机实验步骤

1. 按提示方向**固定手机**：屏幕朝上水平放置，手机顶部指向载体前进方向；一次实验期间不要改变手机相对载体的方向。
2. 打开 APP，确认状态栏显示实际采样频率（目标默认 100 Hz，设备不支持时按实际提供频率显示，不虚报）。
3. 点击 **静止校准（约 5 秒）**，保持手机静止，等待进度条完成并提示陀螺零偏估计结果。
4. 输入初始航向（0°～360°）。若输入 0°，界面明确提示当前为相对航向；任何情况下仅凭加速度计、陀螺仪和单点 GNSS 都无法无误差确定绝对初始航向，手动输入航向只作为航向零点/人工参考。
5. 装订初始位置：手动输入纬度、经度、高度后点击 **手动装订初始条件**；或点击 **从 GNSS 获取初始位置**，授权精确定位权限，等待定位成功后自动填入并标注“初始位置来源：GNSS”（同时显示精度与定位时间）。GNSS 只用于初始位置装订，不会在运行期间持续修正惯导。
6. 选择解算模式（纯惯导演示 / 零速修正辅助），点击 **开始解算**。
7. 观察实时数据区、曲线区（可切换通道组）和轨迹区；运行中不可修改初始条件与模式。
8. 点击 **停止解算**，再点击 **导出 CSV**，通过系统文件选择器保存；成功或失败均有真实提示。
9. 需要重新实验时点击 **清零重置**，重新校准与装订。

## 五、坐标系、公式、单位与简化条件

- **Android 传感器坐标**：x 向右、y 向屏幕顶部、z 垂直屏幕向外。加速度计输出为比力（含重力反作用），静止水平屏幕朝上时约为 (0, 0, +9.8) m/s²；陀螺仪单位 rad/s。
- **载体系 b（FRD）**：x 前、y 右、z 地。在 [SensorFrame.kt](app/src/main/java/com/example/insnavdemo/navigation/SensorFrame.kt) 中统一变换：`f_x^b = a_y`、`f_y^b = a_x`、`f_z^b = -a_z`（陀螺同理）。全工程只在此处交换坐标轴。
- **导航系 n（NED）**：N 北、E 东、D 地；重力矢量 `g^n = (0, 0, +g)`，默认 `g = 9.80665 m/s²`（可配置）。
- **姿态**：四元数 q 表示 `C_b^n`，更新公式 `q_{k+1} = q_k ⊗ Δq(ω_b − b_g, dt)`，每个采样归一化。欧拉角按 ZYX 顺序提取：横滚 Roll、俯仰 Pitch、航向 Heading（统一转换到 0°～360°），并显示相对初始航向变化量。
- **初始对准**：静止比力 f^b=(fx,fy,fz) 估计 `pitch = asin(fx/|f|)`、`roll = atan2(-fy, -fz)`；静止加速度计均值包含重力，只用于初始对准，不当作零偏扣除。
- **重力补偿与积分**：
  - `a^n = C_b^n · (f^b − b_a) + g^n`
  - `v_{k+1} = v_k + 0.5·(a_k + a_{k+1})·dt`
  - `p_{k+1} = p_k + v_k·dt + 0.5·a_{k+1}·dt²`（另含 `0.5·a·dt²` 项）
  - dt 由相邻样本 `event.timestamp` 纳秒差计算；时间戳倒退、dt≤0 或 dt>0.2 s（传感器暂停/长时间无数据）时跳过该次积分并计数，防止速度位置突然跳变。
- **经纬高换算**：WGS84 椭球参数（a=6378137 m，e²=6.69437999014e-3），在初始纬度计算子午圈曲率半径 M 和卯酉圈曲率半径 N：`Δφ = ΔN/(M+h)`、`Δλ = ΔE/((N+h)cosφ)`、`h = h0 − ΔD`。属于小范围当地切平面近似，仅适用于课程实验的短时间小范围运动，不适用于高纬度极区或长航时。
- **简化条件**：忽略地球自转、哥氏加速度、重力随位置变化及地球曲率高阶项；不考虑传感器安装误差标定；纯惯导使用陀螺仪积分全部姿态，未使用加速度计持续修正横滚俯仰（因此不存在“消除了全部航向漂移”的说法）。
- **零速修正（可选辅助模式）**：通过陀螺模值、加速度方差和重力模值偏差判断静止，检测到静止时将速度置零并冻结位置，界面显示“ZUPT 已触发”；不改写原始传感器数据，模式在状态栏明确标注。纯惯导模式不做该修正。

## 六、数据记录与 CSV 字段

每次实验记录逐行写入应用内部存储（不在内存累积），通过系统文件选择器（SAF）导出，单文件上限 100 MB。字段：
`timestamp, raw_ax, raw_ay, raw_az, raw_gx, raw_gy, raw_gz, roll, pitch, heading, nav_an, nav_ae, nav_ad, velocity_n, velocity_e, velocity_d, speed, position_n, position_e, position_d, latitude, longitude, altitude, zupt_status`，并附加 `received_time_ms, elapsed_s, dt_s, mode, heading_delta, timestamp_regression_count, gap_count`。
原始值为 Android 传感器坐标；`roll/pitch/heading` 单位为度，速度 m/s，位移 m，经纬度度，高度 m，`zupt_status` 为 1 表示触发。

## 七、已知限制与说明

- 纯惯导速度与位置误差会随时间累积（尤其航向角漂移不可完全观测）；短时间静止也会缓慢漂移，属正常物理现象。
- GNSS 高度误差较大甚至不可用，不可用时保留原高度输入并提示。
- 不同手机的传感器型号、量程、噪声与采样率差异明显，实际采样频率以界面显示为准。
- 静止时若速度持续快速增加，优先检查安装方向、初始姿态与重力补偿符号（见 `SensorFrame.kt`），不要用随意限幅或强滤波掩盖。
- 云端构建依赖 GitHub Actions 环境与网络，可能因镜像/额度原因失败；本项目未在本机实际编译 APK，所有本地检查仅限静态核查。

## 八、常见问题排查

| 现象 | 排查 |
| --- | --- |
| 无传感器数据 | 确认设备带加速度计和陀螺仪；查看状态栏传感器名称提示；重启应用重试 |
| GNSS 无法定位 | 确认系统定位已开启、已授予精确定位权限，到室外或窗边等待；20 秒超时属正常提示 |
| 曲线不更新 | 需先点击“开始解算”；检查当前通道组；点击“清空”后重新采集 |
| 位置漂移快 | 重新做静止校准；确认按安装方向固定；尝试零速修正辅助模式；检查手机是否明显运动 |
| Actions 构建失败 | 打开失败步骤日志，把红色错误完整反馈；确认上传了 `.github` 与 `gradle/wrapper` 全部文件 |
| APK 安装被拦截 | 允许安装未知来源应用；确认下载的是完整 `app-debug.apk` |
| CSV 导出失败 | 确认已开始过解算并产生记录；重新选择保存位置；查看界面失败原因提示 |
