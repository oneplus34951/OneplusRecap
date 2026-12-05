package com.me.recap

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var videoInfo: TextView
    private lateinit var status: TextView
    private lateinit var input: EditText
    private var tts: TextToSpeech? = null
    private var firstText = ""
    private val pickCode = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }

        videoInfo = TextView(this).apply {
            text = "ဗီဒီယို မရွေးရသေးပါ"
            textSize = 16f
        }
        val pickBtn = Button(this).apply {
            text = "ဗီဒီယိုရွေးမယ်"
            setOnClickListener { pickVideo() }
        }
        input = EditText(this).apply {
            hint = "Gemini ပေးတဲ့ JSON ကို ဒီမှာ paste လုပ်ပါ"
            minLines = 6
            gravity = Gravity.TOP
        }
        val parseBtn = Button(this).apply {
            text = "JSON စစ်မယ်"
            setOnClickListener { parseJson() }
        }
        val speakBtn = Button(this).apply {
            text = "မြန်မာအသံ စမ်းမယ်"
            setOnClickListener { speak() }
        }
        status = TextView(this).apply {
            text = "TTS စစ်နေသည်..."
            textSize = 15f
        }

        layout.addView(videoInfo)
        layout.addView(pickBtn)
        layout.addView(input)
        layout.addView(parseBtn)
        layout.addView(speakBtn)
        layout.addView(status)

        val scroll = ScrollView(this)
        scroll.addView(layout)
        setContentView(scroll)

        tts = TextToSpeech(this) { code ->
            if (code == TextToSpeech.SUCCESS) {
                val r = tts?.setLanguage(Locale("my", "MM")) ?: -2
                status.text = if (r >= 0) {
                    "မြန်မာ TTS ရပါတယ် ✅"
                } else {
                    "မြန်မာ TTS voice မရှိသေးပါ ❌\nSettings > Text-to-speech > Google TTS > Install voice data"
                }
            } else {
                status.text = "TTS စတင်၍မရပါ ❌"
            }
        }
    }

    private fun speak() {
        val text = if (firstText.isNotEmpty()) firstText else "မင်္ဂလာပါ၊ ဒါက စမ်းသပ်ချက်ပါ"
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "test")
    }

    private fun parseJson() {
        val raw = input.text.toString().trim()
            .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        try {
            val arr = JSONArray(raw)
            val sb = StringBuilder("အပိုင်း ${arr.length()} ခု\n")
            for (i in 0 until minOf(arr.length(), 3)) {
                val o = arr.getJSONObject(i)
                sb.append("${o.getDouble("start")}-${o.getDouble("end")}: ${o.getString("text")}\n")
            }
            if (arr.length() > 0) firstText = arr.getJSONObject(0).getString("text")
            status.text = sb.toString()
        } catch (e: Exception) {
            status.text = "JSON မမှန်ပါ: ${e.message}"
        }
    }

    private fun pickVideo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
        }
        startActivityForResult(intent, pickCode)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            var name = "unknown"
            var size = 0L
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val s = c.getColumnIndex(OpenableColumns.SIZE)
                    if (n >= 0) name = c.getString(n)
                    if (s >= 0) size = c.getLong(s)
                }
            }
            videoInfo.text = "$name\n${size / 1024 / 1024} MB"
        }
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }
}
