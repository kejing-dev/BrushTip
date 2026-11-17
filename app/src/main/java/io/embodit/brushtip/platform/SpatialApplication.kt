package io.embodit.brushtip.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import io.embodit.brushtip.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
