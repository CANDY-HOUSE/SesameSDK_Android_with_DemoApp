package co.candyhouse.app.ui

import android.content.Context
import android.graphics.Color
import org.json.JSONObject

/** Colors the page chose for what the APP draws outside it, kept so the next cold start uses them before the page loads. */
data class AppAppearance(val dark: Boolean, val background: Int, val bottom: Int, val cover: Int?) {
    fun save(context: Context) {
        prefs(context).edit().putBoolean("dark", dark).putInt("background", background).putInt("bottom", bottom).apply {
            if (cover != null) putInt("cover", cover) else remove("cover")
        }.apply()
    }

    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)

        private fun JSONObject.color(name: String) = optString(name).takeIf { it.isNotEmpty() }?.let(Color::parseColor)

        fun from(json: JSONObject): AppAppearance {
            val background = Color.parseColor(json.getString("background"))
            return AppAppearance(json.optString("tone") == "dark", background, json.color("bottom") ?: background, json.color("cover"))
        }

        fun saved(context: Context): AppAppearance {
            val prefs = prefs(context)
            val background = prefs.getInt("background", Color.WHITE)
            return AppAppearance(
                prefs.getBoolean("dark", false),
                background,
                prefs.getInt("bottom", background),
                if (prefs.contains("cover")) prefs.getInt("cover", 0) else null
            )
        }
    }
}
