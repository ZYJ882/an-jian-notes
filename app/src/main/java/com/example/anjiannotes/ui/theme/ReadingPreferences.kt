package com.example.anjiannotes.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 阅读页偏好：控制阅读笔记时是否阻止系统自动息屏。 */
class ReadingPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val mutableKeepScreenOn = MutableStateFlow(preferences.getBoolean(KEY_KEEP_SCREEN_ON, false))
    private val mutableKeepListPosition = MutableStateFlow(preferences.getBoolean(KEY_KEEP_LIST_POSITION, true))

    val keepScreenOn: StateFlow<Boolean> = mutableKeepScreenOn.asStateFlow()
    val keepListPosition: StateFlow<Boolean> = mutableKeepListPosition.asStateFlow()

    fun setKeepScreenOn(value: Boolean) {
        preferences.edit().putBoolean(KEY_KEEP_SCREEN_ON, value).apply()
        mutableKeepScreenOn.value = value
    }

    fun setKeepListPosition(value: Boolean) {
        preferences.edit().putBoolean(KEY_KEEP_LIST_POSITION, value).apply()
        mutableKeepListPosition.value = value
    }

    fun warmUp() {
        preferences.getBoolean(KEY_KEEP_SCREEN_ON, false)
        preferences.getBoolean(KEY_KEEP_LIST_POSITION, true)
    }

    private companion object {
        const val PREFERENCES_NAME = "reading_preferences"
        const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        const val KEY_KEEP_LIST_POSITION = "keep_list_position"
    }
}
