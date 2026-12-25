package com.earthpanda.acgtv

import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class HomeContentService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val callbacks = ConcurrentHashMap<String, Pair<Messenger, Int>>()
    private val grants = ConcurrentHashMap<String, MutableSet<Uri>>()
    private val main = Handler(Looper.getMainLooper())
    private val ready: () -> Unit = {
        main.post {
            callbacks.values.forEach { (reply, token) -> runCatching {
                reply.send(Message.obtain(null, 3).apply { arg1 = token })
            } }
        }; Unit
    }
    private val messenger by lazy { Messenger(Handler(Looper.getMainLooper()) { message ->
        if (message.what != 1 || message.replyTo == null || message.sendingUid <= 0) return@Handler true
        val request = Bundle(message.data)
        if (request.getInt("protocolMajor") != 1) return@Handler true
        val caller = packageManager.getPackagesForUid(message.sendingUid)?.firstOrNull() ?: return@Handler true
        val reply = message.replyTo; val token = message.arg1
        callbacks[caller] = reply to token
        scope.launch {
            val started = SystemClock.elapsedRealtime()
            try {
                val store = HomeFeedStore.get(this@HomeContentService)
                val edition = store.edition()
                val snapshot = HomeSnapshot.build(this@HomeContentService, request, edition) { work ->
                    store.imageUri(work).also { value -> if (value.isNotEmpty()) {
                        val uri = Uri.parse(value)
                        grantUriPermission(caller, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        grants.getOrPut(caller) { ConcurrentHashMap.newKeySet() }.add(uri)
                    } }
                }.toString()
                check(snapshot.toByteArray().size <= 65_536)
                reply.send(Message.obtain(null, 2).apply {
                    arg1 = token; data = Bundle().apply { putString("snapshot", snapshot) }
                })
                if (BuildConfig.DEBUG) Log.d("ACGTVHome", "snapshot cached=${edition != null} canvas=${request.getInt("layoutWidthDp")}x${request.getInt("layoutHeightDp")} template=${if (request.getInt("layout") > 0) "layout" else "base"} elapsed_ms=${SystemClock.elapsedRealtime()-started}")
                store.warm()
            } catch (error: Exception) {
                if (BuildConfig.DEBUG) Log.w("ACGTVHome", "snapshot_failed type=${error.javaClass.simpleName}")
            }
        }
        true
    }) }
    override fun onCreate() { super.onCreate(); HomeFeedStore.get(this).listen(ready) }
    override fun onBind(intent: Intent?): IBinder = messenger.binder
    override fun onDestroy() {
        HomeFeedStore.get(this).unlisten(ready); scope.cancel(); main.removeCallbacksAndMessages(null)
        grants.forEach { (caller, values) -> values.forEach { uri -> runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 26) revokeUriPermission(caller, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            else revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } } }
        callbacks.clear(); grants.clear(); super.onDestroy()
    }
}
