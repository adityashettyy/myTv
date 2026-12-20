package com.mytv.tv

import android.app.Application
import com.mytv.tv.adblock.FilterManager

class App : Application() {
    lateinit var prefs: Prefs
        private set
    lateinit var filters: FilterManager
        private set

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        filters = FilterManager(this, prefs)
        filters.start()
    }
}
