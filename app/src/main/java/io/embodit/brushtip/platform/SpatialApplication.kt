package io.embodit.brushtip.platform

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import com.pico.spatial.ui.foundation.dsl.launch
import io.embodit.brushtip.mainApp
import io.embodit.brushtip.ui.BtController

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // D60: controller B = system BACK. It never exits or backgrounds the Stage: a sub-page goes back, the window
        // closed = reopened, otherwise eaten. Caught at the earliest layer of every window; the dispatcher is the fallback.
        BackKeys.handler = { where -> BtController.onBack(where) }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) {
                BackKeys.wrap(a)
                val ca = a as? ComponentActivity ?: return BtLog.w("BACK guard: ${a.javaClass.simpleName} is not a ComponentActivity")
                ca.onBackPressedDispatcher.addCallback(ca, object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() { BackKeys.handler("dispatcher:${a.javaClass.simpleName}") }
                })
            }
            override fun onActivityPostCreated(a: Activity, b: Bundle?) { BackKeys.wrap(a); BackKeys.sweep("created") }
            override fun onActivityStarted(a: Activity) { BackKeys.sweep("started") }
            override fun onActivityResumed(a: Activity) { BackKeys.wrap(a); BackKeys.sweep("resumed") }
            override fun onActivityPostResumed(a: Activity) { BackKeys.sweep("post-resumed") }
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        launch(::mainApp)
    }
}
