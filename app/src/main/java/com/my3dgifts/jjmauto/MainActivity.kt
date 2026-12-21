package com.my3dgifts.jjmauto

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.*

class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val prefs = getSharedPreferences("jjm", Context.MODE_PRIVATE)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 32, 32, 32) }
        val sv = ScrollView(this).apply { addView(root) }

        fun tv(s: String) = TextView(this).apply { text = s; textSize = 15f; setPadding(0, 12, 0, 12) }
        fun btn(s: String, f: () -> Unit) = Button(this).apply { text = s; setOnClickListener { f() } }

        root.addView(tv(
            "1) 'Accessibility settings' thorandhu 'JJM Auto' ON pannunga.\n" +
            "2) Water supply app open pannunga -> Daily water supply entry screen (Select Habitation) varaikum po.\n" +
            "3) Screen la left-bottom la ▶ button theriyum. Adha thattunga -> automatic.\n" +
            "4) 21 habitation local save aanathum stop aagum. Manual 3 pannitu, Sync Pending data to server."
        ))
        root.addView(btn("Accessibility settings") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })

        root.addView(tv("Speed (scroll + wait): Fast na vegama pogum, aana miss aaga chance konjam athigam. Normal recommended."))
        val rg = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        listOf("Slow", "Normal", "Fast").forEachIndexed { i, n ->
            rg.addView(RadioButton(this).apply { text = n; id = 100 + i })
        }
        rg.check(100 + prefs.getInt("speed", 1))
        rg.setOnCheckedChangeListener { _, id -> prefs.edit().putInt("speed", id - 100).apply() }
        root.addView(rg)

        root.addView(tv("Manual-a nee select panra habitation (oru line oru per) - indha per ellam automation skip pannum:"))
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText(prefs.getString("manual", AutoService.DEFAULT_MANUAL))
        }
        root.addView(et)
        root.addView(btn("Save manual list") {
            prefs.edit().putString("manual", et.text.toString()).apply()
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        })

        val doneTv = tv("")
        fun refresh() {
            val d = prefs.getStringSet("done", emptySet()) ?: emptySet()
            doneTv.text = "Innaiku local save aanadhu (${d.size}):\n" + d.sorted().joinToString(", ")
        }
        refresh()
        root.addView(doneTv)
        root.addView(btn("Done list reset") { prefs.edit().remove("done").apply(); refresh() })
        root.addView(btn("Refresh") { refresh() })
        setContentView(sv)
    }
}
