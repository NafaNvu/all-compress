package nafa.nekolabs.compressbkp

import android.content.Context
import android.content.SharedPreferences

/** Pengaturan global yang disimpan. */
object Prefs {
    private lateinit var store: SharedPreferences

    fun init(context: Context) {
        if (::store.isInitialized) return
        store = context.applicationContext.getSharedPreferences("app", Context.MODE_PRIVATE)
        Jobs.videoSettings = Settings.load(store.getString("video", null))
        Jobs.photoSettings = Settings.load(store.getString("photo", null))
    }

    fun saveMedia() {
        store.edit().putString("video", Jobs.videoSettings.save()).putString("photo", Jobs.photoSettings.save()).apply()
    }

    fun int(key: String, fallback: Int = 0) = store.getInt(key, fallback)
    fun flag(key: String, fallback: Boolean = false) = store.getBoolean(key, fallback)
    fun text(key: String, fallback: String = "") = store.getString(key, fallback) ?: fallback
    fun put(key: String, value: Int) = store.edit().putInt(key, value).apply()
    fun put(key: String, value: Boolean) = store.edit().putBoolean(key, value).apply()
    fun put(key: String, value: String) = store.edit().putString(key, value).apply()
}
