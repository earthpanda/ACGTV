package com.earthpanda.acgtv

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

internal class UpdateDialog(
    private val activity: Activity,
    private val scope: CoroutineScope,
    private val release: AvailableRelease,
    private val onDismiss: () -> Unit,
) {
    private val ui = NovelUi(activity)
    private val dialog = Dialog(activity)
    private val status = ui.label("发现新版本 ${release.versionName}", 32f).apply { typeface = Typeface.DEFAULT_BOLD }
    private val detail = ui.label("安装包大小 ${formatSize(release.size)}", 20f, ui.muted).apply {
        setSingleLine(false); maxLines = 3; ellipsize = null
    }
    private val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100; visibility = View.GONE
        progressTintList = ColorStateList.valueOf(0xFFC2D0FF.toInt())
        progressBackgroundTintList = ColorStateList.valueOf(0xFF343D4A.toInt())
    }
    private val confirm = ui.button("立即更新", primary = true, subtle = true) {
        if (readyFile == null) download() else install()
    }
    private val cancel = ui.button("暂不更新") { dialog.cancel() }
    private var job: Job? = null
    private var readyFile: File? = null
    private var installerOpened = false
    val isShowing get() = dialog.isShowing

    init {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.shape(0xFF191D25.toInt(), 22)
            setPadding(ui.pt(40), ui.pt(36), ui.pt(40), ui.pt(32))
            addView(ui.label("版本更新", 18f, 0xFFC2D0FF.toInt()))
            addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.pt(18) })
            addView(ui.label("当前 ${BuildConfig.VERSION_NAME}  →  最新 ${release.versionName}", 20f, ui.muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.pt(16) })
            addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.pt(12) })
            addView(progress, LinearLayout.LayoutParams(-1, ui.pt(6)).apply { topMargin = ui.pt(24) })
            addView(LinearLayout(activity).apply {
                gravity = Gravity.END; orientation = LinearLayout.HORIZONTAL
                addView(cancel, LinearLayout.LayoutParams(ui.pt(168), ui.pt(58)))
                addView(confirm, LinearLayout.LayoutParams(ui.pt(184), ui.pt(58)).apply { leftMargin = ui.pt(18) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.pt(32) })
        }
        cancel.id = View.generateViewId(); confirm.id = View.generateViewId()
        cancel.nextFocusLeftId = cancel.id; cancel.nextFocusRightId = confirm.id
        confirm.nextFocusLeftId = cancel.id; confirm.nextFocusRightId = confirm.id
        listOf(cancel, confirm).forEach { it.nextFocusUpId = it.id; it.nextFocusDownId = it.id }
        dialog.setContentView(body)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnCancelListener { if (!installerOpened) readyFile?.delete() }
        dialog.setOnDismissListener { job?.cancel(); onDismiss() }
    }

    fun show(): Dialog {
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ui.pt(760).coerceAtMost(activity.resources.displayMetrics.widthPixels - ui.pt(80)), -2)
            setDimAmount(0.62f)
        }
        confirm.requestFocus()
        return dialog
    }

    fun dismiss() { dialog.dismiss() }

    private fun busy(value: Boolean) {
        confirm.isEnabled = !value
        confirm.alpha = if (value) 0.45f else 1f
        if (value) { cancel.text = "取消"; cancel.requestFocus() }
        else confirm.requestFocus()
    }

    private fun download() {
        busy(true)
        status.text = "正在下载 ${release.versionName}"
        detail.text = "0%"
        progress.progress = 0; progress.visibility = View.VISIBLE
        job = scope.launch {
            try {
                readyFile = UpdatePackage.download(activity, release) { downloaded, total ->
                    activity.runOnUiThread {
                        if (dialog.isShowing) {
                            val percent = (downloaded * 100 / total).toInt().coerceIn(0, 100)
                            progress.progress = percent
                            detail.text = "$percent% · ${formatSize(downloaded)} / ${formatSize(total)}"
                        }
                    }
                }
                if (!dialog.isShowing) return@launch
                progress.visibility = View.GONE
                status.text = "下载完成"; detail.text = "请确认安装更新"
                confirm.text = "安装"; busy(false)
                install()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                android.util.Log.w("AppUpdate", "下载更新失败", error)
                if (dialog.isShowing) {
                    status.text = "下载失败"; detail.text = "请检查网络后重新下载"
                    progress.visibility = View.GONE
                    confirm.text = "重新下载"; busy(false)
                }
            }
        }
    }

    private fun install() {
        val file = readyFile ?: return
        busy(true)
        status.text = "正在检查安装包"; detail.text = "请稍候…"
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) { UpdatePackage.verify(activity, file, release) }
                if (!dialog.isShowing) return@launch
                if (!UpdatePackage.requestInstallPermission(activity)) {
                    status.text = "允许安装应用"
                    detail.text = "请在系统设置中允许安装，返回后点击安装"
                } else {
                    UpdatePackage.install(activity, file)
                    installerOpened = true
                    status.text = "请确认安装"; detail.text = "请在系统安装界面完成更新"
                }
                confirm.text = "安装"; busy(false)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                android.util.Log.w("AppUpdate", "安装更新失败", error)
                file.delete(); readyFile = null
                if (dialog.isShowing) {
                    status.text = "无法安装"; detail.text = "请重新下载后重试"
                    confirm.text = "重新下载"; busy(false)
                }
            }
        }
    }

    private fun formatSize(bytes: Long) = String.format(Locale.ROOT, "%.1f MB", bytes / 1024.0 / 1024.0)
}
