package com.vi.keyboa

import android.app.Activity
import android.os.Bundle
import android.provider.Settings
import android.content.Intent
import android.view.inputmethod.InputMethodManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.*

class MainActivity : Activity() {
    private fun dp(v:Int)= (v*resources.displayMetrics.density).toInt()
    override fun onCreate(savedInstanceState:Bundle?) { super.onCreate(savedInstanceState)
        window.statusBarColor=Color.rgb(247,248,252); window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(24),dp(34),dp(24),dp(24)); setBackgroundColor(Color.rgb(247,248,252)) }
        root.addView(TextView(this).apply { text=getString(R.string.home_title); textSize=32f; setTextColor(Color.rgb(29,35,58)); typeface=Typeface.DEFAULT_BOLD })
        root.addView(TextView(this).apply { text=getString(R.string.home_subtitle); textSize=16f; setTextColor(Color.DKGRAY); setPadding(0,dp(6),0,dp(24)) })
        val card=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(18),dp(18),dp(18),dp(18)); background=bg(Color.WHITE,dp(20)) }
        card.addView(TextView(this).apply { text=getString(R.string.setup_heading); textSize=12f; letterSpacing=.08f; setTextColor(0xff667085.toInt()); typeface=Typeface.DEFAULT_BOLD })
        val enable=button(getString(R.string.enable_uniboard),0xff5266d8.toInt()) { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        val choose=button(getString(R.string.select_uniboard),0xff27314f.toInt()) { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() }
        card.addView(enable); card.addView(choose); root.addView(card)
        val info=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(4),dp(24),dp(4),0) }
        info.addView(TextView(this).apply { text=getString(R.string.features_heading); textSize=18f; typeface=Typeface.DEFAULT_BOLD; setTextColor(0xff29314a.toInt()) })
        info.addView(TextView(this).apply { text=getString(R.string.features_list); textSize=15f; setTextColor(0xff4c5367.toInt()); setLineSpacing(dp(6).toFloat(),1f); setPadding(0,dp(12),0,0) })
        root.addView(info); root.addView(TextView(this).apply { text=getString(R.string.typing_guide); textSize=13f; setTextColor(0xff697187.toInt()); setPadding(0,dp(26),0,0) })
        setContentView(ScrollView(this).apply { addView(root) })
    }
    private fun button(label:String,color:Int,action:()->Unit)=Button(this).apply { text=label; textSize=15f; isAllCaps=false; setTextColor(Color.WHITE); background=bg(color,dp(14)); setPadding(dp(8),dp(5),dp(8),dp(5)); val p=LinearLayout.LayoutParams(-1,dp(54)); p.topMargin=dp(12); layoutParams=p; setOnClickListener{action()} }
    private fun bg(color:Int,r:Int)=GradientDrawable().apply { setColor(color); cornerRadius=r.toFloat() }
}
