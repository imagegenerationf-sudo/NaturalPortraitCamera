package com.naturalportraitcamera

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showHome()
    }

    override fun onResume() {
        super.onResume()
        if (this::class.java != MainActivity::class.java) return
    }

    private fun isZoomHelperEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.contains("$packageName/.SamsungZoomAccessibilityService") ||
            enabled.contains("$packageName/com.naturalportraitcamera.SamsungZoomAccessibilityService")
    }

    private fun showHome() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(36), dp(28), dp(36))
            setBackgroundColor(0xFF090B10.toInt())
        }
        root.addView(TextView(this).apply {
            text = "SAMSUNG\n2X PORTRAIT"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "ছবি তুলবে Samsung-এর নিজস্ব Camera অ্যাপ।\nআমাদের অ্যাপ ছবি পরিবর্তন বা প্রসেস করবে না।"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(0xFFD1D5DB.toInt())
            setPadding(0, dp(22), 0, dp(24))
        })
        root.addView(Button(this).apply {
            text = if (isZoomHelperEnabled()) "Samsung Camera খুলুন (2x auto)" else "প্রথমে 2x সহায়তা চালু করুন"
            setOnClickListener {
                if (!isZoomHelperEnabled()) {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    Toast.makeText(
                        this@MainActivity,
                        "Installed services থেকে Samsung 2x Zoom Helper চালু করুন।",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    launchSamsungCamera()
                }
            }
        }, LinearLayout.LayoutParams(-1, dp(54)))
        root.addView(Button(this).apply {
            text = "Samsung Camera খুলুন (ম্যানুয়াল)"
            setOnClickListener { launchSamsungCamera() }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(12) })
        root.addView(TextView(this).apply {
            text = "নোট: 2x বোতামটি Samsung Camera-তে Accessibility-এর মাধ্যমে খোঁজা হবে। Samsung-এর UI-তে বোতামটি শনাক্ত না হলে নিজে 2x চাপুন। Portrait mode-এ 2x অপশন ফোনের Camera app-এ থাকতে হবে।"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFF9CA3AF.toInt())
            setPadding(0, dp(28), 0, 0)
        })
        setContentView(root)
    }

    private fun launchSamsungCamera() {
        try {
            val intent = packageManager.getLaunchIntentForPackage("com.sec.android.app.camera")
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
            } else {
                startActivity(Intent("android.media.action.IMAGE_CAPTURE"))
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Samsung Camera চালু করা যায়নি: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }
}
