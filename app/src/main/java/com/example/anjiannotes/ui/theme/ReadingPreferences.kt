package com.example.anjiannotes.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 阅读页偏好：控制阅读笔记时是否阻止系统自动息屏。 */
class ReadingPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val mutableKeepScreenOn = MutableStateFlow(preferences.getBoolean(KEY_KEEP_SCREEN_ON, false))

    val keepScreenOn: StateFlow<Boolean> = mutableKeepScreenOn.asStateFlow()

    fun setKeepScreenOn(value: Boolean) {
        preferences.edit().putBoolean(KEY_KEEP_SCREEN_ON, value).apply()
        mutableKeepScreenOn.value = value
    }

    fun warmUp() {
        preferences.getBoolean(KEY_KEEP_SCREEN_ON, false)
    }

    private companion object {
        const val PREFERENCES_NAME = "reading_preferences"
        const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
    }
}
