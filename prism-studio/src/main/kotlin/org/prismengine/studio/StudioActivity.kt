// SPDX-License-Identifier: Apache-2.0
package org.prismengine.studio

import android.app.WallpaperManager
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import kotlinx.serialization.json.*
import org.prismengine.core.*
import org.prismengine.lockscreen.AuroraLockscreenContract
import org.prismengine.runtime.*
import kotlin.math.roundToInt

class StudioActivity : ComponentActivity() {
    private var wallpaperColorsListener: WallpaperManager.OnColorsChangedListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Paint the correct Material 3 surface before Compose draws its first frame. Without this
        // the window background of a dark-mode launch flashes white (the old Light-only theme).
        window.setBackgroundDrawable(ColorDrawable(initialWindowBackground()))
        enableEdgeToEdge()
        registerWallpaperColorsListener()
        val model = ViewModelProvider(this)[StudioModel::class.java]
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            Studio(model, state)
        }
    }

    override fun onDestroy() {
        unregisterWallpaperColorsListener()
        super.onDestroy()
    }

    /** Official Compose M3E light (`Neutral98`) / dark (`Neutral6`) surfaces. */
    private fun initialWindowBackground(): Int {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        return if (night) 0xFF141218.toInt() else 0xFFFEF7FF.toInt()
    }

    /**
     * Monet lives in the wallpaper palette. Registering here makes Studio re-resolve Monet as soon
     * as the user changes wallpaper, instead of waiting for a process restart, so `Dynamic` themes
     * always show the current system colours.
     */
    private fun registerWallpaperColorsListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val manager = getSystemService(WallpaperManager::class.java) ?: return
        val listener = WallpaperManager.OnColorsChangedListener { _, which ->
            if (which and WallpaperManager.FLAG_SYSTEM != 0 && !isFinishing && !isDestroyed) {
                recreate()
            }
        }
        runCatching {
            // Platform API only exposes the Handler overload (not the Executor one).
            manager.addOnColorsChangedListener(listener, Handler(Looper.getMainLooper()))
            wallpaperColorsListener = listener
        }
    }

    private fun unregisterWallpaperColorsListener() {
        val listener = wallpaperColorsListener ?: return
        wallpaperColorsListener = null
        runCatching {
            getSystemService(WallpaperManager::class.java)
                ?.removeOnColorsChangedListener(listener)
        }
    }
}

@Composable
private fun Studio(model: StudioModel, state: StudioState) {
    val snapshot = state.snapshot
    val active = snapshot.pack
    val name = active?.manifest?.name ?: "MD3 Expressive"
    val id = active?.manifest?.id ?: BaselineMd3eArchetype.ID
    val context = LocalContext.current
    val packageName = context.packageName
    val archetype = remember(active, packageName) { snapshot.archetype(packageName) }
    var selected by rememberSaveable { mutableStateOf(model.section) }
    var overlay by remember { mutableStateOf<PrismOverlay?>(null) }
    val dismiss: () -> Unit = remember { { overlay = null } }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.import(uri)
    }
    val pickMixDonor = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.loadMixDonor(uri)
    }
    val pickSystemIcons = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importSystemIcons(uri)
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) model.export(uri)
    }
    val importAction = PrismNode.Action(
        NodeLabel("import", "导入 .prism / .mtz", "支持 Prism 包与小米明文主题", "↧"),
        { import.launch(arrayOf("*/*")) }, enabled = state.ready,
    )
    val exportAction = PrismNode.Action(
        NodeLabel("export", "导出 .prism", "保存当前主题包", "↥"),
        { export.launch("$id.prism") }, enabled = state.ready,
    )
    val lockscreenStudioAction = PrismNode.Action(
        NodeLabel("lockscreen-studio", "锁屏画廊 · Lockscreen Studio", "时钟、液态玻璃、4 槽位小组件、自定义签名与边缘光效", "✦"),
        {
            runCatching {
                context.startActivity(AuroraLockscreenContract.createStudioIntent())
            }
        },
        liveTile = LiveTileMeta(TileSpan.Banner),
    )
    val diagnostic = snapshot.diagnostic
    val themes = PrismSection("themes", "主题", "◇", listOf(
        PrismCollection("active", "当前主题", buildList {
            add(PrismNode.Metric(NodeLabel("active", "正在使用", icon = "◈"), name, LiveTileMeta(TileSpan.Banner)))
            add(lockscreenStudioAction)
            if (diagnostic != null) add(PrismNode.Action(NodeLabel("diagnostic", "已回退至默认主题", "查看错误报告", "﹗"),
                { overlay = PrismOverlay.Dialog("主题无法加载", diagnostic, dismiss) }, liveTile = LiveTileMeta(TileSpan.Banner)))
            state.importReport?.let { report ->
                add(PrismNode.Action(
                    NodeLabel("mtz-report", "查看小米主题转换报告", "已映射应用与未映射项", "▤"),
                    { overlay = PrismOverlay.Dialog("小米主题转换报告", report, dismiss) },
                    liveTile = LiveTileMeta(TileSpan.Banner),
                ))
            }
            state.message?.let { message ->
                add(PrismNode.Metric(NodeLabel("status", "最近操作"), message, LiveTileMeta(TileSpan.Wide)))
            }
        }),
        PrismCollection(
            "files",
            "主题包",
            listOf(
                PrismNode.Action(
                    NodeLabel("bundled-nekoha", "猫羽雫 · Nekoha Shizuku", "一键应用内置全通道 Prism 主题", "✦"),
                    { model.applyBundledNekoha() },
                    enabled = state.ready,
                ),
                PrismNode.Action(
                    NodeLabel("bundled-win10-metro", "Windows 10 Mobile · Metro", "0dp 锐利瓷贴 · 3D 按压倾斜 · 0 模糊操作中心", "⊞"),
                    { model.applyBundledWin10Metro() },
                    enabled = state.ready,
                ),
                PrismNode.Action(
                    NodeLabel("bundled-coloros-glass", "ColorOS · 真液态玻璃", "4 列控制中心 · 主题内置 HyperLight AGSL 折射", "◈"),
                    { model.applyBundledColorOsLiquidGlass() },
                    enabled = state.ready,
                ),
                importAction,
                exportAction,
            ),
            CollectionRole.Commands,
        ),
        PrismCollection("system-icons", "系统图标", buildList {
            val iconSpec = active?.systemTheme?.icons
            add(PrismNode.Action(
                NodeLabel("sys-icons-import", "导入系统图标包", "ZIP：system/<包名>/<图标>.png · launcher/<包名>.png", "↧"),
                { pickSystemIcons.launch(arrayOf("*/*")) },
                enabled = state.ready,
            ))
            if (iconSpec != null) {
                add(PrismNode.Metric(
                    NodeLabel("sys-icons-count", "已启用", "系统全局图标覆盖", "◈"),
                    "系统 ${iconSpec.system.size} · 桌面 ${iconSpec.launcher.size}",
                ))
                add(PrismNode.Action(
                    NodeLabel("sys-icons-clear", "恢复原生图标", "移除系统全局图标覆盖", "↺"),
                    { model.clearSystemIcons() },
                ))
            }
        }, CollectionRole.Commands),
        PrismCollection("mix", "单项混搭", buildList {
            add(PrismNode.Action(
                NodeLabel("mix-donor", "读取混搭来源", state.mixDonor?.manifest?.name ?: "选择 .prism 文件"),
                invoke = { pickMixDonor.launch(arrayOf("*/*")) },
                enabled = state.ready,
            ))
            val sources = buildList {
                add(MixSource.Default to "MD3 Expressive")
                state.mixDonor?.let { add(MixSource.Imported to it.manifest.name) }
            }
            ThemeComponent.entries.forEach { component ->
                val name = componentLabel(component)
                add(PrismNode.Action(
                    NodeLabel("mix-${component.name.lowercase()}", name, "选择这一项的来源"),
                    invoke = {
                        overlay = PrismOverlay.Menu(
                            "选择${name}来源",
                            sources.map { (source, title) ->
                                PrismNode.Action(
                                    NodeLabel(source.name.lowercase(), title),
                                    invoke = {
                                        dismiss()
                                        model.mix(component, source)
                                    },
                                )
                            },
                            dismiss,
                        )
                    },
                    enabled = state.ready,
                ))
            }
        }),
    ))
    val editor = PrismSection("author", "属性", "≡", authorCollections(active, model, dismiss) { overlay = it })
    val optics = PrismSection("optics", "玻璃与动画", "✦", glassAndMotionCollections(state, model))
    val lab = experienceSection(dismiss) { overlay = it }
    PrismHost(
        PrismShell(
            "Prism Studio", listOf(themes, optics, editor, lab), selected,
            { selected = it; model.section = it },
            commands = buildList {
                add(importAction)
                add(exportAction)
                if (diagnostic != null || active?.manifest?.id != BaselineMd3eArchetype.ID) {
                    add(PrismNode.Action(NodeLabel("reset-theme", "恢复默认 MD3 Expressive"), model::baseline))
                }
            },
            overlay = overlay,
        ),
        archetype = archetype,
        resourceLoader = { name -> active?.resource(name) },
    )
}

private fun glassAndMotionCollections(state: StudioState, model: StudioModel): List<PrismCollection> {
    val g = state.glass
    val fc = state.motion.fluidClock
    val vp = state.volumePanel
    val pm = state.powerMenu
    val bb = state.batteryBar
    val cr = state.cutoutRing
    val db = state.dynamicBar
    return listOf(
        PrismCollection("glass-master", "Kyant0 液态玻璃 · 作用域", listOf(
            PrismNode.Toggle(NodeLabel("glass-enabled", "启用全局液态玻璃", "统一 Kyant0 光学内核，关闭后全系统恢复默认"), g.enabled, { v ->
                model.updateGlass { it.copy(enabled = v) }
            }),
            PrismNode.Toggle(NodeLabel("glass-lock", "锁屏时钟字形玻璃", "仅字形本身为液态玻璃，无背板"), g.lock, { v ->
                model.updateGlass { it.copy(lock = v) }
            }, enabled = g.enabled),
            PrismNode.Toggle(NodeLabel("glass-qs", "控制中心 QS 玻璃", "硬件高斯模糊 + 透镜折射"), g.qs, { v ->
                model.updateGlass { it.copy(qs = v) }
            }, enabled = g.enabled),
            PrismNode.Toggle(NodeLabel("glass-volume", "音量面板液态玻璃", "ColorOS / 卡片 / 胶囊音量条玻璃光学"), g.volumePanel, { v ->
                model.updateGlass { it.copy(volumePanel = v) }
            }, enabled = g.enabled),
            PrismNode.Toggle(NodeLabel("glass-power", "电源菜单液态玻璃", "自定义网格电源菜单与磁贴玻璃光学"), g.powerMenu, { v ->
                model.updateGlass { it.copy(powerMenu = v) }
            }, enabled = g.enabled),
            PrismNode.Toggle(NodeLabel("glass-dynamicbar", "动态栏液态玻璃", "灵动胶囊与展开卡片 Prism 玻璃光学"), g.dynamicBar, { v ->
                model.updateGlass { it.copy(dynamicBar = v) }
            }, enabled = g.enabled),
            PrismNode.Toggle(NodeLabel("glass-search", "桌面搜索栏玻璃", "Home 与 All Apps 搜索栏"), g.launcherSearch, { v ->
                model.updateGlass { it.copy(launcherSearch = v) }
            }, enabled = g.enabled),
            PrismNode.Toggle(NodeLabel("glass-dock", "最近任务 Dock 玻璃", "替换假边框为真透镜折射"), g.recentsDock, { v ->
                model.updateGlass { it.copy(recentsDock = v) }
            }, enabled = g.enabled),
            PrismNode.Toggle(NodeLabel("glass-ui", "Prism 悬浮胶囊玻璃", "Studio 与 Prism 应用浮动底栏"), g.prismUi, { v ->
                model.updateGlass { it.copy(prismUi = v) }
            }, enabled = g.enabled),
        )),
        PrismCollection("glass-optics", "Kyant0 液态玻璃 · 光学调参", listOf(
            PrismNode.Slider(NodeLabel("glass-blur", "后景高斯模糊", "玻璃背后的真实模糊半径"), g.blurRadiusDp, 0f..36f, { v ->
                model.updateGlass { it.copy(blurRadiusDp = v.roundToInt().toFloat()) }
            }, " dp", steps = 35, enabled = g.enabled),
            PrismNode.Slider(NodeLabel("glass-refract", "折射强度", "边缘与内部凸透镜偏折幅度"), g.refraction, 0f..1f, { v ->
                model.updateGlass { it.copy(refraction = (v * 100f).roundToInt() / 100f) }
            }, "", steps = 19, enabled = g.enabled),
            PrismNode.Slider(NodeLabel("glass-height", "透镜厚度", "边缘折射过渡带宽度"), g.refractionHeightDp, 8f..56f, { v ->
                model.updateGlass { it.copy(refractionHeightDp = v.roundToInt().toFloat()) }
            }, " dp", steps = 23, enabled = g.enabled),
            PrismNode.Slider(NodeLabel("glass-depth", "内部透镜曲率", "玻璃中央到边缘的连续深度弯折"), g.depthEffect, 0f..1f, { v ->
                model.updateGlass { it.copy(depthEffect = (v * 100f).roundToInt() / 100f) }
            }, "", steps = 19, enabled = g.enabled),
            PrismNode.Slider(NodeLabel("glass-chroma", "7 波段光谱色散", "棱镜彩虹色散强度"), g.chromatic, 0f..0.30f, { v ->
                model.updateGlass { it.copy(chromatic = (v * 100f).roundToInt() / 100f) }
            }, "", steps = 29, enabled = g.enabled),
            PrismNode.Slider(NodeLabel("glass-rim", "方向性 Fresnel 高光", "受光侧边缘高光强度"), g.edgeHighlight, 0f..1f, { v ->
                model.updateGlass { it.copy(edgeHighlight = (v * 100f).roundToInt() / 100f) }
            }, "", steps = 19, enabled = g.enabled),
            PrismNode.Slider(NodeLabel("glass-angle", "受光方向角", "235° 为经典左上受光"), g.lightAngleDeg, 0f..360f, { v ->
                model.updateGlass { it.copy(lightAngleDeg = (v / 5f).roundToInt() * 5f) }
            }, "°", steps = 71, enabled = g.enabled),
            PrismNode.Slider(NodeLabel("glass-sat", "通透饱和度", "玻璃透射色彩鲜活度"), g.saturation, 0.8f..1.8f, { v ->
                model.updateGlass { it.copy(saturation = (v * 20f).roundToInt() / 20f) }
            }, "x", steps = 19, enabled = g.enabled),
            PrismNode.Slider(NodeLabel("glass-corner", "容器圆角", "QS 与卡片容器圆角"), g.cornerRadiusDp, 0f..44f, { v ->
                model.updateGlass { it.copy(cornerRadiusDp = v.roundToInt().toFloat()) }
            }, " dp", steps = 21, enabled = g.enabled),
        )),
        PrismCollection("glass-presets", "液态玻璃预设", listOf(
            PrismNode.Action(NodeLabel("preset-clear", "通透微雾", "blur 8dp · 折射 0.34 · 色散 0.08"), {
                model.updateGlass { it.copy(enabled = true, blurRadiusDp = 8f, refraction = 0.34f, chromatic = 0.08f, edgeHighlight = 0.36f, saturation = 1.22f) }
            }),
            PrismNode.Action(NodeLabel("preset-ios26", "经典液态", "blur 14dp · 折射 0.42 · 色散 0.10"), {
                model.updateGlass { it.copy(enabled = true, blurRadiusDp = 14f, refraction = 0.42f, chromatic = 0.10f, edgeHighlight = 0.40f, saturation = 1.25f) }
            }),
            PrismNode.Action(NodeLabel("preset-frosted", "浓雾柔光", "blur 24dp · 折射 0.28 · 色散 0.05"), {
                model.updateGlass { it.copy(enabled = true, blurRadiusDp = 24f, refraction = 0.28f, chromatic = 0.05f, edgeHighlight = 0.28f, saturation = 1.12f) }
            }),
            PrismNode.Action(NodeLabel("preset-reset-glass", "恢复玻璃默认", icon = "↺"), model::resetGlass),
        ), CollectionRole.Commands),
        PrismCollection("fluid-clock", "仿 ColorOS 连贯时钟动画", listOf(
            PrismNode.Toggle(NodeLabel("fc-enabled", "启用连贯解锁时钟动画", "锁屏上滑跟手形变并飞入桌面落点"), fc.enabled, { v ->
                model.updateFluidClock { it.copy(enabled = v) }
            }),
            PrismNode.Toggle(NodeLabel("fc-digits", "FluidDigits 流体拉伸数字", "默认表盘下启用连续可变高度数字"), fc.useFluidDigits, { v ->
                model.updateFluidClock { it.copy(useFluidDigits = v) }
            }, enabled = fc.enabled),
            PrismNode.Toggle(NodeLabel("fc-glass", "流体数字联动字形液态玻璃", "上滑形变全程保持字形玻璃折射"), fc.glassDigits, { v ->
                model.updateFluidClock { it.copy(glassDigits = v) }
            }, enabled = fc.enabled && g.enabled && g.lock),
            PrismNode.Slider(NodeLabel("fc-follow", "上滑跟手比例", "解锁前时钟随手指提前位移与形变比例"), fc.followHandFactor, 0f..0.6f, { v ->
                model.updateFluidClock { it.copy(followHandFactor = (v * 50f).roundToInt() / 50f) }
            }, "", steps = 29, enabled = fc.enabled),
            PrismNode.Slider(NodeLabel("fc-resp", "飞入弹簧响应", "越小越干脆，越大越舒缓"), fc.clockResponse, 0.2f..0.8f, { v ->
                model.updateFluidClock { it.copy(clockResponse = (v * 50f).roundToInt() / 50f) }
            }, " s", steps = 29, enabled = fc.enabled),
            PrismNode.Slider(NodeLabel("fc-damp", "飞入弹簧阻尼", "1.0 无过冲，0.75 带轻微回弹"), fc.clockDamping, 0.65f..1.0f, { v ->
                model.updateFluidClock { it.copy(clockDamping = (v * 100f).roundToInt() / 100f) }
            }, "", steps = 34, enabled = fc.enabled),
            PrismNode.Slider(NodeLabel("fc-large", "锁屏大时钟拉伸高度", "FluidDigits 纵横比参数"), fc.largeStretch, 150f..800f, { v ->
                model.updateFluidClock { it.copy(largeStretch = (v / 10f).roundToInt() * 10f) }
            }, "", steps = 64, enabled = fc.enabled && fc.useFluidDigits),
            PrismNode.Slider(NodeLabel("fc-home", "桌面时钟拉伸高度", "落地桌面后的数字高度"), fc.homeStretch, 100f..600f, { v ->
                model.updateFluidClock { it.copy(homeStretch = (v / 10f).roundToInt() * 10f) }
            }, "", steps = 49, enabled = fc.enabled && fc.useFluidDigits),
            PrismNode.Action(NodeLabel("fc-reset", "恢复连贯时钟默认", icon = "↺"), model::resetFluidClock),
        )),
        PrismCollection("prism-volume-panel", "音量面板 · Prism 默认预设", listOf(
            PrismNode.Choice(
                NodeLabel("vp-style", "默认音量面板样式", "未在系统设置覆写时随当前 Prism 主题生效"),
                listOf("原生 AOSP", "Expandable 胶囊", "One UI 卡片", "MyUI 极简", "ColorOS 液态条"),
                vp.style.coerceIn(0, 4),
                { idx -> model.updateVolumePanel { it.copy(style = idx) } },
            ),
            PrismNode.Toggle(NodeLabel("vp-glass", "音量面板启用 Prism 玻璃"), vp.useGlass, { v ->
                model.updateVolumePanel { it.copy(useGlass = v) }
            }),
            PrismNode.Slider(NodeLabel("vp-corner", "自定义圆角", "0 为遵循样式默认"), vp.cornerRadiusDp.toFloat(), 0f..36f, { v ->
                model.updateVolumePanel { it.copy(cornerRadiusDp = v.roundToInt()) }
            }, " dp", steps = 35),
            PrismNode.Toggle(NodeLabel("vp-cos-slim", "ColorOS 连按贴边收缩"), vp.cosSlimAnimation, { v ->
                model.updateVolumePanel { it.copy(cosSlimAnimation = v) }
            }),
            PrismNode.Toggle(NodeLabel("vp-cos-widen", "ColorOS 拖动弹性加宽"), vp.cosTouchWiden, { v ->
                model.updateVolumePanel { it.copy(cosTouchWiden = v) }
            }),
            PrismNode.Action(NodeLabel("vp-reset", "恢复音量面板默认", icon = "↺"), model::resetVolumePanel),
        )),
        PrismCollection("prism-power-menu", "电源菜单 · Prism 默认预设", listOf(
            PrismNode.Toggle(NodeLabel("pm-compose", "启用自定义网格电源菜单", "关闭则使用原生 AOSP 电源菜单"), pm.useComposeDialog, { v ->
                model.updatePowerMenu { it.copy(useComposeDialog = v) }
            }),
            PrismNode.Choice(
                NodeLabel("pm-style", "电源菜单视觉风格"),
                listOf("Prism 液态玻璃", "MD3 Expressive", "极简描边"),
                pm.visualStyle.coerceIn(0, 2),
                { idx -> model.updatePowerMenu { it.copy(visualStyle = idx) } },
                enabled = pm.useComposeDialog,
            ),
            PrismNode.Slider(NodeLabel("pm-cols", "网格列数"), pm.columns.toFloat(), 2f..4f, { v ->
                model.updatePowerMenu { it.copy(columns = v.roundToInt().coerceIn(2, 4)) }
            }, " 列", steps = 1, enabled = pm.useComposeDialog),
            PrismNode.Slider(NodeLabel("pm-corner", "容器圆角"), pm.cornerRadiusDp.toFloat(), 8f..36f, { v ->
                model.updatePowerMenu { it.copy(cornerRadiusDp = v.roundToInt()) }
            }, " dp", steps = 27, enabled = pm.useComposeDialog),
            PrismNode.Slider(NodeLabel("pm-dim", "背景遮罩浓度"), (pm.dimAlpha * 100f), 0f..85f, { v ->
                model.updatePowerMenu { it.copy(dimAlpha = (v.roundToInt() / 100f).coerceIn(0f, 0.85f)) }
            }, "%", steps = 16, enabled = pm.useComposeDialog),
            PrismNode.Toggle(NodeLabel("pm-slide", "关机与重启滑动确认"), pm.slideToConfirm, { v ->
                model.updatePowerMenu { it.copy(slideToConfirm = v) }
            }, enabled = pm.useComposeDialog),
            PrismNode.Toggle(NodeLabel("pm-edit", "显示就地排版编辑按钮"), pm.showEditButton, { v ->
                model.updatePowerMenu { it.copy(showEditButton = v) }
            }, enabled = pm.useComposeDialog),
            PrismNode.Action(NodeLabel("pm-reset", "恢复电源菜单默认", icon = "↺"), model::resetPowerMenu),
        )),
        PrismCollection("prism-batterybar", "顶部电量指示条 · Prism 联动", listOf(
            PrismNode.Toggle(NodeLabel("bb-enable", "Prism 接管顶部电量条", "开启后由当前 Prism 主题控制顶部电量条"), bb.enabled == true, { v ->
                model.updateBatteryBar { it.copy(enabled = v) }
            }),
            PrismNode.Slider(NodeLabel("bb-thick", "电量条粗细"), (bb.thicknessDp ?: 2).toFloat(), 1f..6f, { v ->
                model.updateBatteryBar { it.copy(thicknessDp = v.roundToInt()) }
            }, " dp", steps = 4),
            PrismNode.Choice(
                NodeLabel("bb-style", "电量条对齐样式"),
                listOf("常规左对齐", "居中对称", "反向右对齐"),
                (bb.style ?: 0).coerceIn(0, 2),
                { idx -> model.updateBatteryBar { it.copy(style = idx) } },
            ),
            PrismNode.Toggle(NodeLabel("bb-grad", "启用渐变配色"), bb.useGradient == true, { v ->
                model.updateBatteryBar { it.copy(useGradient = v) }
            }),
            PrismNode.Toggle(NodeLabel("bb-anim", "充电流光动画"), bb.animate != false, { v ->
                model.updateBatteryBar { it.copy(animate = v) }
            }),
            PrismNode.Action(NodeLabel("bb-reset", "恢复电量条随系统设置", icon = "↺"), model::resetBatteryBar),
        )),
        PrismCollection("prism-cutoutring", "镜头环 (Cutout Ring) · Prism 联动", listOf(
            PrismNode.Toggle(NodeLabel("cr-enable", "Prism 接管镜头环", "由当前主题统一控制镜头环开关与光效"), cr.enabled == true, { v ->
                model.updateCutoutRing { it.copy(enabled = v) }
            }),
            PrismNode.Choice(
                NodeLabel("cr-colormode", "主环配色模式"),
                listOf("跟随系统强调色", "彩虹渐变", "自定义颜色"),
                (cr.colorMode ?: 0).coerceIn(0, 2),
                { idx -> model.updateCutoutRing { it.copy(colorMode = idx) } },
            ),
            PrismNode.Slider(NodeLabel("cr-opacity", "镜头环不透明度"), (cr.opacity ?: 90).toFloat(), 10f..100f, { v ->
                model.updateCutoutRing { it.copy(opacity = v.roundToInt()) }
            }, "%", steps = 17),
            PrismNode.Slider(NodeLabel("cr-stroke", "环线宽度"), ((cr.strokeWidthDp10 ?: 20) / 10f), 0.5f..8.0f, { v ->
                model.updateCutoutRing { it.copy(strokeWidthDp10 = (v * 10f).roundToInt()) }
            }, " dp", steps = 14),
            PrismNode.Toggle(NodeLabel("cr-glow", "外发光光晕"), cr.glowEnabled == true, { v ->
                model.updateCutoutRing { it.copy(glowEnabled = v) }
            }),
            PrismNode.Toggle(NodeLabel("cr-battery", "常驻电量环"), cr.batteryRingEnabled == true, { v ->
                model.updateCutoutRing { it.copy(batteryRingEnabled = v) }
            }),
            PrismNode.Toggle(NodeLabel("cr-music", "音乐进度环"), cr.musicRingEnabled == true, { v ->
                model.updateCutoutRing { it.copy(musicRingEnabled = v) }
            }),
            PrismNode.Action(NodeLabel("cr-reset", "恢复镜头环随系统设置", icon = "↺"), model::resetCutoutRing),
        )),
        PrismCollection("prism-dynamicbar", "动态栏 (Dynamic Bar) · Prism 联动", listOf(
            PrismNode.Toggle(NodeLabel("db-enable", "Prism 接管动态栏", "由当前主题统一控制动态栏与卡片外观"), db.enabled == true, { v ->
                model.updateDynamicBar { it.copy(enabled = v) }
            }),
            PrismNode.Choice(
                NodeLabel("db-cardstyle", "展开卡片材质"),
                listOf("磨砂玻璃", "通知栏色调", "深邃纯黑", "Prism 液态玻璃"),
                (db.cardStyle ?: 3).coerceIn(0, 3),
                { idx -> model.updateDynamicBar { it.copy(cardStyle = idx) } },
            ),
            PrismNode.Toggle(NodeLabel("db-morph", "胶囊形变过渡动画"), db.chipMorph != false, { v ->
                model.updateDynamicBar { it.copy(chipMorph = v) }
            }),
            PrismNode.Toggle(NodeLabel("db-center", "居中挖孔灵动岛模式"), db.centerIsland == true, { v ->
                model.updateDynamicBar { it.copy(centerIsland = v) }
            }),
            PrismNode.Toggle(NodeLabel("db-haptics", "动态栏触感反馈"), db.haptics != false, { v ->
                model.updateDynamicBar { it.copy(haptics = v) }
            }),
            PrismNode.Action(NodeLabel("db-reset", "恢复动态栏随系统设置", icon = "↺"), model::resetDynamicBar),
        )),
    )
}

private fun authorCollections(
    pack: PrismPack?, model: StudioModel, dismiss: () -> Unit, show: (PrismOverlay) -> Unit,
): List<PrismCollection> {
    if (pack == null || pack.properties.isEmpty()) return listOf(
        PrismCollection("empty", null, listOf(
            PrismNode.Metric(NodeLabel("status", "该主题未声明可编辑属性"), "导入带 properties.json 的 .prism 包后可在此编辑。", LiveTileMeta(TileSpan.Banner)),
        )),
    )
    val packId = pack.manifest.id
    return pack.properties.groupBy { it.group.orEmpty() }.map { (group, properties) ->
        PrismCollection("group/$group", group.ifBlank { null }, buildList {
            for (property in properties) {
                val current = pack.value(property.id)
                val enabled = pack.enabled(property.id)
                val label = NodeLabel(property.id, property.label)
                fun update(value: JsonPrimitive) = model.edit(packId, property.id, value)
                add(when (property.type) {
                    PropertyType.Toggle -> PrismNode.Toggle(label, current.boolean, { update(JsonPrimitive(it)) }, enabled = enabled)
                    PropertyType.Choice -> PrismNode.Choice(
                        label, property.options.map { it.content }, property.options.indexOf(current),
                        { update(property.options[it]) }, enabled,
                    )
                    PropertyType.Number, PropertyType.Integer -> {
                        val start = requireNotNull(property.min)
                        val step = requireNotNull(property.step)
                        val end = requireNotNull(property.max)
                        val count = ((end - start) / step).roundToInt()
                        PrismNode.Slider(
                            label, current.float, start.toFloat()..end.toFloat(),
                            { value ->
                                val adjusted = start + (((value - start) / step).roundToInt() * step)
                                update(if (property.type == PropertyType.Integer) JsonPrimitive(adjusted.roundToInt()) else JsonPrimitive(adjusted))
                            },
                            property.unit.orEmpty(), steps = (count - 1).coerceAtLeast(0), enabled = enabled,
                        )
                    }
                    PropertyType.Text, PropertyType.Color -> PrismNode.Action(
                        label, invoke = {
                            show(PrismOverlay.TextInput(property.label, current.content, {
                                update(JsonPrimitive(it)); dismiss()
                            }, dismiss))
                        }, value = current.content, enabled = enabled,
                        liveTile = LiveTileMeta(TileSpan.Banner),
                    )
                })
                if (current != property.default) add(PrismNode.Action(
                    NodeLabel("${property.id}/reset", "复位 ${property.label}", icon = "↺"),
                    { model.edit(packId, property.id, null) }, enabled = enabled, liveTile = LiveTileMeta(TileSpan.Square),
                ))
            }
        })
    }
}

@Composable
private fun experienceSection(dismiss: () -> Unit, show: (PrismOverlay) -> Unit): PrismSection {
    var power by rememberSaveable { mutableStateOf(false) }
    var level by rememberSaveable { mutableFloatStateOf(42f) }
    var mode by rememberSaveable { mutableIntStateOf(0) }
    val channels = remember { mutableStateMapOf<String, Boolean>() }
    val modes = remember { listOf("均衡", "节能", "高性能") }
    return PrismSection("experience", "体验", "◎", listOf(
        PrismCollection("controls", "设备控制", listOf(
            PrismNode.Toggle(
                NodeLabel("power", "网络", icon = "⌁"), power, { power = it },
                LiveTileMeta(TileSpan.Square, if (power) "866 Mbps" else "未连接"),
                onSecondaryDetail = { show(PrismOverlay.Dialog("网络", if (power) "连接速率 866 Mbps" else "网络未连接", dismiss)) },
            ),
            PrismNode.Action(
                NodeLabel("scene", "情景控制", icon = "◫"),
                {
                    show(PrismOverlay.Sheet("情景控制", PrismCollection("sheet", null, listOf(
                        PrismNode.Action(NodeLabel("quiet", "应用节能", icon = "☾"), { mode = 1; level = 25f; dismiss() },
                            liveTile = LiveTileMeta(TileSpan.Banner)),
                        PrismNode.Action(NodeLabel("boost", "应用高性能", icon = "↗"), { mode = 2; level = 90f; dismiss() },
                            liveTile = LiveTileMeta(TileSpan.Banner)),
                    )), dismiss))
                }, liveTile = LiveTileMeta(TileSpan.Square),
            ),
            PrismNode.Slider(NodeLabel("level", "信号增益", "水平拖动调节", "◐"),
                level, 0f..100f, { level = it }, "%"),
            PrismNode.Choice(NodeLabel("mode", "设备模式", icon = "≋"), modes, mode, { mode = it }),
            PrismNode.Metric(NodeLabel("rate", "链路速率", icon = "↗"), if (power) "866 Mbps" else "0 Mbps",
                LiveTileMeta(TileSpan.Square, "信号增益 ${level.roundToInt()}%")),
            PrismNode.Toggle(NodeLabel("mute", "静音", icon = null), channels["mute"] == true,
                { channels["mute"] = it }, LiveTileMeta(TileSpan.Unit)),
            PrismNode.Toggle(NodeLabel("sync", "同步", icon = null), channels["sync"] == true,
                { channels["sync"] = it }, LiveTileMeta(TileSpan.Unit)),
            PrismNode.Action(
                NodeLabel("inspect", "查看状态", icon = "ⓘ"),
                { show(PrismOverlay.Dialog("设备状态", "${modes[mode]} · 信号增益 ${level.roundToInt()}%", dismiss)) },
                liveTile = LiveTileMeta(TileSpan.Wide),
            ),
        )),
    ) + listOf("客厅", "工作间", "卧室", "阳台", "门厅", "储藏间", "庭院", "车库").mapIndexed { room, title ->
        PrismCollection("profile/$room", title, listOf("主灯", "感应灯", "夜灯", "插座").mapIndexed { index, item ->
            val id = "$room/$index"
            PrismNode.Toggle(NodeLabel(id, item, icon = "◉"), channels[id] == true, { channels[id] = it },
                LiveTileMeta(TileSpan.Square))
        })
    })
}
