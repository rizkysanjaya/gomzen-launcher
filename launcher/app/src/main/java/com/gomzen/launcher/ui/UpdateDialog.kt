/*
 * Header Doc:
 * - Purpose: Hand-crafted Light/Dark Niagara tonal scrollable modal dialog for checking GitHub release updates; downloads & installs in-app on full edition and opens the GitHub release page in the browser on bank-safe lite edition.
 * - Used by: HomeActivity (opened from SettingsSheetView "Check for updates" row).
 * - Dependencies: BuildConfig, UpdateRepository, UpdateCheckResult, ReleaseInfo, WallpaperTheme, UiTheme, UiDimensions, LauncherFonts, NiagaraChrome, NiagaraIcons, NiagaraMotion, strings.xml, kotlinx.coroutines.
 * - Public entries: UpdateDialog.show.
 * - Side effects: Displays a modal Dialog with enter animation, runs cancellable update-check and (full flavor) APK-download coroutines on the supplied CoroutineScope, updates progress on the UI thread, dispatches browser release-page or unknown-sources/install Intents via onLaunchIntent, and cancels active jobs on dismiss.
 */
package com.gomzen.launcher.ui

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.gomzen.launcher.BuildConfig
import com.gomzen.launcher.R
import com.gomzen.launcher.update.ReleaseInfo
import com.gomzen.launcher.update.UpdateCheckResult
import com.gomzen.launcher.update.UpdateRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

object UpdateDialog {

    fun show(
        context: Context,
        scope: CoroutineScope,
        updateRepository: UpdateRepository,
        palette: WallpaperTheme.Palette,
        onLaunchIntent: (Intent) -> Unit,
        onDismiss: () -> Unit = {},
    ): Dialog {
        val ui = palette.ui
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = NiagaraChrome.surfaceCardDrawable(ui, 26, context)
            setPadding(context.dp(22), context.dp(22), context.dp(22), context.dp(18))
        }

        // Header with REFRESH badge + title + subtle close circle
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val badge = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(ui.accentContainer)
                cornerRadius = context.dpFloat(11)
            }
            layoutParams = LinearLayout.LayoutParams(context.dp(34), context.dp(34)).apply {
                marginEnd = context.dp(12)
            }
            addView(
                ImageView(context).apply {
                    setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.REFRESH, ui.accent))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                },
                FrameLayout.LayoutParams(context.dp(18), context.dp(18), Gravity.CENTER),
            )
        }
        val titleView = TextView(context).apply {
            setText(R.string.update_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = LauncherFonts.ui(context)
            setTextColor(ui.onSurface)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeIconBtn = NiagaraChrome.buildIconCircleButton(
            ctx = context,
            kind = NiagaraIcons.Kind.CLOSE,
            ui = ui,
            sizeDp = 32,
            iconDp = 15,
        ) {
            if (dialog.isShowing) dialog.dismiss()
        }.apply {
            contentDescription = context.getString(R.string.action_close_desc)
        }
        header.addView(badge)
        header.addView(titleView)
        header.addView(closeIconBtn)
        card.addView(header)

        val bodyBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(16)
            }
        }
        card.addView(bodyBox)

        val actionsBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(18)
            }
        }
        card.addView(actionsBox)

        var activeJob: Job? = null
        var downloadToken = 0

        fun clearContainers(verticalActions: Boolean = false) {
            bodyBox.removeAllViews()
            actionsBox.removeAllViews()
            actionsBox.orientation = if (verticalActions) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            actionsBox.gravity = if (verticalActions) Gravity.END else (Gravity.END or Gravity.CENTER_VERTICAL)
        }

        fun horizontalActionLp(marginEndDp: Int = 0) = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginEnd = context.dp(marginEndDp)
        }

        fun verticalActionLp(topMarginDp: Int = 0) = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = context.dp(topMarginDp)
        }

        lateinit var startCheck: () -> Unit
        lateinit var showUpdateAvailable: (ReleaseInfo) -> Unit
        lateinit var startDownload: (ReleaseInfo) -> Unit

        fun showUpToDate(currentVersion: String) {
            if (!dialog.isShowing) return
            clearContainers()

            val statusCard = NiagaraChrome.buildSectionCard(context, ui).apply {
                setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(
                FrameLayout(context).apply {
                    background = GradientDrawable().apply {
                        setColor(ui.accentContainer)
                        cornerRadius = context.dpFloat(999)
                    }
                    layoutParams = LinearLayout.LayoutParams(context.dp(28), context.dp(28)).apply {
                        marginEnd = context.dp(12)
                    }
                    addView(
                        ImageView(context).apply {
                            setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.CHECK, ui.accent))
                            scaleType = ImageView.ScaleType.FIT_CENTER
                        },
                        FrameLayout.LayoutParams(context.dp(16), context.dp(16), Gravity.CENTER),
                    )
                },
            )
            row.addView(
                TextView(context).apply {
                    text = context.getString(R.string.update_up_to_date_fmt, currentVersion)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    typeface = LauncherFonts.ui(context)
                    setTextColor(ui.onSurface)
                    setLineSpacing(0f, 1.2f)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            statusCard.addView(row)
            bodyBox.addView(statusCard)

            actionsBox.addView(
                NiagaraChrome.buildPillButton(
                    ctx = context,
                    label = context.getString(R.string.action_close_desc),
                    ui = ui,
                    primary = true,
                ) {
                    if (dialog.isShowing) dialog.dismiss()
                },
            )
        }

        fun showCheckError() {
            if (!dialog.isShowing) return
            clearContainers()

            val errCard = NiagaraChrome.buildSectionCard(context, ui).apply {
                setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
            }
            errCard.addView(
                TextView(context).apply {
                    setText(R.string.update_check_failed)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = LauncherFonts.ui(context)
                    setTextColor(ui.danger)
                    setLineSpacing(0f, 1.25f)
                },
            )
            bodyBox.addView(errCard)

            actionsBox.addView(
                NiagaraChrome.buildPillButton(
                    ctx = context,
                    label = context.getString(R.string.action_close_desc),
                    ui = ui,
                ) {
                    if (dialog.isShowing) dialog.dismiss()
                },
                horizontalActionLp(marginEndDp = 8),
            )
            actionsBox.addView(
                NiagaraChrome.buildPillButton(
                    ctx = context,
                    label = context.getString(R.string.update_action_retry),
                    ui = ui,
                    primary = true,
                    icon = NiagaraIcons.Kind.REFRESH,
                ) {
                    if (dialog.isShowing) startCheck()
                },
            )
        }

        fun showDownloadError(release: ReleaseInfo) {
            if (!dialog.isShowing) return
            clearContainers()

            val errCard = NiagaraChrome.buildSectionCard(context, ui).apply {
                setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
            }
            errCard.addView(
                TextView(context).apply {
                    setText(R.string.update_download_failed)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = LauncherFonts.ui(context)
                    setTextColor(ui.danger)
                    setLineSpacing(0f, 1.25f)
                },
            )
            bodyBox.addView(errCard)

            actionsBox.addView(
                NiagaraChrome.buildPillButton(
                    ctx = context,
                    label = context.getString(R.string.action_close_desc),
                    ui = ui,
                ) {
                    if (dialog.isShowing) dialog.dismiss()
                },
                horizontalActionLp(marginEndDp = 8),
            )
            actionsBox.addView(
                NiagaraChrome.buildPillButton(
                    ctx = context,
                    label = context.getString(R.string.update_action_retry),
                    ui = ui,
                    primary = true,
                    icon = NiagaraIcons.Kind.REFRESH,
                ) {
                    if (dialog.isShowing) startDownload(release)
                },
            )
        }

        fun showReadyToInstall(release: ReleaseInfo, apkFile: File) {
            if (!dialog.isShowing) return
            val versionLabel = release.versionName.ifBlank { release.tagName }
            val canInstallNow = updateRepository.canInstallPackages()

            if (!canInstallNow) {
                clearContainers(verticalActions = true)

                bodyBox.addView(
                    TextView(context).apply {
                        text = context.getString(R.string.update_available_fmt, versionLabel)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                        typeface = LauncherFonts.ui(context)
                        setTextColor(ui.onSurface)
                    },
                )
                val infoCard = NiagaraChrome.buildSectionCard(context, ui).apply {
                    setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = context.dp(12)
                    }
                }
                infoCard.addView(
                    TextView(context).apply {
                        setText(R.string.update_permission_needed)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        typeface = LauncherFonts.ui(context)
                        setTextColor(ui.onSurfaceMuted)
                        setLineSpacing(0f, 1.25f)
                    },
                )
                bodyBox.addView(infoCard)

                actionsBox.addView(
                    NiagaraChrome.buildPillButton(
                        ctx = context,
                        label = context.getString(R.string.update_action_allow_install),
                        ui = ui,
                        primary = true,
                        icon = NiagaraIcons.Kind.SETTINGS,
                    ) {
                        if (!dialog.isShowing) return@buildPillButton
                        onLaunchIntent(updateRepository.createUnknownSourcesIntent())
                    },
                    verticalActionLp(),
                )
                actionsBox.addView(
                    NiagaraChrome.buildPillButton(
                        ctx = context,
                        label = context.getString(R.string.update_action_install),
                        ui = ui,
                        icon = NiagaraIcons.Kind.CHECK,
                    ) {
                        if (!dialog.isShowing) return@buildPillButton
                        if (updateRepository.canInstallPackages()) {
                            onLaunchIntent(updateRepository.createInstallIntent(apkFile))
                        } else {
                            onLaunchIntent(updateRepository.createUnknownSourcesIntent())
                        }
                    },
                    verticalActionLp(topMarginDp = 8),
                )
            } else {
                clearContainers()

                val readyCard = NiagaraChrome.buildSectionCard(context, ui).apply {
                    setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
                }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(
                    FrameLayout(context).apply {
                        background = GradientDrawable().apply {
                            setColor(ui.accentContainer)
                            cornerRadius = context.dpFloat(999)
                        }
                        layoutParams = LinearLayout.LayoutParams(context.dp(28), context.dp(28)).apply {
                            marginEnd = context.dp(12)
                        }
                        addView(
                            ImageView(context).apply {
                                setImageDrawable(NiagaraIcons.create(NiagaraIcons.Kind.CHECK, ui.accent))
                                scaleType = ImageView.ScaleType.FIT_CENTER
                            },
                            FrameLayout.LayoutParams(context.dp(16), context.dp(16), Gravity.CENTER),
                        )
                    },
                )
                row.addView(
                    TextView(context).apply {
                        text = context.getString(R.string.update_available_fmt, versionLabel)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        typeface = LauncherFonts.ui(context)
                        setTextColor(ui.onSurface)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    },
                )
                readyCard.addView(row)
                bodyBox.addView(readyCard)

                actionsBox.addView(
                    NiagaraChrome.buildPillButton(
                        ctx = context,
                        label = context.getString(R.string.action_close_desc),
                        ui = ui,
                    ) {
                        if (dialog.isShowing) dialog.dismiss()
                    },
                    horizontalActionLp(marginEndDp = 8),
                )
                actionsBox.addView(
                    NiagaraChrome.buildPillButton(
                        ctx = context,
                        label = context.getString(R.string.update_action_install),
                        ui = ui,
                        primary = true,
                    ) {
                        if (!dialog.isShowing) return@buildPillButton
                        if (updateRepository.canInstallPackages()) {
                            onLaunchIntent(updateRepository.createInstallIntent(apkFile))
                        } else {
                            showReadyToInstall(release, apkFile)
                        }
                    },
                )

                onLaunchIntent(updateRepository.createInstallIntent(apkFile))
            }
        }

        startDownload = { release ->
            if (dialog.isShowing) {
                activeJob?.cancel()
                val myToken = ++downloadToken
                clearContainers()

                val versionLabel = release.versionName.ifBlank { release.tagName }
                bodyBox.addView(
                    TextView(context).apply {
                        text = context.getString(R.string.update_available_fmt, versionLabel)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                        typeface = LauncherFonts.ui(context)
                        setTextColor(ui.onSurface)
                    },
                )

                val progressCard = NiagaraChrome.buildSectionCard(context, ui).apply {
                    setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = context.dp(12)
                    }
                }

                val trackHeightPx = context.dp(8)
                val track = FrameLayout(context).apply {
                    background = GradientDrawable().apply {
                        setColor(ui.surfaceChip)
                        cornerRadius = context.dpFloat(999)
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        trackHeightPx,
                    )
                }
                val fill = View(context).apply {
                    background = GradientDrawable().apply {
                        setColor(ui.accent)
                        cornerRadius = context.dpFloat(999)
                    }
                    layoutParams = FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                track.addView(fill)
                progressCard.addView(track)

                val progressLabel = TextView(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = LauncherFonts.ui(context)
                    setTextColor(ui.onSurfaceMuted)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = context.dp(10)
                    }
                }
                progressCard.addView(progressLabel)
                bodyBox.addView(progressCard)

                var currentFraction = 0f

                fun applyBarFraction(fraction: Float) {
                    currentFraction = fraction.coerceIn(0f, 1f)
                    val trackWidth = track.width
                    if (trackWidth > 0) {
                        val minFill = if (currentFraction > 0f) minOf(trackHeightPx, trackWidth) else 0
                        val targetW = (trackWidth * currentFraction).roundToInt()
                            .coerceIn(minFill, trackWidth)
                        val lp = fill.layoutParams
                        if (lp.width != targetW) {
                            lp.width = targetW
                            fill.layoutParams = lp
                        }
                    }
                }

                track.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    applyBarFraction(currentFraction)
                }

                fun updateProgressUi(downloadedBytes: Long, totalBytes: Long) {
                    if (!dialog.isShowing || downloadToken != myToken) return
                    val safeDownloaded = downloadedBytes.coerceAtLeast(0L)
                    if (totalBytes > 0L) {
                        val clamped = safeDownloaded.coerceAtMost(totalBytes)
                        val pct = ((clamped * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        val fraction = clamped.toFloat() / totalBytes.toFloat()
                        applyBarFraction(fraction)
                        progressLabel.text = context.getString(
                            R.string.update_downloading_pct_fmt,
                            pct,
                            UpdateRepository.formatFileSize(clamped),
                            UpdateRepository.formatFileSize(totalBytes),
                        )
                    } else {
                        applyBarFraction(if (safeDownloaded > 0L) 0.35f else 0.12f)
                        progressLabel.text = context.getString(
                            R.string.update_downloading_bytes_fmt,
                            UpdateRepository.formatFileSize(safeDownloaded),
                        )
                    }
                }

                updateProgressUi(0L, release.assetSizeBytes)

                actionsBox.addView(
                    NiagaraChrome.buildPillButton(
                        ctx = context,
                        label = context.getString(R.string.action_cancel),
                        ui = ui,
                    ) {
                        downloadToken++
                        activeJob?.cancel()
                        activeJob = null
                        if (dialog.isShowing) showUpdateAvailable(release)
                    },
                )

                activeJob = scope.launch {
                    var lastPostMs = 0L
                    try {
                        val res = updateRepository.downloadApk(release) { downloaded, total ->
                            val now = SystemClock.uptimeMillis()
                            val isDone = total > 0L && downloaded >= total
                            if (isDone || now - lastPostMs >= 50L) {
                                lastPostMs = now
                                card.post {
                                    updateProgressUi(downloaded, total)
                                }
                            }
                        }
                        if (!dialog.isShowing || downloadToken != myToken) return@launch
                        activeJob = null
                        val file = res.getOrNull()
                        if (file != null) {
                            showReadyToInstall(release, file)
                        } else {
                            showDownloadError(release)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        if (dialog.isShowing && downloadToken == myToken) {
                            activeJob = null
                            showDownloadError(release)
                        }
                    }
                }
            }
        }

        showUpdateAvailable = { release ->
            if (dialog.isShowing) {
                clearContainers()

                val versionLabel = release.versionName.ifBlank { release.tagName }
                bodyBox.addView(
                    TextView(context).apply {
                        text = context.getString(R.string.update_available_fmt, versionLabel)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                        typeface = LauncherFonts.ui(context)
                        setTextColor(ui.onSurface)
                    },
                )

                if (release.assetSizeBytes > 0L) {
                    bodyBox.addView(
                        TextView(context).apply {
                            text = context.getString(
                                R.string.update_size_fmt,
                                UpdateRepository.formatFileSize(release.assetSizeBytes),
                            )
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            typeface = LauncherFonts.ui(context)
                            setTextColor(ui.onSurfaceMuted)
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply {
                                topMargin = context.dp(4)
                            }
                        },
                    )
                }

                val notesText = release.releaseNotes.trim().ifEmpty {
                    context.getString(R.string.update_no_notes)
                }
                val notesCard = NiagaraChrome.buildSectionCard(context, ui).apply {
                    setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = context.dp(12)
                    }
                }
                val notesScroll = MaxHeightScrollView(context, context.dp(180)).apply {
                    isVerticalScrollBarEnabled = true
                    overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                    addView(
                        TextView(context).apply {
                            text = notesText
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            typeface = LauncherFonts.ui(context)
                            setTextColor(ui.onSurfaceMuted)
                            setLineSpacing(0f, 1.3f)
                        },
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ),
                    )
                }
                notesCard.addView(notesScroll)
                bodyBox.addView(notesCard)

                actionsBox.addView(
                    NiagaraChrome.buildPillButton(
                        ctx = context,
                        label = context.getString(R.string.update_action_later),
                        ui = ui,
                    ) {
                        if (dialog.isShowing) dialog.dismiss()
                    },
                    horizontalActionLp(marginEndDp = 8),
                )
                val supportsInAppInstall = BuildConfig.ENABLE_RESTRICTED_SERVICES
                actionsBox.addView(
                    NiagaraChrome.buildPillButton(
                        ctx = context,
                        label = context.getString(
                            if (supportsInAppInstall) R.string.update_action_download else R.string.update_action_open_release,
                        ),
                        ui = ui,
                        primary = true,
                    ) {
                        if (!dialog.isShowing) return@buildPillButton
                        if (supportsInAppInstall) {
                            startDownload(release)
                        } else {
                            val targetUrl = release.htmlUrl
                                .ifBlank { release.downloadUrl }
                                .ifBlank { "https://github.com/rizkysanjaya/gomzen-launcher/releases" }
                            onLaunchIntent(
                                Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                            dialog.dismiss()
                        }
                    },
                )
            }
        }

        startCheck = {
            if (dialog.isShowing) {
                activeJob?.cancel()
                clearContainers()

                val checkingCard = NiagaraChrome.buildSectionCard(context, ui).apply {
                    setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
                }
                checkingCard.addView(
                    TextView(context).apply {
                        setText(R.string.update_checking)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        typeface = LauncherFonts.ui(context)
                        setTextColor(ui.onSurfaceMuted)
                    },
                )
                bodyBox.addView(checkingCard)

                actionsBox.addView(
                    NiagaraChrome.buildPillButton(
                        ctx = context,
                        label = context.getString(R.string.action_cancel),
                        ui = ui,
                    ) {
                        if (dialog.isShowing) dialog.dismiss()
                    },
                )

                activeJob = scope.launch {
                    try {
                        val result = updateRepository.checkForUpdate()
                        if (!dialog.isShowing) return@launch
                        activeJob = null
                        when (result) {
                            is UpdateCheckResult.UpToDate -> showUpToDate(result.currentVersion)
                            is UpdateCheckResult.UpdateAvailable -> showUpdateAvailable(result.release)
                            is UpdateCheckResult.Error -> showCheckError()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        if (dialog.isShowing) {
                            activeJob = null
                            showCheckError()
                        }
                    }
                }
            }
        }

        dialog.setOnDismissListener {
            downloadToken++
            activeJob?.cancel()
            activeJob = null
            onDismiss()
        }

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(
                card,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val maxW = context.dp(348)
            val targetW = (context.resources.displayMetrics.widthPixels - context.dp(44)).coerceAtMost(maxW)
            setLayout(targetW, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()

        card.alpha = 0f
        card.scaleX = 0.94f
        card.scaleY = 0.94f
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(NiagaraMotion.DURATION_ENTER_CARD)
            .setInterpolator(NiagaraMotion.EMPHASIZED_DECELERATE)
            .start()

        startCheck()
        return dialog
    }

    private class MaxHeightScrollView(
        context: Context,
        private val maxHeightPx: Int,
    ) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val capped = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, capped)
        }
    }
}
