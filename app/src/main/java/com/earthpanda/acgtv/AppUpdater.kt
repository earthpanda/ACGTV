package com.earthpanda.acgtv

import android.content.Context
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.WeakHashMap

object AppUpdater {
    const val REPOSITORY = "earthpanda/ACGTV"
    private val handler = Handler(Looper.getMainLooper())
    private var started = 0
    private var checkOnEntry = true
    private val leftApp = Runnable { checkOnEntry = true }
    fun onStart(activity: Activity, scope: CoroutineScope) {
        handler.removeCallbacks(leftApp)
        started++
        if (checkOnEntry) {
            checkOnEntry = false
            scope.launch(Dispatchers.IO) { cleanupInstalled(activity.applicationContext) }
            checkAndPrompt(activity, scope, REPOSITORY, interactive = false)
        }
    }
    fun onStop(activity: Activity) {
        started = (started - 1).coerceAtLeast(0)
        checks.remove(activity)?.job?.cancel()
        if (started == 0) handler.postDelayed(leftApp, 700)
    }
    fun onDestroy(activity: Activity) {
        checks.remove(activity)?.job?.cancel()
        dialogs.remove(activity)?.dismiss()
    }
    private class CheckState(var interactive: Boolean, var job: Job? = null)
    private val checks = WeakHashMap<Activity, CheckState>()
    private val dialogs = WeakHashMap<Activity, UpdateDialog>()

    fun checkAndPrompt(
        activity: Activity,
        scope: CoroutineScope,
        repository: String,
        interactive: Boolean = true,
    ) {
        if (dialogs[activity]?.isShowing == true) return
        checks[activity]?.let { ongoing ->
            if (interactive) {
                ongoing.interactive = true
                Toast.makeText(activity, "正在检查更新", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val state = CheckState(interactive)
        checks[activity] = state
        if (interactive) Toast.makeText(activity, "正在检查更新", Toast.LENGTH_SHORT).show()
        state.job = scope.launch(Dispatchers.Main.immediate) {
            try {
                val release = check(activity, repository)
                if (activity.isFinishing || activity.isDestroyed) return@launch
                if (release == null) {
                    Log.i("AppUpdate", "没有新版本")
                    if (state.interactive) Toast.makeText(activity, "暂时没有更新", Toast.LENGTH_SHORT).show()
                } else {
                    Log.i("AppUpdate", "发现新版本 ${release.versionName}")
                    val dialog = UpdateDialog(activity, scope, release) { dialogs.remove(activity) }
                    dialogs[activity] = dialog
                    dialog.show()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("AppUpdate", "检查更新失败", error)
                if (state.interactive && !activity.isFinishing && !activity.isDestroyed) {
                    Toast.makeText(activity, "检查更新失败，请稍后重试", Toast.LENGTH_SHORT).show()
                }
            } finally { if (checks[activity] === state) checks.remove(activity) }
        }
    }

    suspend fun check(context: Context, repository: String): AvailableRelease? =
        ReleaseSource.check(repository, UpdatePackage.currentCode(context))

    fun cleanupInstalled(context: Context) = UpdatePackage.cleanupInstalled(context)
}
